package com.ziyaulhuk.alexa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ziyaulhuk.alexa.api.CapabilitySnapshot
import com.ziyaulhuk.alexa.api.Endpoint
import com.ziyaulhuk.alexa.api.endpointKind
import com.ziyaulhuk.alexa.api.kindLabel
import kotlin.math.roundToInt

/**
 * Full detail for one device: power, brightness, confirmed state, favorite
 * toggle, and the raw/diagnostic data (moved out of the main list).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceDetailScreen(
    state: UiState,
    viewModel: MainViewModel,
    deviceKey: String,
    onBack: () -> Unit,
) {
    val endpoint = state.devices.firstOrNull { it.key == deviceKey }
    val isFavorite = endpoint?.id != null && endpoint.id in state.favorites

    Scaffold(
        topBar = {
            TopAppBar(
                // The outer app-shell Scaffold already applies the status-bar
                // inset to the NavHost, so this bar must not add it again —
                // doing so doubles the gap above the title.
                windowInsets = WindowInsets(0.dp),
                title = {
                    Text(
                        endpoint?.friendlyName ?: "Device",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (endpoint?.supportsWidgetToggle == true && endpoint.id != null) {
                        IconButton(onClick = { viewModel.toggleFavorite(endpoint) }) {
                            Icon(
                                if (isFavorite) Icons.Filled.Star else Icons.Outlined.Star,
                                contentDescription = if (isFavorite) {
                                    "Remove from favorites"
                                } else {
                                    "Add to favorites"
                                },
                                tint = if (isFavorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (endpoint == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "This device is no longer in the list.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onBack) { Text("Go back") }
                }
            }
        } else {
            DeviceDetailContent(
                state = state,
                endpoint = endpoint,
                viewModel = viewModel,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        }
    }
}

@Composable
private fun DeviceDetailContent(
    state: UiState,
    endpoint: Endpoint,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val snapshot = endpoint.id?.let { state.states[it] }
    val pending = endpoint.id != null && endpoint.id in state.pending
    val confirmation = endpoint.id?.let { state.confirmations[it] }
    val kind = endpointKind(endpoint)
    val powerOn = snapshot?.power.equals("ON", ignoreCase = true)
    // Anything that reports power, or is a switch/light/plug/dimmer by
    // metadata, is treated as controllable. Voice-only endpoints (Echo) get
    // no fake controls.
    val looksControllable = endpoint.supportsPowerByMetadata || snapshot?.power != null
    val brightnessKnown = endpoint.supportsBrightnessByMetadata ||
        snapshot?.brightness != null
    var slider by remember(endpoint.key, snapshot?.brightness) {
        mutableFloatStateOf((snapshot?.brightness ?: 100).toFloat())
    }
    val expanded = state.expandedDevice == endpoint.key

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Hero
        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DeviceIcon(
                    kind,
                    48.dp,
                    if (powerOn) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    endpoint.friendlyName,
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                val meta = listOfNotNull(
                    endpoint.manufacturerName,
                    endpoint.modelName,
                    kindLabel(kind),
                ).joinToString(" · ")
                Text(
                    meta.ifBlank { endpoint.capabilitySummary },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }

        // Power
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Power",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (looksControllable) {
                        Switch(
                            checked = powerOn,
                            onCheckedChange = { viewModel.setPower(endpoint, it) },
                            enabled = endpoint.id != null && !pending,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Confirmed: ${statusText(snapshot)} · " +
                        "sample ${shortTimestamp(snapshot?.powerTimeOfSample)} · " +
                        "changed ${shortTimestamp(snapshot?.powerTimeOfLastChange)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pending) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Command in progress. The switch shows the last confirmed " +
                            "state, not the requested state.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (!looksControllable) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "No power feature was reported for this endpoint" +
                            (if (endpoint.id == null) ", and it has no modern endpoint ID." else "."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }

        // Brightness
        if (brightnessKnown) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Brightness", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${slider.roundToInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.width(48.dp),
                        )
                        Slider(
                            value = slider,
                            onValueChange = { slider = it },
                            valueRange = 0f..100f,
                            enabled = endpoint.id != null && !pending,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { viewModel.setBrightness(endpoint, slider.roundToInt()) },
                            enabled = endpoint.id != null && !pending,
                        ) {
                            Text("Apply")
                        }
                    }
                    if (!endpoint.supportsBrightnessByMetadata) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Brightness was not advertised by discovery. Success is " +
                                "only shown after a read-back confirms the value.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }

        // Confirmation
        if (confirmation != null) {
            Text(
                confirmation.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (confirmation.success) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }

        // Details
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Details", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "endpointId=${endpoint.id ?: "missing"}\n" +
                        "entityId=${endpoint.entityId ?: "missing"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    endpoint.capabilitySummary.ifBlank { "No capability metadata" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(
                        onClick = { viewModel.readEndpoint(endpoint) },
                        enabled = endpoint.id != null,
                    ) {
                        Text("Read state")
                    }
                    TextButton(onClick = { viewModel.toggleExpandedDevice(endpoint.key) }) {
                        Text(if (expanded) "Hide raw" else "Show raw")
                    }
                    if (endpoint.entityId != null) {
                        TextButton(onClick = { viewModel.comparePhoenix(endpoint) }) {
                            Text("Phoenix read")
                        }
                    }
                }
                if (expanded) {
                    SelectionContainer {
                        Text(
                            prettyJson(snapshot?.raw ?: endpoint.raw),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        )
                    }
                    if (endpoint.entityId != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { viewModel.tryPhoenixCommand(endpoint, true) }) {
                                Text("Legacy PUT ON (diag)")
                            }
                            OutlinedButton(onClick = { viewModel.tryPhoenixCommand(endpoint, false) }) {
                                Text("Legacy PUT OFF (diag)")
                            }
                        }
                        Text(
                            "The legacy Phoenix PUT is expected to return 403 in some " +
                                "regions in late 2026. It is here only to document that failure.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }
    }
}
