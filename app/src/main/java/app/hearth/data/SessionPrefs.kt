package app.hearth.data

import android.content.Context
import androidx.core.content.edit
import app.hearth.data.remote.SessionStore

/**
 * Keeps the server address and sign-in token in app-private storage. The app
 * opts out of backups, so the token never leaves the phone.
 */
class SessionPrefs(context: Context) : SessionStore {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    override var serverUrl: String
        get() = prefs.getString("server_url", "").orEmpty()
        set(value) = prefs.edit { putString("server_url", value) }
    override var token: String
        get() = prefs.getString("token", "").orEmpty()
        set(value) = prefs.edit { putString("token", value) }
    override var quickConnectId: String
        get() = prefs.getString("quickconnect_id", "").orEmpty()
        set(value) = prefs.edit { putString("quickconnect_id", value) }
    override var userJson: String
        get() = prefs.getString("user", "").orEmpty()
        set(value) = prefs.edit { putString("user", value) }
}
