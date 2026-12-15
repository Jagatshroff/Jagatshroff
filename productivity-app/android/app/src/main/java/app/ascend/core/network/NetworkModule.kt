package app.ascend.core.network

import app.ascend.BuildConfig
import app.ascend.core.auth.AuthRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

val ApiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false // omit nulls: the API treats an absent field as "unchanged"
    encodeDefaults = true
}

/** Adds the Clerk session token. Runs on OkHttp's background threads. */
class AuthInterceptor(private val auth: AuthRepository) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = runBlocking { auth.sessionToken() }
        val request = chain.request().newBuilder().apply {
            if (token != null) header("Authorization", "Bearer $token")
        }.build()
        return chain.proceed(request)
    }
}

/** On a 401, fetches a fresh token once and retries; never loops. */
class TokenRefreshAuthenticator(private val auth: AuthRepository) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.header("X-Token-Retry") != null) return null
        val fresh = runBlocking { auth.sessionToken(forceRefresh = true) } ?: return null
        return response.request.newBuilder()
            .header("Authorization", "Bearer $fresh")
            .header("X-Token-Retry", "1")
            .build()
    }
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun okHttp(auth: AuthRepository, address: ServerAddress): OkHttpClient = OkHttpClient.Builder()
        // Test builds only: the server address chosen on the phone (release builds ignore it).
        .addInterceptor(ServerAddressInterceptor(address))
        .addInterceptor(AuthInterceptor(auth))
        .authenticator(TokenRefreshAuthenticator(auth))
        .connectTimeout(15, TimeUnit.SECONDS)
        // Plan generation can wait on the AI provider for up to ~90 s.
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun api(client: OkHttpClient): AscendApi = Retrofit.Builder()
        .baseUrl(BuildConfig.API_BASE_URL)
        .client(client)
        .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(AscendApi::class.java)
}
