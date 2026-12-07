package com.ziyaulhuk.alexa.widget

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.alexaWidgetStore by preferencesDataStore(name = "alexa_widget")

/**
 * Small, non-secret cache: which devices are favorites, and the last state
 * Amazon confirmed for each of them. Tokens stay in [com.ziyaulhuk.alexa.auth.SecureSessionStore].
 */
class WidgetStore(context: Context) {

    private val dataStore = context.applicationContext.alexaWidgetStore

    suspend fun read(): WidgetData {
        val prefs = dataStore.data.first()
        return WidgetData.fromJson(prefs[KEY_DATA])
    }

    /**
     * Read-modify-write under DataStore's transaction. The transform must be
     * pure: it can run more than once if the underlying file changes.
     */
    suspend fun update(transform: (WidgetData) -> WidgetData): WidgetData {
        var result = WidgetData()
        dataStore.edit { prefs ->
            val current = WidgetData.fromJson(prefs[KEY_DATA])
            val next = transform(current)
            prefs[KEY_DATA] = next.toJson().toString()
            result = next
        }
        return result
    }

    private companion object {
        val KEY_DATA = stringPreferencesKey("widget_data_v1")
    }
}
