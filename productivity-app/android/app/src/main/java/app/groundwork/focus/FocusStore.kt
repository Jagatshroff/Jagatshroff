package app.groundwork.focus

import android.annotation.SuppressLint
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Durable storage for the active focus session. Writes are synchronous
 * (commit) so the state is on disk before a service can be killed.
 */
@Singleton
class FocusStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("focus_session", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _session = MutableStateFlow(read())
    val session: StateFlow<ActiveFocus?> = _session.asStateFlow()

    private fun read(): ActiveFocus? = prefs.getString(KEY, null)?.let {
        runCatching { json.decodeFromString(ActiveFocus.serializer(), it) }.getOrNull()
    }

    fun current(): ActiveFocus? = _session.value

    // commit() on purpose: the session must be on disk before the process can die,
    // or a restart would lose a running strict session.
    @SuppressLint("ApplySharedPref")
    @Synchronized
    fun update(transform: (ActiveFocus?) -> ActiveFocus?): ActiveFocus? {
        val next = transform(_session.value)
        val editor = prefs.edit()
        if (next == null) editor.remove(KEY) else editor.putString(KEY, json.encodeToString(ActiveFocus.serializer(), next))
        editor.commit()
        _session.value = next
        return next
    }

    /** Remembered between sessions so the picker starts with the last choice. */
    var lastBlockedPackages: Set<String>
        get() = prefs.getStringSet(LAST_BLOCKED, emptySet()).orEmpty()
        set(value) { prefs.edit().putStringSet(LAST_BLOCKED, value).apply() }

    private companion object {
        const val KEY = "active"
        const val LAST_BLOCKED = "last_blocked"
    }
}
