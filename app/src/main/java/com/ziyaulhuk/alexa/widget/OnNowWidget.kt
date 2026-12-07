package com.ziyaulhuk.alexa.widget

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ziyaulhuk.alexa.R
import com.ziyaulhuk.alexa.ui.MainActivity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Minimal 2×1 "what's on right now" status pill.
 *
 * Glanceable by design: the app icon plus a one-line count ("3 on" / "All off")
 * answers "is anything active?" at a glance. A small widget should not try to
 * be a device list — the named "On now" chips live in the app, one tap away.
 *
 * The whole pill opens the app. It only ever reflects state Amazon has
 * confirmed, so the count is never a guess.
 */
class OnNowWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = WidgetRepository(context).load()
        provideContent {
            GlanceTheme {
                OnNowContent(state)
            }
        }
    }
}

class OnNowWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = OnNowWidget()
}

@Composable
private fun OnNowContent(state: WidgetViewState) {
    val onCount = state.data.devices.count { it.isOn }
    val label = when {
        !state.signedIn -> "Sign in"
        state.data.devices.isEmpty() -> "No favorites"
        onCount == 0 -> "All off"
        else -> "$onCount on"
    }

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Pill.bg)
            .cornerRadius(16.dp)
            .clickable(actionStartActivity<MainActivity>())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Center the [icon][count] group inside the pill. The app icon is the
        // identifying mark: it tells you which app this status comes from.
        Spacer(GlanceModifier.defaultWeight())
        Image(
            provider = ImageProvider(R.mipmap.ic_launcher),
            contentDescription = null,
            modifier = GlanceModifier.size(34.dp),
        )
        Spacer(GlanceModifier.width(10.dp))
        Column {
            Text(
                text = label,
                maxLines = 1,
                style = TextStyle(
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Pill.text,
                ),
            )
            Text(
                text = updatedLabel(state.data.updatedAtEpochMs),
                maxLines = 1,
                style = TextStyle(
                    fontSize = 11.sp,
                    color = Pill.textDim,
                ),
                modifier = GlanceModifier.padding(top = 2.dp),
            )
        }
        Spacer(GlanceModifier.defaultWeight())
    }
}

/** "Updated 3:45 PM", or a hint when nothing has been confirmed yet. */
private fun updatedLabel(epochMs: Long): String =
    if (epochMs <= 0) "Not refreshed yet"
    else "Updated ${UPDATED_FORMAT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))}"

private val UPDATED_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

/**
 * One neutral, see-through gray for the whole pill. This is a status-only
 * widget, so it stays deliberately bland and lets the wallpaper show through.
 * Colors must go through ColorProvider(resId): Glance's RemoteViews translator
 * only accepts its own ColorProvider implementations.
 */
@SuppressLint("RestrictedApi")
private object Pill {
    val bg: ColorProvider = ColorProvider(R.color.onnow_bg)
    val text: ColorProvider = ColorProvider(R.color.onnow_text)
    val textDim: ColorProvider = ColorProvider(R.color.onnow_text_dim)
}
