package com.ziyaulhuk.alexa.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.annotation.SuppressLint
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.ColorFilter
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ziyaulhuk.alexa.R
import com.ziyaulhuk.alexa.api.iconResFor
import com.ziyaulhuk.alexa.ui.MainActivity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Favorites grid modelled on the iPhone Alexa smart-home widget: one tile per
 * light in a 3-column grid, tap a tile to toggle it, plus a manual refresh
 * and an "Open" link in the footer.
 *
 * A tile only ever shows a state Amazon has confirmed. Failures read
 * "Failed"; the tile keeps its last confirmed state while a command runs.
 */
class FavoritesWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = WidgetRepository(context).load()
        provideContent {
            GlanceTheme {
                FavoritesContent(state)
            }
        }
    }
}

class FavoritesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FavoritesWidget()

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        Log.d("AlexaWidget", "Receiver onUpdate: ids=${appWidgetIds.toList()}")
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }
}

@Composable
private fun FavoritesContent(state: WidgetViewState) {
    val data = state.data
    val size = LocalSize.current
    val width = if (size.width.value.isFinite() && size.width > 0.dp) size.width else 300.dp
    val height = if (size.height.value.isFinite() && size.height > 0.dp) size.height else 160.dp

    val columns = if (width >= 250.dp) 3 else 2
    val compact = height < 150.dp
    val rowGap = 16.dp
    // Vertical space consumed by padding and the footer.
    val chrome = 20.dp + if (compact) 0.dp else 26.dp
    val available = height - chrome
    // Fit as many rows as possible (52dp minimum tile), up to four.
    val rows = ((available + rowGap) / (52.dp + rowGap)).toInt().coerceIn(1, 4)
    val maxTiles = columns * rows
    val tileHeight = (available - rowGap * (rows - 1)) / rows
    // Explicit tile width so the gaps are exact Spacers, not a by-product of
    // weight distribution (which Glance renders inconsistently row to row).
    val rowWidth = width - 20.dp
    val tileWidth = (rowWidth - rowGap * (columns - 1)) / columns
    // Like the iPhone widget: the grid floats on the wallpaper; only the
    // message states need an opaque backdrop.
    val gridVisible = state.signedIn && data.devices.isNotEmpty()

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(if (gridVisible) Palette.transparent else GlanceTheme.colors.surface)
            .padding(10.dp),
    ) {
        when {
            !state.signedIn -> MessageState(
                text = "Session expired. Open Smart Home Tiles and sign in again.",
                actionLabel = "Open app",
                modifier = GlanceModifier.defaultWeight(),
            )

            data.devices.isEmpty() -> MessageState(
                text = "No favorites yet. Open the app, then tap “Widget” on a light.",
                actionLabel = "Choose devices",
                modifier = GlanceModifier.defaultWeight(),
            )

            else -> Column(GlanceModifier.defaultWeight()) {
                val visible = data.devices.take(maxTiles)
                visible.chunked(columns).forEachIndexed { rowIndex, rowDevices ->
                    Row(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(top = if (rowIndex == 0) 0.dp else rowGap),
                    ) {
                        rowDevices.forEachIndexed { index, device ->
                            if (index > 0) Spacer(GlanceModifier.width(rowGap))
                            DeviceTile(
                                device = device,
                                width = tileWidth,
                                height = tileHeight,
                            )
                        }
                        // Keep tiles aligned when the last row is not full.
                        if (rowDevices.size < columns) {
                            Spacer(GlanceModifier.defaultWeight())
                        }
                    }
                }
                if (data.devices.size > maxTiles) {
                    Text(
                        text = "+${data.devices.size - maxTiles} more in the app",
                        maxLines = 1,
                        style = TextStyle(
                            fontSize = 9.sp,
                            color = GlanceTheme.colors.onSurfaceVariant,
                        ),
                        modifier = GlanceModifier.padding(top = 2.dp),
                    )
                }
            }
        }

        if (!compact || state.signedIn) {
            WidgetFooter(data = data, signedIn = state.signedIn)
        }
    }
}

@Composable
private fun WidgetFooter(data: WidgetData, signedIn: Boolean) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = when {
            !signedIn -> ""
            data.lastError != null -> data.lastError
            data.updatedAtEpochMs > 0 -> "Updated ${shortTime(data.updatedAtEpochMs)}"
            else -> "Not refreshed yet"
        }
        Text(
            text = label,
            maxLines = 1,
            style = TextStyle(fontSize = 9.sp, color = Palette.footerText),
            modifier = GlanceModifier.defaultWeight(),
        )
        if (signedIn) {
            Text(
                text = "Refresh",
                maxLines = 1,
                style = TextStyle(fontSize = 9.sp, color = Palette.action),
                modifier = GlanceModifier
                    .clickable(actionRunCallback<RefreshWidgetAction>())
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Text(
            text = "Open",
            maxLines = 1,
            style = TextStyle(fontSize = 9.sp, color = Palette.action),
            modifier = GlanceModifier
                .clickable(actionStartActivity<MainActivity>())
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}

/**
 * iOS widget colors, fixed on purpose: the iPhone Alexa widget does not
 * adapt to the theme, and matching it exactly is the goal.
 *
 * The colors must go through ColorProvider(resId): Glance's RemoteViews
 * translator only recognizes its own Fixed/Resource/DayNight ColorProvider
 * classes and silently drops any other implementation (logged as
 * "Unexpected background color modifier"). The resource factory is marked
 * @RestrictTo even though it is the documented public API, hence the
 * suppression.
 */
@SuppressLint("RestrictedApi")
internal object Palette {
    // Tile backgrounds are semi-transparent: the wallpaper shows through a
    // little, and the nearly-opaque light "on" tile reads as highlighted
    // against the darker, more see-through "off" tiles.
    val onBackground: ColorProvider = ColorProvider(R.color.ios_tile_on_background)
    val onContent: ColorProvider = ColorProvider(R.color.ios_tile_on_content)
    val offBackground: ColorProvider = ColorProvider(R.color.ios_tile_off_background)
    val offContent: ColorProvider = ColorProvider(R.color.ios_tile_off_content)
    val footerText: ColorProvider = ColorProvider(R.color.ios_footer_text)
    val action: ColorProvider = ColorProvider(R.color.ios_action)
    val transparent: ColorProvider = ColorProvider(R.color.ios_transparent)
}

@Composable
private fun MessageState(text: String, actionLabel: String, modifier: GlanceModifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            maxLines = 3,
            style = TextStyle(
                fontSize = 11.sp,
                color = GlanceTheme.colors.onSurfaceVariant,
            ),
        )
        Text(
            text = actionLabel,
            maxLines = 1,
            style = TextStyle(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = GlanceTheme.colors.primary,
            ),
            modifier = GlanceModifier
                .padding(top = 6.dp)
                .clickable(actionStartActivity<MainActivity>()),
        )
    }
}

@Composable
private fun RowScope.DeviceTile(device: WidgetDevice, width: Dp, height: Dp) {
    val container: ColorProvider =
        if (device.isOn) Palette.onBackground else Palette.offBackground
    val content: ColorProvider =
        if (device.isOn) Palette.onContent else Palette.offContent

    Column(
        modifier = GlanceModifier
            .width(width)
            .height(height)
            .background(container)
            .cornerRadius(14.dp)
            .clickable(
                actionRunCallback<ToggleDeviceAction>(
                    actionParametersOf(
                        WidgetKeys.EndpointId to device.endpointId,
                        WidgetKeys.TurnOn to !device.isOn,
                    ),
                ),
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            provider = ImageProvider(iconResFor(device.kind)),
            contentDescription = null,
            modifier = GlanceModifier.size(20.dp),
            colorFilter = ColorFilter.tint(content),
        )
        Spacer(GlanceModifier.height(2.dp))
        Text(
            text = device.name,
            maxLines = 1,
            style = TextStyle(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = content,
            ),
        )
        Spacer(GlanceModifier.defaultWeight())
        Text(
            text = statusLine(device),
            maxLines = 1,
            style = TextStyle(fontSize = 10.sp, color = content),
        )
    }
}

private fun statusLine(device: WidgetDevice): String = when {
    device.pending -> "Updating…"
    device.lastError != null -> "Failed"
    device.power == null -> "Tap to read"
    device.isOn -> device.brightness?.let { "On · $it%" } ?: "On"
    else -> "Off"
}

private fun shortTime(epochMs: Long): String =
    TIME_FORMAT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")

object WidgetKeys {
    val EndpointId = ActionParameters.Key<String>("endpointId")
    val TurnOn = ActionParameters.Key<Boolean>("turnOn")
    val Brightness = ActionParameters.Key<Int>("brightness")
}

/**
 * Tap on a tile: let WorkManager run the command. No push happens here —
 * the worker's single confirmed-state push is what the launcher renders.
 */
class ToggleDeviceAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val endpointId = parameters[WidgetKeys.EndpointId] ?: return
        val turnOn = parameters[WidgetKeys.TurnOn] ?: return
        WidgetScheduler.enqueuePowerCommand(context, endpointId, turnOn)
    }
}

/**
 * Manual refresh from the widget header. Runs the read inline (no WorkManager
 * hop) so the tiles update as soon as Amazon answers — the only remaining
 * latency is the network round-trip.
 */
class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        WidgetRepository(context).refreshFromAmazon()
    }
}
