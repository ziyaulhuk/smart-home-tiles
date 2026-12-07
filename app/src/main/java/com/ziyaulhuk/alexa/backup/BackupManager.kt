package com.ziyaulhuk.alexa.backup

import com.ziyaulhuk.alexa.auth.AlexaSession
import com.ziyaulhuk.alexa.widget.WidgetData
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Password-protected backup/restore of everything the app persists: the
 * Amazon session, the widget favorites, and the API user-agent override.
 *
 * The payload is encrypted with AES-256-GCM under a key derived from a
 * user-chosen password (PBKDF2-HMAC-SHA256). Password-based encryption is
 * what makes the backup portable across installs and across debug/release
 * builds: on import the session is decrypted with the password and then
 * re-encrypted with the *current* build's Android Keystore key, so it works
 * no matter which signing key the current install uses.
 *
 * Account binding: the backup records the Amazon account ID (the `lc-main`
 * cookie) it was exported from. [restore] refuses to apply a backup that
 * belongs to a different account than the currently signed-in session.
 *
 * The password is never stored, logged, or written to the file in plain
 * form — only its derived key material (salt + ciphertext) is persisted.
 */
object BackupManager {

    const val FORMAT = "smart-home-tiles-backup"
    const val VERSION = 1

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 210_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** Result of a restore attempt. */
    sealed interface RestoreResult {
        data class Ok(
            val session: AlexaSession,
            val widgetData: WidgetData,
            val userAgentOverride: String?,
        ) : RestoreResult

        /** The backup belongs to a different Amazon account than [current]. */
        data class AccountMismatch(
            val backupAccount: String?,
            val currentAccount: String?,
        ) : RestoreResult

        data class Failed(val reason: String) : RestoreResult
    }

    /**
     * Builds the encrypted backup file content for [session]. [password]
     * must not be blank. The returned string is ready to be written to the
     * user-chosen file.
     */
    fun export(
        session: AlexaSession,
        widgetData: WidgetData,
        userAgentOverride: String?,
        password: String,
    ): String {
        require(password.isNotBlank()) { "Backup password must not be blank" }
        val account = accountRef(session)
        val payload = JSONObject()
            .put("session", JSONObject(session.toJson()))
            .put("favorites", widgetData.toJson())
            .put("userAgentOverride", userAgentOverride ?: JSONObject.NULL)
        val salt = randomBytes(SALT_BYTES)
        val iv = randomBytes(IV_BYTES)
        val ciphertext = encrypt(payload.toString().toByteArray(Charsets.UTF_8), password, salt, iv)
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAtEpochSeconds", System.currentTimeMillis() / 1000L)
            .put(
                "account",
                JSONObject()
                    .put("marketplace", account.marketplace)
                    .put("accountId", account.accountId ?: JSONObject.NULL),
            )
            .put(
                "encrypted",
                JSONObject()
                    .put("kdf", KDF_ALGORITHM)
                    .put("iterations", KDF_ITERATIONS)
                    .put("salt", Base64.getEncoder().encodeToString(salt))
                    .put("iv", Base64.getEncoder().encodeToString(iv))
                    .put("ciphertext", Base64.getEncoder().encodeToString(ciphertext)),
            )
            .toString()
    }

    /**
     * Decrypts [fileText] with [password] and verifies the backup belongs to
     * [current], the currently signed-in session. Returns
     * [RestoreResult.AccountMismatch] when the backup was exported from a
     * different Amazon account; never throws for user-facing problems.
     */
    fun restore(fileText: String, password: String, current: AlexaSession): RestoreResult {
        if (password.isBlank()) return RestoreResult.Failed("Backup password must not be blank.")
        val root = runCatching { JSONObject(fileText) }.getOrNull()
            ?: return RestoreResult.Failed("Not a backup file (unparseable JSON).")
        if (root.optString("format") != FORMAT) {
            return RestoreResult.Failed("Not a Smart Home Tiles backup file.")
        }
        val version = root.optInt("version", -1)
        if (version > VERSION) {
            return RestoreResult.Failed("Backup was made by a newer app version (v$version > v$VERSION).")
        }
        val encrypted = root.optJSONObject("encrypted")
            ?: return RestoreResult.Failed("Backup file is missing the encrypted payload.")
        val salt = decode64(encrypted.optString("salt"))
            ?: return RestoreResult.Failed("Backup file is corrupt (salt).")
        val iv = decode64(encrypted.optString("iv"))
            ?: return RestoreResult.Failed("Backup file is corrupt (iv).")
        val ciphertext = decode64(encrypted.optString("ciphertext"))
            ?: return RestoreResult.Failed("Backup file is corrupt (ciphertext).")

        val plaintext = try {
            String(decrypt(ciphertext, password, salt, iv), Charsets.UTF_8)
        } catch (_: Exception) {
            return RestoreResult.Failed("Wrong password, or the backup file is corrupt.")
        }

        val payload = runCatching { JSONObject(plaintext) }.getOrNull()
            ?: return RestoreResult.Failed("Backup decrypted but its content is unreadable.")
        val sessionJson = payload.optJSONObject("session")
            ?: return RestoreResult.Failed("Backup is missing the session.")
        val session = try {
            AlexaSession.fromJson(sessionJson.toString())
        } catch (_: Exception) {
            return RestoreResult.Failed("Backup session is unreadable.")
        }
        val widgetData = payload.optJSONObject("favorites")
            ?.let { WidgetData.fromJson(it.toString()) }
            ?: WidgetData()
        val userAgentOverride = payload.optString("userAgentOverride")
            .takeIf { it.isNotBlank() && it != "null" }

        // Account binding: a backup only restores into the account it was
        // exported from. Primary check is the Amazon account ID (lc-main
        // cookie); the refresh token is the fallback when the cookie is
        // absent from both sides.
        val backupAccount = accountRef(session).accountId
        val currentAccount = accountRef(current).accountId
        val mismatch = when {
            backupAccount != null && currentAccount != null -> backupAccount != currentAccount
            else -> session.refreshToken.isNotBlank() &&
                session.refreshToken != current.refreshToken
        }
        if (mismatch) {
            return RestoreResult.AccountMismatch(backupAccount, currentAccount)
        }

        return RestoreResult.Ok(session, widgetData, userAgentOverride)
    }

    /** Amazon account ID for a session: the `lc-main` cookie, if present. */
    fun accountId(session: AlexaSession): String? =
        session.cookies["lc-main"]?.takeIf { it.isNotBlank() }

    private data class AccountRef(val marketplace: String, val accountId: String?)

    private fun accountRef(session: AlexaSession) =
        AccountRef(session.marketplace.name, accountId(session))

    private fun randomBytes(size: Int): ByteArray {
        val bytes = ByteArray(size)
        SecureRandom().nextBytes(bytes)
        return bytes
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKey {
        val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
        val derived = factory.generateSecret(
            PBEKeySpec(password.toCharArray(), salt, KDF_ITERATIONS, KEY_BITS),
        )
        // The factory labels the key "PBKDF2WithHmacSHA256"; the AES cipher
        // (strictly on the stock JVM) requires an "AES"-labeled key, so wrap
        // the raw bytes. Behavior is identical on Android.
        return SecretKeySpec(derived.encoded, "AES")
    }

    private fun encrypt(plaintext: ByteArray, password: String, salt: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(plaintext)
    }

    private fun decrypt(ciphertext: ByteArray, password: String, salt: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun decode64(text: String): ByteArray? =
        if (text.isBlank()) null else runCatching { Base64.getDecoder().decode(text) }.getOrNull()
}
