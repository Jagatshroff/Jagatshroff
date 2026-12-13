package app.groundwork.core.network

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import retrofit2.HttpException

/** A failed API call, with a message that is safe and useful to show. */
data class ApiFailure(val message: String, val code: String? = null, val status: Int? = null, val fields: List<FieldError> = emptyList()) {
    val isOffline get() = status == null && code == "offline"
    val isConflict get() = status == 409
}

val ErrorJson = Json { ignoreUnknownKeys = true }

/** Runs an API call and converts transport and HTTP errors into [ApiFailure]. */
suspend fun <T> apiCall(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (http: HttpException) {
    val body = http.response()?.errorBody()?.string()
    val parsed = body?.let { runCatching { ErrorJson.decodeFromString(ApiErrorBody.serializer(), it) }.getOrNull() }
    val fallback = when (http.code()) {
        401 -> "Your session ended. Sign in again."
        403 -> "You don't have access to that."
        404 -> "That item no longer exists."
        429 -> "You're going a little fast. Wait a moment and try again."
        in 500..599 -> "Our server had a problem. Try again shortly."
        else -> "Something went wrong."
    }
    Result.failure(ApiException(ApiFailure(parsed?.error?.message ?: fallback, parsed?.error?.code, http.code(), parsed?.error?.details.orEmpty())))
} catch (io: IOException) {
    Result.failure(ApiException(ApiFailure("You're offline. We'll keep trying.", "offline")))
}

class ApiException(val failure: ApiFailure) : Exception(failure.message)

val Throwable.failure: ApiFailure
    get() = (this as? ApiException)?.failure ?: ApiFailure(message ?: "Something went wrong.")
