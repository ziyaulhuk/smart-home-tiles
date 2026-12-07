package com.ziyaulhuk.alexa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ziyaulhuk.alexa.api.Endpoint
import com.ziyaulhuk.alexa.api.endpointKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Home tab: the dashboard. An "On now" strip of quick-toggle chips (only
 * visible while at least one device is on), then the favorites tile grid
 * (tap = toggle, long-press = open). The full device list lives in the
 * Devices tab. Pull to refresh.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    state: UiState,
    viewModel: MainViewModel,
    onOpenDevice: (String) -> Unit,
    onEditFavorites: () -> Unit,
) {
    val pullState = rememberPullToRefreshState()
    // Favorites in the user's stored order (not discovery order).
    val favorites = state.favorites.mapNotNull { id ->
        state.devices.firstOrNull { it.id == id }
    }
    val onDevices = state.devices.filter {
        it.id != null && state.states[it.id]?.power?.equals("ON", ignoreCase = true) == true
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .pullToRefresh(
                isRefreshing = state.busy,
                state = pullState,
                onRefresh = { viewModel.refreshDevices() },
            ),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "title") {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Home",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onEditFavorites, enabled = favorites.isNotEmpty()) {
                        Text("Edit")
                    }
                    IconButton(onClick = { viewModel.refreshDevices() }, enabled = !state.busy) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
                // Subtitle: when the data was last confirmed by Amazon, so a
                // stale dashboard is obvious at a glance.
                Text(
                    updatedLabel(state.lastUpdatedEpochMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, start = 2.dp),
                )
            }
        }

        if (onDevices.isNotEmpty()) {
            item(key = "on-header") { SectionHeader("On now") }
            item(key = "on-row") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(end = 16.dp),
                ) {
                    items(onDevices, key = { it.key }) { endpoint ->
                        OnNowChip(
                            endpoint = endpoint,
                            pending = endpoint.id != null && endpoint.id in state.pending,
                            onTap = { viewModel.setPower(endpoint, false) },
                            onLongPress = { onOpenDevice(endpoint.key) },
                        )
                    }
                }
            }
        }

        if (favorites.isEmpty()) {
            item(key = "favorites-empty") {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("No favorites yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Open a device and tap the star to pin it here and to the " +
                                "home-screen widget.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            item(key = "favorites-header") { SectionHeader("Favorites") }
            items(favorites.chunked(2), key = { pair -> pair.first().key }) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pair.forEach { endpoint ->
                        FavoriteTile(
                            endpoint = endpoint,
                            snapshot = endpoint.id?.let { state.states[it] },
                            pending = endpoint.id != null && endpoint.id in state.pending,
                            onTap = {
                                val currentlyOn = endpoint.id
                                    ?.let { state.states[it] }
                                    ?.power
                                    ?.equals("ON", ignoreCase = true) == true
                                viewModel.setPower(endpoint, !currentlyOn)
                            },
                            onLongPress = { onOpenDevice(endpoint.key) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Compact "on" chip in the On-now strip: tap turns the device off,
 * long-press opens it. Uses the widget's "on" tile colors.
 */
@Composable
private fun OnNowChip(
    endpoint: Endpoint,
    pending: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val kind = endpointKind(endpoint)
    val colors = TilePalette.forState(kind, on = true)
    Row(
        modifier = Modifier
            .graphicsLayer {
                this.shape = RoundedCornerShape(16.dp)
                shadowElevation = 4.dp.toPx()
                ambientShadowColor = colors.icon.copy(alpha = 0.25f)
                spotShadowColor = colors.icon.copy(alpha = 0.25f)
            }
            .clip(RoundedCornerShape(16.dp))
            .background(colors.background)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
            .height(52.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DeviceIcon(kind, 20.dp, colors.icon)
        Text(
            endpoint.friendlyName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = colors.content,
        )
        if (pending) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        }
    }
}

/** "Updated 3:45 PM" for the Home subtitle, or a hint when nothing has been read. */
private fun updatedLabel(epochMs: Long): String =
    if (epochMs <= 0) "Not refreshed yet"
    else "Updated ${UPDATED_FORMAT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))}"

private val UPDATED_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
