package com.ziyaulhuk.alexa.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ziyaulhuk.alexa.api.CapabilitySnapshot
import com.ziyaulhuk.alexa.api.Endpoint
import com.ziyaulhuk.alexa.api.endpointKind
import com.ziyaulhuk.alexa.api.iconResFor

/** Colors for one tile state: background, text, and icon tint. */
internal data class TileColors(
    val background: Color,
    val content: Color,
    val icon: Color,
)

/**
 * Tile palette, modeled on Apple Home: an "on" device gets a soft, saturated
 * pastel tint matched to its category (a light glows warm amber, a fan reads
 * teal, …), while an "off" device is a single neutral, see-through gray. The
 * tint *is* the state — readable at a glance without reading the label.
 */
internal object TilePalette {
    val onBackground = Color(0xEEF2F2F7)
    val onContent = Color(0xFF1C1C1E)
    val offBackground = Color(0x8C3A3A3C)
    val offContent = Color(0xFFEBEBF5)

    private val onTints = mapOf(
        "light" to TileColors(Color(0xFFFFF3D1), Color(0xFF3A2E00), Color(0xFFB45309)),
        "fan" to TileColors(Color(0xFFD6F1F2), Color(0xFF0B3A40), Color(0xFF0E7C86)),
        "plug" to TileColors(Color(0xFFDCF3DF), Color(0xFF123A1C), Color(0xFF1B7F3B)),
        "switch" to TileColors(Color(0xFFDCE8FB), Color(0xFF12294D), Color(0xFF1E5FB4)),
        "lock" to TileColors(Color(0xFFE7E7EC), Color(0xFF2A2A2E), Color(0xFF5A5A60)),
        "doorbell" to TileColors(Color(0xFFE3E3FB), Color(0xFF1E1E4D), Color(0xFF4B4BC1)),
        "camera" to TileColors(Color(0xFFDFF0FA), Color(0xFF0A2E42), Color(0xFF0369A1)),
        "thermostat" to TileColors(Color(0xFFFCE7DA), Color(0xFF431407), Color(0xFFC2410C)),
        "speaker" to TileColors(Color(0xFFE3E3FB), Color(0xFF1E1E4D), Color(0xFF4B4BC1)),
        "tv" to TileColors(Color(0xFFE3E3FB), Color(0xFF1E1E4D), Color(0xFF4B4BC1)),
        "scene" to TileColors(Color(0xFFF3E3FB), Color(0xFF3A1E4D), Color(0xFF8E4BC1)),
    )

    /** Resolve the colors for a device in its current state. */
    fun forState(kind: String, on: Boolean): TileColors = if (on) {
        onTints[kind]
            ?: TileColors(Color(0xFFF2F2F7), Color(0xFF1C1C1E), Color(0xFF1C1C1E))
    } else {
        TileColors(offBackground, offContent, offContent)
    }
}

/** Short state line for lists and tiles, e.g. "On · 9%". */
internal fun statusText(snapshot: CapabilitySnapshot?): String = when {
    snapshot?.power == null -> "No state"
    snapshot.power.equals("ON", ignoreCase = true) ->
        snapshot.brightness?.let { "On · $it%" } ?: "On"
    else -> "Off"
}

@Composable
internal fun DeviceIcon(kind: String, size: Dp, tint: Color, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(iconResFor(kind)),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}

/** One corner radius shared by every card so all screens use the same shape. */
internal val CardShape = RoundedCornerShape(16.dp)

/** The standard card surface: rounded, flat, on the theme's surface color. */
@Composable
internal fun Modifier.cardSurface(): Modifier =
    this.clip(CardShape).background(MaterialTheme.colorScheme.surface)

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
    )
}

/**
 * iOS-style favorite tile: tap toggles power, long-press opens the device.
 * Mirrors the home-screen widget's tile so both feel like one product.
 */
@Composable
internal fun FavoriteTile(
    endpoint: Endpoint,
    snapshot: CapabilitySnapshot?,
    pending: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val kind = endpointKind(endpoint)
    val on = snapshot?.power.equals("ON", ignoreCase = true)
    val colors = TilePalette.forState(kind, on)
    val status = when {
        pending -> "Updating…"
        snapshot == null -> "Tap to read"
        else -> statusText(snapshot)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(104.dp)
            .graphicsLayer {
                if (on) {
                    this.shape = RoundedCornerShape(20.dp)
                    shadowElevation = 8.dp.toPx()
                    ambientShadowColor = colors.icon.copy(alpha = 0.28f)
                    spotShadowColor = colors.icon.copy(alpha = 0.28f)
                }
            }
            .clip(RoundedCornerShape(20.dp))
            .background(colors.background)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DeviceIcon(kind, 30.dp, colors.icon)
        Spacer(Modifier.height(6.dp))
        Text(
            endpoint.friendlyName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.content,
        )
        Spacer(Modifier.weight(1f))
        Text(
            status,
            maxLines = 1,
            style = MaterialTheme.typography.labelSmall,
            color = colors.content.copy(alpha = 0.62f),
        )
    }
}

/**
 * One row inside a grouped [cardSurface] card: icon, name, confirmed status,
 * chevron. The card provides the background; [showDivider] draws the thin inset
 * separator between rows (aligned to the text, not the icon).
 *
 * In [selecting] mode the row serves the bulk-favorites flow: a leading check
 * marks the selection, tapping toggles it, and the chevron is hidden. The
 * [isFavorite] star is shown in both modes so the user always sees which
 * devices are already pinned to the widget.
 */
@Composable
internal fun DeviceRow(
    endpoint: Endpoint,
    snapshot: CapabilitySnapshot?,
    pending: Boolean,
    onClick: () -> Unit,
    showDivider: Boolean = false,
    isFavorite: Boolean = false,
    selecting: Boolean = false,
    isSelected: Boolean = false,
    onSelect: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val kind = endpointKind(endpoint)
    val on = snapshot?.power.equals("ON", ignoreCase = true)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = if (selecting) { onSelect ?: {} } else onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) {
                SelectionCheck(selected = isSelected)
                Spacer(Modifier.width(12.dp))
            }
            DeviceIcon(
                kind,
                22.dp,
                if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    endpoint.friendlyName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    statusText(snapshot),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (pending) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            if (isFavorite) {
                Icon(
                    Icons.Filled.Star,
                    contentDescription = "Favorite",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            if (!selecting) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(start = 48.dp))
        }
    }
}

/** iOS-style selection check: a filled accent circle with a white tick. */
@Composable
internal fun SelectionCheck(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .then(
                if (selected) {
                    Modifier
                } else {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}
