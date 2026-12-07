# PoC build and hardware test guide

Status: the app builds, installs, signs in to a real account, discovers real endpoints,
reads confirmed state, executes power/brightness commands, and renders a home-screen favorites
widget. The widget's background-update reliability and external-change freshness still need
final hardware checks.

- App id: `com.ziyaulhuk.alexa`
- App name: Smart Home Tiles
- APK: `app/build/outputs/apk/debug/app-debug.apk`
- Project: `C:\code-windows\alexa-app`

## 1. What is implemented

| Area | Implementation |
|---|---|
| Sign-in | `LoginWebViewActivity` loads the PKCE device sign-in URL on `www.<marketplace>` |
| Identity | 92-char `deviceId` (64 hex chars + literal suffix), `frc`, `map-md`, S256 PKCE |
| Device registration | `POST https://api.<marketplace>/auth/register` with code + verifier |
| Tokens | Bearer access token, refresh token, proactive refresh 120 s before expiry |
| Alexa cookies | `POST https://www.<marketplace>/ap/exchangetoken/cookies` |
| CSRF | `Set-Cookie: csrf` from `/api/language` and fallbacks, sent as cookie + header |
| Discovery | GraphQL `CustomerSmartHome`, with legacy-projection fallback |
| State | GraphQL `getEndpointFeatures` with `latencyTolerance: LOW` |
| Control | GraphQL `setEndpointFeatures` (`power`/`turnOn`/`turnOff`, `brightness`/`setBrightness`) |
| Confirmation | Re-read only. Samples at 0 ms, 750 ms, 1.5 s, 3 s, 5 s. Never optimistic. |
| Diagnostics | Raw panes per operation, redacted log, user-agent override, Phoenix comparison |
| Storage | AES-256-GCM key in Android Keystore; refresh token, access token, cookies encrypted |
| Widget | Glance favorites grid, tap-to-toggle power, header refresh, session/status footer |
| Widget cache | DataStore: chosen favorites + last Amazon-confirmed power/brightness/timestamp |
| Widget background work | WorkManager one-shot commands/refresh + 15-minute periodic refresh |

Not in this stage (deliberately): release signing, multi-account, Play Store packaging, Room.
The widget's favorite list is small, so DataStore is used instead of Room for the cache.

## 2. Build

Requirements: JDK 17 and Android SDK platform 37 (already present on this machine).

```powershell
cd "C:\code-windows\alexa-app"
.\gradlew.bat assembleDebug
```

The wrapper is committed (`gradle/wrapper`), pinned to Gradle 9.9.0. Versions are pinned in
`gradle/libs`-free plain form in `app/build.gradle.kts`:

- AGP 9.5.1, built-in Kotlin (do **not** add `org.jetbrains.kotlin.android`)
- Compose compiler plugin 2.4.21
- Compose BOM 2026.09.00 → Compose UI 1.12.1, Material3 1.4.0
  (2026.12.00 requires compileSdk 37.1, which AGP 9.5.1 rejects)
- OkHttp 4.12.0, coroutines 1.11.0, activity-compose 1.13.0, lifecycle 2.11.1

Unit tests:

```powershell
.\gradlew.bat testDebugUnitTest
```

Three JVM tests pin the identity formats that fail silently on Amazon's side
(`deviceId` = 92 chars, `bytes.fromhex(suffix) == b"#A2IVLV5VM2W81"`, S256 challenge,
per-login randomness).

## 3. Already verified here (no account needed)

- APK installs and launches on the `Medium_Phone` emulator (API 37) and on a Samsung
  Galaxy phone running Android 17 (SDK 37), real Keystore included.
- Compose UI renders: marketplace picker, "Sign in with Amazon", disclaimer.
- Tapping sign-in opens `LoginWebViewActivity` and Amazon's real page loads with our
  PKCE URL: "Sign in or create account", "Enter mobile number or email", "Submit".
  On the Galaxy phone the flow reached the full password step ("Sign in",
  "Amazon password", "Forgot password?"). The page reaches Amazon over HTTPS; the WebView
  is given a normal Chrome mobile UA so it is not treated as an embedded `wv` browser.
- Keystore path: debug builds run an automatic AES-GCM round-trip at startup and log
  `Keystore self-test passed` (also available as a button in Diagnostics).
- `frc` / `map-md` cookies are set before the sign-in page loads, matching the
  `alexa-cookie` proxy sequence.

Not verified here: everything after credential entry. That needs your account.

### 3.1 First real-account run (2026-12-05)

Observed after signing in with a real US account:

- Session: 19 cookies, CSRF ready, regional API base resolved.
- Discovery returned lights **and** Echo speakers, i.e. the
  expanded query was accepted and every controllable endpoint had a modern
  `amzn1.alexa.endpoint.*` id (the app would otherwise refuse to send commands).
- An Amazon Basics dimmer reports
  `applianceTypes/capabilities = ["SWITCH"]` only, yet the state read returned
  `brightnessStateValue = 90` and power `OFF`. Brightness therefore must be derived from
  the state read, not from discovery metadata; the UI now does that.
- Echo endpoints report neither power nor brightness. The UI now hides power/brightness
  controls for endpoints that are not switches/lights/plugs/dimmers and have no power
  value, instead of showing a dead toggle.
- State timestamps on a quiet device were `timeOfSample ≈ 01:42Z` while the read was
  taken at 15:57Z. 01:42Z is many hours earlier, so these look like
  last-change/last-report times, not "sampled now". Repeated reads did not move them,
  which is expected for an unchanged device, but it means the read itself does not
  guarantee freshness; the device→Amazon report is what moves the timestamp.
- No 401/403/429 was seen during login, discovery, or reads.

Still to measure on hardware (blocking the "live widget" claim): an **external** change
(physical wall switch or the official Alexa app) followed by a read, to see whether
`timeOfSample`/`timeOfLastChange` advance and how quickly. Until that is measured, the
widget must show "last updated" rather than imply real-time state.

### 3.2 First widget run (2026-12-05)

- Favorites were added from the app: a plug, a bulb, and a dimmer. Each favorite
  immediately loaded a real state.
- The widget rendered as a 4×2 home-screen card with three tiles, a **Refresh** action,
  an **Updated HH:mm** footer, and **Open**.
- Tapping one tile sent `power/turnOn`, read state back, and the tile changed from
  `Off` to `On · 90%` within about 9 seconds. The persisted JSON showed
  `"power":"ON"` with the new `timeOfSample`.
- A second tap persisted `"power":"OFF"` and the read-back timestamp, but the launcher tile
  still displayed the old `On · 90%` until the app/widget was reopened. A fallback
  per-instance Glance update plus `AlexaWidget` logging was added; this needs one more
  on-device check after unlocking the phone.
- WorkManager is scheduled every 15 minutes, which is Android's minimum periodic interval.
  The widget footer therefore shows the time of the last successful read, not "live".

## 4. Hardware test

Install on the phone (USB debugging on):

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Then, in order:

1. Open **Alexa Home**, pick your marketplace, tap **Sign in with Amazon**.
2. Complete Amazon sign-in (password, OTP/2FA, captcha as prompted).
   The screen closes only after `/auth/register` and the cookie exchange both succeed.
   If it stops with red text, copy that text; it is already redacted.
3. Tap **Refresh devices**. Expect a device list. Note:
   - number of endpoints found,
   - whether the banner "Amazon rejected the expanded discovery query" appears,
   - whether your Amazon Basics dimmer has a modern `amzn1.alexa.endpoint.*` id
     (tap **Raw** on the device card to see `endpointId=`).
4. Tap **Read states**, then open **Diagnostics → STATE**. For the dimmer, record:
   - `powerStateValue`, `brightnessStateValue`,
   - `timeOfSample` and `timeOfLastChange` for both.
5. Toggle the dimmer physically or in the official Alexa app. Wait 5 s, then tap
   **Read** on the card. Does the app show the new state, and did `timeOfSample` advance?
   This is the freshness measurement that decides whether a widget can be honest.
6. Toggle **ON** in the app. Record the confirmation line, e.g.
   `Confirmed after 1240 ms. Amazon sample: ...`. Then toggle **OFF**.
7. Set brightness 50 %, then 10 %, then 100 %. Record whether each is confirmed and the
   reported brightness value (dimmers often quantise, so ±2 is used).
8. Send a command while the device is physically switched off at the wall. Record what
   Amazon acknowledges and what the confirmation read reports.
9. Open **Raw** on the card and tap **Legacy PUT ON (diag)** once, to document whether
   Phoenix returns 403 in your region (expected in late 2026).
10. Leave the app for ~1 hour, then tap **Read**. Does it still work without re-login?
    If the access token expired, the app refreshes it automatically.
11. Optional UA test: if any call returns 403, go to **Diagnostics → API user-agent
    override**, paste a newer PitanguiBridge value, save, and retry. Record which value
    worked.

Finally, tap **Copy diagnostics** and paste it back. It contains timings, HTTP statuses,
endpoint ids, and redacted bodies (no tokens, no cookies, no password).

## 5. What the result means

Decision rules from `docs/alexa-api-analysis.md` §11:

- If discovery gives a stable `amzn1.alexa.endpoint.*` id, `getEndpointFeatures` returns
  power **and** brightness, and `setEndpointFeatures` returns `SUCCESS` confirmed by a
  read-back, the direct-API approach is viable and the widget work can start.
- If state does not follow external changes within a few seconds, the widget must show
  "last updated" and offer manual refresh instead of pretending to be live.
- If commands are not acknowledged or never reflected, stop and reassess before writing
  any widget code.

## 6. Troubleshooting

| Symptom | Likely cause | Action |
|---|---|---|
| Sign-in page blank / error | Network, or Amazon served a block page | Check the WebView error text; retry |
| "no authorization code" | Amazon did not redirect to `/ap/maplanding` | Retry; check marketplace matches the account's region |
| Registration HTTP 400/403 | Stale app version or blocked device identity | Update `Pkce.APP_VERSION` / API UA; report the redacted body |
| Cookie exchange empty | Refresh token was not issued or already invalid | Sign in again; report the body |
| HTTP 401 on every call | Cookies missing or expired | Tap Refresh devices; if it persists, sign in again |
| HTTP 403 on GraphQL | User-agent blocked, or endpoint moved | Use the UA override; report the body |
| HTTP 429 | Throttling | Wait several minutes; do not spam reads |
| Discovery empty | No smart-home devices on that account/marketplace | Confirm the dimmer is in the Alexa app under the same account |
| No `endpointId` | Expanded query rejected, legacy projection used | Report; GraphQL control needs a modern id |
| No brightness control | Discovery/state did not report brightness | Report the raw state; capability mapping may need extending |
