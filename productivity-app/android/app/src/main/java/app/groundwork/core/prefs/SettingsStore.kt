package app.groundwork.core.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.groundwork.designsystem.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settings by preferencesDataStore("settings")

/** Device-local settings. Nothing sensitive is stored here. */
@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val themeKey = stringPreferencesKey("theme")

    val theme: Flow<ThemeMode> = context.settings.data.map { prefs ->
        runCatching { ThemeMode.valueOf(prefs[themeKey] ?: "System") }.getOrDefault(ThemeMode.System)
    }

    suspend fun setTheme(mode: ThemeMode) {
        context.settings.edit { it[themeKey] = mode.name }
    }

    private val reachedMainKey = booleanPreferencesKey("reached_main")

    suspend fun reachedMain(): Boolean = context.settings.data.first()[reachedMainKey] == true

    suspend fun markReachedMain(value: Boolean) {
        context.settings.edit { it[reachedMainKey] = value }
    }

    suspend fun clear() {
        context.settings.edit { it.clear() }
    }
}
