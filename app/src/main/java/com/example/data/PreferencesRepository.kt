package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.floatChatDataStore: DataStore<Preferences> by preferencesDataStore(name = "floatchat_prefs")

enum class OverlayLaunchMode {
    TAB,
    CHAT_BAR,
}

enum class DockEdge {
    RIGHT,
    LEFT,
}

data class FloatChatPreferences(
    val launchMode: OverlayLaunchMode = OverlayLaunchMode.TAB,
    val dockEdge: DockEdge = DockEdge.RIGHT,
    val panelOpacity: Float = 0.96f,
    val autoSmartSuggestions: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.DARK,
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val LAUNCH_MODE = stringPreferencesKey("overlay_launch_mode")
        val DOCK_EDGE = stringPreferencesKey("overlay_dock_edge")
        val PANEL_OPACITY = floatPreferencesKey("overlay_panel_opacity")
        val AUTO_SUGGESTIONS = booleanPreferencesKey("auto_smart_suggestions")
        val THEME_PREF = stringPreferencesKey("theme_preference")
    }

    val preferencesFlow: Flow<FloatChatPreferences> = context.floatChatDataStore.data.map { prefs ->
        FloatChatPreferences(
            launchMode = prefs[Keys.LAUNCH_MODE]?.let { name ->
                OverlayLaunchMode.entries.firstOrNull { it.name == name }
            } ?: OverlayLaunchMode.TAB,
            dockEdge = prefs[Keys.DOCK_EDGE]?.let { name ->
                DockEdge.entries.firstOrNull { it.name == name }
            } ?: DockEdge.RIGHT,
            panelOpacity = (prefs[Keys.PANEL_OPACITY] ?: 0.96f).coerceIn(0.72f, 1.0f),
            autoSmartSuggestions = prefs[Keys.AUTO_SUGGESTIONS] ?: true,
            themePreference = prefs[Keys.THEME_PREF]?.let { name ->
                ThemePreference.entries.firstOrNull { it.name == name }
            } ?: ThemePreference.DARK,
        )
    }

    suspend fun setLaunchMode(mode: OverlayLaunchMode) {
        context.floatChatDataStore.edit { it[Keys.LAUNCH_MODE] = mode.name }
    }

    suspend fun setDockEdge(edge: DockEdge) {
        context.floatChatDataStore.edit { it[Keys.DOCK_EDGE] = edge.name }
    }

    suspend fun setPanelOpacity(opacity: Float) {
        context.floatChatDataStore.edit { it[Keys.PANEL_OPACITY] = opacity.coerceIn(0.72f, 1.0f) }
    }

    suspend fun setAutoSmartSuggestions(enabled: Boolean) {
        context.floatChatDataStore.edit { it[Keys.AUTO_SUGGESTIONS] = enabled }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        context.floatChatDataStore.edit { it[Keys.THEME_PREF] = theme.name }
    }
}
