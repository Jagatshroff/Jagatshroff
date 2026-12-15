package app.ascend.core.network

import android.content.Context
import app.ascend.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * The address of the Ascend API.
 *
 * Release builds always use the address they were built with. Test (debug) builds can be
 * pointed somewhere else from the "can't reach the server" screen, so a test build
 * installed on a phone can reach a backend running on a computer on the same Wi-Fi
 * without rebuilding. The override is kept in the app's private storage and ignored
 * entirely by release builds.
 */
@Singleton
class ServerAddress internal constructor(
    private val read: () -> String?,
    private val write: (String?) -> Unit,
    private val built: String,
    private val overridable: Boolean,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        read = { prefs(context).getString(KEY, null) },
        write = { value -> prefs(context).edit().apply { if (value == null) remove(KEY) else putString(KEY, value) }.apply() },
        built = BuildConfig.API_BASE_URL,
        overridable = BuildConfig.DEBUG,
    )

    val canChange: Boolean get() = overridable

    /** The address requests go to now. */
    val current: String get() = (if (overridable) read() else null) ?: built

    val builtIn: String get() = built

    /** Saves a new address, or returns why it can't be used. Blank goes back to the built-in one. */
    fun set(input: String): Result<String> {
        if (!overridable) return Result.failure(IllegalStateException("This build always uses its own server."))
        val trimmed = input.trim()
        if (trimmed.isEmpty() || trimmed.trimEnd('/') == built.trimEnd('/')) {
            write(null)
            return Result.success(built)
        }
        val normalised = normalise(trimmed) ?: return Result.failure(
            IllegalArgumentException("Enter an address like http://192.168.1.20:8080"),
        )
        write(normalised)
        return Result.success(normalised)
    }

    /** Rewrites a request built for the built-in address to the current one. */
    internal fun rewrite(url: HttpUrl): HttpUrl {
        val target = current
        if (target == built) return url
        val text = url.toString()
        if (!text.startsWith(built)) return url
        return (target + text.removePrefix(built)).toHttpUrlOrNull() ?: url
    }

    companion object {
        private const val FILE = "server"
        private const val KEY = "api_base_url"

        private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        /** Accepts "192.168.1.20:8080" or "http://host:port[/path]"; returns it with a scheme and a trailing slash. */
        fun normalise(input: String): String? {
            val withScheme = if ("://" in input) input else "http://$input"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            if (url.host.isBlank()) return null
            if (url.query != null || url.fragment != null || url.username.isNotEmpty()) return null
            return url.newBuilder().build().toString().let { if (it.endsWith("/")) it else "$it/" }
        }
    }
}

/** Sends test builds' requests to the address chosen on the phone, if one was. */
class ServerAddressInterceptor(private val address: ServerAddress) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = address.rewrite(request.url)
        return chain.proceed(if (url == request.url) request else request.newBuilder().url(url).build())
    }
}
