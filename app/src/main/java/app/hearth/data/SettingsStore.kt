package app.hearth.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * Device-local settings. The Claude API key stays on this phone (app-private
 * storage, excluded from backups) and is never written to Firestore.
 */
class SettingsStore(private val context: Context) {
    private val claudeKey = stringPreferencesKey("claude_api_key")

    val claudeApiKey: Flow<String> = context.dataStore.data.map { it[claudeKey].orEmpty() }

    suspend fun currentClaudeApiKey(): String = claudeApiKey.first()

    suspend fun setClaudeApiKey(key: String) {
        context.dataStore.edit { prefs ->
            if (key.isBlank()) prefs.remove(claudeKey) else prefs[claudeKey] = key.trim()
        }
    }
}
