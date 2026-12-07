package com.ziyaulhuk.alexa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ziyaulhuk.alexa.api.KIND_ORDER
import com.ziyaulhuk.alexa.api.endpointKind
import com.ziyaulhuk.alexa.api.kindLabel

/**
 * Devices tab: searchable list grouped by device type.
 *
 * "Choose favorites" turns the list into a multi-select: tap rows to mark
 * them, then add them to the widget (or remove the already-favorited ones)
 * in bulk from the action bar.
 */
@Composable
internal fun DevicesScreen(
    state: UiState,
    viewModel: MainViewModel,
    onOpenDevice: (String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val favorites = remember(state.favorites) { state.favorites.toSet() }

    val filtered = remember(state.devices, query) {
        if (query.isBlank()) state.devices
        else state.devices.filter { it.friendlyName.contains(query, ignoreCase = true) }
    }
    val groups = remember(filtered) {
        KIND_ORDER
            .map { kind -> kind to filtered.filter { endpointKind(it) == kind } }
            .filter { it.second.isNotEmpty() }
    }

    val selectedEndpoints = remember(selected, state.devices) {
        selected.mapNotNull { id -> state.devices.firstOrNull { it.id == id } }
    }
    // "selected" is the desired final set of favorites (pre-populated with the
    // current favorites when selection starts), so adds and removes are the diff
    // against the current set.
    val toAdd = selectedEndpoints.filter { it.id != null && it.id !in favorites }
    val toRemove = remember(favorites, selected, state.devices) {
        favorites.filterNot { it in selected }
            .mapNotNull { id -> state.devices.firstOrNull { it.id == id } }
    }

    fun exitSelection() {
        selecting = false
        selected = emptySet()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 16.dp,
                bottom = if (selecting) 96.dp else 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (selecting) "${selected.size} selected" else "Devices",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (selecting) {
                        TextButton(onClick = ::exitSelection) {
                            Icon(Icons.Filled.Check, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Done")
                        }
                    } else {
                        TextButton(onClick = {
                            selecting = true
                            // Pre-select the current favorites so the user can
                            // deselect them to remove, and add new ones.
                            selected = favorites
                        }) {
                            Icon(Icons.Outlined.Star, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Choose favorites")
                        }
                    }
                }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    placeholder = { Text("Search devices") },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear")
                            }
                        }
                    },
                )
            }
            if (groups.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (query.isBlank()) "No devices discovered."
                        else "No devices match “$query”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
            groups.forEach { (kind, devices) ->
                item(key = "header-$kind") { SectionHeader(kindLabel(kind)) }
                item(key = "group-$kind") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .cardSurface(),
                    ) {
                        devices.forEachIndexed { index, endpoint ->
                            val id = endpoint.id
                            DeviceRow(
                                endpoint = endpoint,
                                snapshot = id?.let { state.states[it] },
                                pending = id != null && id in state.pending,
                                onClick = { onOpenDevice(endpoint.key) },
                                showDivider = index < devices.lastIndex,
                                isFavorite = id != null && id in favorites,
                                selecting = selecting,
                                isSelected = id != null && id in selected,
                                onSelect = {
                                    if (id != null) {
                                        selected = if (id in selected) selected - id else selected + id
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        if (selecting) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                tonalElevation = 8.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (selected.isEmpty()) {
                        Text(
                            "Select devices to add to your favorites",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (toRemove.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                viewModel.updateFavoritesBulk(emptyList(), toRemove)
                                // Keep "selected" as-is: once state.favorites
                                // updates, the diff (and this button) clears.
                            },
                        ) {
                            Text("Remove ${toRemove.size}")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    if (toAdd.isNotEmpty()) {
                        Button(
                            onClick = {
                                viewModel.updateFavoritesBulk(toAdd, emptyList())
                            },
                        ) {
                            Icon(Icons.Filled.Star, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add ${toAdd.size} to favorites")
                        }
                    }
                }
            }
        }
    }
}
