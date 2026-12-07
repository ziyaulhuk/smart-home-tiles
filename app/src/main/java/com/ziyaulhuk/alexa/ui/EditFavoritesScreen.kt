package com.ziyaulhuk.alexa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ziyaulhuk.alexa.api.Endpoint

/**
 * Edit favorites: touch and hold a row, then drag it up or down to reorder.
 * Tap × to remove. The order is kept locally while editing and persisted once
 * when the user taps Done, so the DataStore is not written on every change.
 *
 * The drag uses [detectDragGesturesAfterLongPress] so a quick swipe still
 * scrolls the list, while a press‑and‑hold lifts the row for reordering —
 * the same interaction model as iOS list editing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditFavoritesScreen(
    favorites: List<Endpoint>,
    onDone: (List<String>) -> Unit,
    onRemove: (Endpoint) -> Unit,
    onBack: () -> Unit,
) {
    var order by remember { mutableStateOf(favorites) }
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    // Total vertical space one row occupies (64dp row + 3dp top/bottom padding).
    // Must stay in sync with the row layout below.
    val rowStride = 70.dp

    Scaffold(
        topBar = {
            TopAppBar(
                // Outer app-shell Scaffold already applies the status-bar inset
                // to the NavHost, so this bar must not add it again.
                windowInsets = WindowInsets(0.dp),
                title = { Text("Edit favorites") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            onDone(order.mapNotNull { it.id })
                            onBack()
                        },
                    ) {
                        Text("Done")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        ) {
            item(key = "hint") {
                Text(
                    "Touch and hold, then drag to reorder. Tap × to remove.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
            }
            itemsIndexed(order, key = { _, endpoint -> endpoint.key }) { _, endpoint ->
                val key = endpoint.key
                val isDragged = draggedKey == key
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .padding(vertical = 3.dp)
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            if (isDragged) {
                                translationY = dragOffset
                                val s = 1.04f
                                scaleX = s
                                scaleY = s
                                transformOrigin = TransformOrigin(0.5f, 0.5f)
                                shadowElevation = 14.dp.toPx()
                            }
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isDragged) {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.98f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                        )
                        .pointerInput(key) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggedKey = key
                                    dragOffset = 0f
                                },
                                onDragEnd = {
                                    draggedKey = null
                                    dragOffset = 0f
                                },
                                onDragCancel = {
                                    draggedKey = null
                                    dragOffset = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragOffset += dragAmount.y
                                    val stride = rowStride.toPx()
                                    var i = order.indexOfFirst { it.key == key }
                                    if (i < 0) return@detectDragGesturesAfterLongPress
                                    var list = order
                                    // Crossed a row boundary downward: swap with the next row.
                                    while (dragOffset > stride && i < list.size - 1) {
                                        list = list.toMutableList().apply {
                                            val moved = removeAt(i)
                                            add(i + 1, moved)
                                        }
                                        order = list
                                        dragOffset -= stride
                                        i += 1
                                    }
                                    // Crossed a row boundary upward: swap with the previous row.
                                    while (dragOffset < -stride && i > 0) {
                                        list = list.toMutableList().apply {
                                            val moved = removeAt(i)
                                            add(i - 1, moved)
                                        }
                                        order = list
                                        dragOffset += stride
                                        i -= 1
                                    }
                                },
                            )
                        }
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DeviceIcon(
                        com.ziyaulhuk.alexa.api.endpointKind(endpoint),
                        24.dp,
                        MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        endpoint.friendlyName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        order = order.filterNot { it.key == key }
                        onRemove(endpoint)
                    }) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Remove ${endpoint.friendlyName}",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
