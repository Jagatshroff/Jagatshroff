package app.ascend.core.premium

import app.ascend.core.network.AscendApi
import app.ascend.core.network.PremiumStatus
import app.ascend.core.network.RedeemBody
import app.ascend.core.network.RedeemResult
import app.ascend.core.network.apiCall
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the app currently knows about Premium. */
sealed interface PremiumState {
    /** Not asked yet, or the last check failed: treated as no Premium. */
    data object Unknown : PremiumState
    data class Known(val status: PremiumStatus) : PremiumState

    val hasPremium: Boolean get() = this is Known && status.hasPremium
    val isLifetime: Boolean get() = this is Known && status.hasPremium && status.entitlementType == "founder_lifetime"
}

/**
 * Premium access comes only from the server. The answer is kept in memory for
 * the running app and refreshed on sign-in, on launch, when the app comes back
 * to the front, and after a redemption. Nothing is written to disk, and a
 * failed check never turns Premium on.
 */
@Singleton
class PremiumRepository @Inject constructor(private val api: AscendApi) {
    private val _state = MutableStateFlow<PremiumState>(PremiumState.Unknown)
    val state: StateFlow<PremiumState> = _state.asStateFlow()

    suspend fun refresh(): Result<PremiumStatus> = apiCall { api.premium() }
        .onSuccess { _state.value = PremiumState.Known(it) }
        // Keep a known answer while offline, but never invent one.
        .onFailure { if (_state.value !is PremiumState.Known) _state.value = PremiumState.Unknown }

    /** Sends the code once. The caller clears it from the screen whatever happens. */
    suspend fun redeem(code: String): Result<RedeemResult> = apiCall { api.redeemCode(RedeemBody(code)) }
        .onSuccess { _state.value = PremiumState.Known(it.premium) }

    /** An answer the server sent with another response (a purchase or restore). */
    fun accept(status: PremiumStatus) {
        _state.value = PremiumState.Known(status)
    }

    fun clear() {
        _state.value = PremiumState.Unknown
    }
}
