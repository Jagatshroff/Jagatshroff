package app.ascend.feature.premium

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.ascend.designsystem.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ascend.BuildConfig
import app.ascend.core.billing.BillingRepository
import app.ascend.core.billing.Checkout
import app.ascend.core.billing.Plan
import app.ascend.core.billing.PlanOffer
import app.ascend.core.network.PremiumStatus
import app.ascend.core.network.failure
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.premium.PremiumState
import app.ascend.designsystem.SecureScreen
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.OptionCard
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.rememberReduceMotion
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val LIFETIME_MESSAGE = "Founder Lifetime Premium activated. Your Ascend Premium access is permanent."

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy")

private fun day(iso: String?): String? =
    iso?.let { runCatching { OffsetDateTime.parse(it).format(DATE) }.getOrDefault(it) }

/** Plain words for the server's answer. */
fun premiumHeadline(status: PremiumStatus?): String = when {
    status == null || !status.hasPremium -> "Ascend Free"
    status.entitlementType == "founder_lifetime" -> "Lifetime Premium"
    status.entitlementType == "google_play_yearly" -> "Premium, yearly"
    else -> "Premium, monthly"
}

/**
 * What the server knows about the subscription, in words. Every sentence here is
 * based on the state Google reported to the server, never on what the phone thinks.
 */
fun premiumDetail(status: PremiumStatus?): String {
    if (status == null) return "We couldn't check your Premium status yet. It will update when you're back online."
    if (status.hasPremium && status.entitlementType == "founder_lifetime") {
        return "Founder access. It doesn't renew or expire, and it follows your account to any phone."
    }
    val sub = status.subscription
    val until = day(sub?.expiresAt ?: status.expiresAt)
    return when (sub?.state) {
        "active" -> if (sub.autoRenewing) "Renews on $until through Google Play." else "Canceled. Premium stays on until $until."
        "canceled" -> if (status.hasPremium) "Canceled. Premium stays on until $until." else "Your subscription ended on $until."
        "in_grace_period" -> "Google Play couldn't take your last payment. Update your payment method in Google Play to keep Premium."
        "on_hold" -> "Premium is off because Google Play couldn't take your payment. Update your payment method in Google Play to turn it back on."
        "paused" -> "Your subscription is paused in Google Play. Premium comes back when it resumes."
        "pending" -> BillingRepository.PENDING_MESSAGE
        "pending_purchase_canceled" -> "The pending payment was canceled, so the subscription didn't start."
        "revoked" -> "Your Google Play subscription was refunded and has ended."
        "expired" -> "Your subscription ended on $until."
        else -> if (status.hasPremium) until?.let { "Active until $it." } ?: "Active." else "Everything in Ascend is free to use."
    }
}

/** "P1M" → "month", "P1Y" → "year", "P3M" → "3 months". */
fun periodWords(iso: String): String {
    val match = Regex("""P(\d+)([DWMY])""").matchEntire(iso) ?: return iso
    val n = match.groupValues[1].toInt()
    val unit = when (match.groupValues[2]) { "D" -> "day"; "W" -> "week"; "M" -> "month"; else -> "year" }
    return if (n == 1) unit else "$n ${unit}s"
}

/** Subscription states where Google Play still holds a subscription the person can manage. */
private val MANAGEABLE = setOf("active", "canceled", "in_grace_period", "on_hold", "paused")

fun manageUrl(productId: String?): String =
    "https://play.google.com/store/account/subscriptions?package=${BuildConfig.APPLICATION_ID}" +
        (productId?.let { "&sku=$it" } ?: "")

sealed interface Plans {
    data object Loading : Plans
    data class Ready(val offers: List<PlanOffer>) : Plans
    data class Unavailable(val message: String) : Plans
}

data class PremiumUi(
    val checking: Boolean = true,
    val error: String? = null,
    val plans: Plans = Plans.Loading,
    val selected: Plan = Plan.Yearly,
    val restoring: Boolean = false,
    val restoreMessage: String? = null,
)

@HiltViewModel
class PremiumViewModel @Inject constructor(
    private val premium: PremiumRepository,
    private val billing: BillingRepository,
) : ViewModel() {
    val state: StateFlow<PremiumState> = premium.state
    val checkout: StateFlow<Checkout> = billing.checkout
    private val _ui = MutableStateFlow(PremiumUi())
    val ui: StateFlow<PremiumUi> = _ui.asStateFlow()

    init {
        refresh()
        loadPlans()
    }

    fun refresh() = viewModelScope.launch {
        _ui.update { it.copy(checking = true, error = null) }
        premium.refresh()
            .onSuccess { _ui.update { it.copy(checking = false) } }
            .onFailure { e -> _ui.update { it.copy(checking = false, error = e.failure.message) } }
    }

    fun loadPlans() = viewModelScope.launch {
        _ui.update { it.copy(plans = Plans.Loading) }
        billing.offers()
            .onSuccess { offers ->
                _ui.update { ui ->
                    val selected = if (offers.any { it.plan == ui.selected }) ui.selected else offers.first().plan
                    ui.copy(plans = Plans.Ready(offers), selected = selected)
                }
            }
            .onFailure { e -> _ui.update { it.copy(plans = Plans.Unavailable(BillingRepository.messageFor(e))) } }
    }

    fun select(plan: Plan) = _ui.update { it.copy(selected = plan) }

    fun subscribe(activity: Activity?) {
        val offer = (ui.value.plans as? Plans.Ready)?.offers?.firstOrNull { it.plan == ui.value.selected } ?: return
        if (activity == null || checkout.value.busy) return
        _ui.update { it.copy(restoreMessage = null) }
        viewModelScope.launch { billing.buy(activity, offer) }
    }

    /** The Play product, once the server has said which one; used for the "Manage" link. */
    val productId: String? get() = billing.productId

    fun retryConfirm() = viewModelScope.launch { billing.retryConfirm() }

    fun dismiss() = billing.dismiss()

    fun restore() {
        if (ui.value.restoring || checkout.value.busy) return
        _ui.update { it.copy(restoring = true, restoreMessage = null) }
        billing.dismiss()
        viewModelScope.launch {
            val report = billing.restore()
            _ui.update { it.copy(restoring = false, restoreMessage = report.message) }
        }
    }
}

@Composable
fun PremiumScreen(onBack: () -> Unit, onRedeem: () -> Unit, vm: PremiumViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val checkout by vm.checkout.collectAsStateWithLifecycle()
    val status = (state as? PremiumState.Known)?.status
    val sub = status?.subscription
    val activity = LocalActivity.current
    val uri = LocalUriHandler.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(checkout) {
        when (checkout) {
            Checkout.Done -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            is Checkout.Failed, is Checkout.NotConfirmed -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
            else -> Unit
        }
    }
    // Someone with Premium, or with a subscription Google Play still holds, manages it there instead of buying again.
    val holdsSubscription = sub != null && (sub.state in MANAGEABLE || sub.state == "pending")
    val canBuy = status != null && !status.hasPremium && !holdsSubscription
    val productId = vm.productId

    ScreenFrame("Premium", onBack = onBack, subtitle = "Your plan and access") {
        item { StatusCard(status, ui.checking && status == null) }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.refresh() }) } }
        if (checkout !is Checkout.Idle && !checkout.busy || checkout is Checkout.Confirming) {
            item { CheckoutNotice(checkout, onRetry = { vm.retryConfirm() }) }
        }

        if (state.isLifetime) {
            if (sub != null && sub.autoRenewing && sub.state in MANAGEABLE) {
                item {
                    Panel {
                        Text(
                            "You also have a Google Play subscription that is still renewing. Lifetime Premium already covers you, so you can cancel it in Google Play.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        SecondaryButton("Manage subscription", { uri.openUri(manageUrl(productId)) }, Modifier.fillMaxWidth())
                    }
                }
            }
        } else {
            if (canBuy) {
                item {
                    PlansPanel(
                        plans = ui.plans,
                        selected = ui.selected,
                        busy = checkout.busy || ui.restoring,
                        loading = checkout.busy,
                        onSelect = vm::select,
                        onSubscribe = { vm.subscribe(activity) },
                        onRetry = { vm.loadPlans() },
                    )
                }
            }
            if (holdsSubscription) {
                item {
                    Panel {
                        Text("Your subscription", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Change your payment method, cancel or resume in Google Play. Canceling stops renewal; Premium stays on until the end of the period you paid for.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SecondaryButton("Manage subscription", { uri.openUri(manageUrl(productId)) }, Modifier.fillMaxWidth())
                    }
                }
            }
            if (status?.hasPremium != true) item {
                Panel {
                    Text("Already subscribed?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "If you subscribed on another phone or reinstalled Ascend, restore it from the Google account on this phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ui.restoreMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    SecondaryButton(
                        if (ui.restoring) "Restoring…" else "Restore purchases",
                        { vm.restore() },
                        Modifier.fillMaxWidth(),
                        enabled = !ui.restoring && !checkout.busy,
                    )
                }
            }
            item {
                Panel {
                    Text("Have a code?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Redeem it here to add Premium to this account.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SecondaryButton("Redeem code", onRedeem, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun PlansPanel(
    plans: Plans,
    selected: Plan,
    busy: Boolean,
    loading: Boolean,
    onSelect: (Plan) -> Unit,
    onSubscribe: () -> Unit,
    onRetry: () -> Unit,
) {
    Panel {
        Text("Premium", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Premium pays for Ascend's development. Every feature stays available to everyone, with or without it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (plans) {
            Plans.Loading -> LoadingBlock()
            is Plans.Unavailable -> ErrorNotice(plans.message, onRetry = onRetry)
            is Plans.Ready -> {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    plans.offers.forEach { offer ->
                        OptionCard(
                            title = if (offer.plan == Plan.Yearly) "Yearly" else "Monthly",
                            detail = "${offer.formattedPrice} every ${periodWords(offer.billingPeriod)}",
                            selected = offer.plan == selected,
                            onClick = { if (!busy) onSelect(offer.plan) },
                        )
                    }
                }
                val offer = plans.offers.firstOrNull { it.plan == selected }
                if (offer != null) {
                    PrimaryButton(
                        "Subscribe",
                        onSubscribe,
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        loading = loading,
                    )
                    Text(
                        "${offer.formattedPrice} every ${periodWords(offer.billingPeriod)}, charged to your Google Play account. " +
                            "It renews automatically until you cancel. Cancel any time in Google Play; Premium stays on until the end of the period you paid for.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CheckoutNotice(checkout: Checkout, onRetry: () -> Unit) {
    when (checkout) {
        Checkout.Confirming -> InfoNotice("Confirming your purchase with Google Play…")
        Checkout.Pending -> InfoNotice(BillingRepository.PENDING_MESSAGE)
        Checkout.Done -> InfoNotice("Premium is on. Thank you for supporting Ascend.")
        Checkout.Canceled -> InfoNotice("Purchase canceled. You weren't charged.")
        is Checkout.Failed -> ErrorNotice(checkout.message)
        is Checkout.NotConfirmed -> ErrorNotice(checkout.message, onRetry = onRetry)
        Checkout.Idle, Checkout.Opening, Checkout.InGooglePlay -> Unit
    }
}

@Composable
private fun StatusCard(status: PremiumStatus?, checking: Boolean) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            val lifetime = status?.entitlementType == "founder_lifetime" && status.hasPremium
            Box(
                Modifier.size(44.dp).background(
                    if (status?.hasPremium == true) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceContainerHighest,
                    CircleShape,
                ),
                contentAlignment = Alignment.Center,
            ) {
                if (status?.hasPremium == true) {
                    Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondary)
                } else {
                    Icon(Icons.Outlined.WorkspacePremium, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (checking) "Checking…" else premiumHeadline(status),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                if (lifetime) Text("Founder", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            }
        }
        if (!checking) Text(premiumDetail(status), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The redeem screen's states. The code itself lives only in the text field. */
sealed interface RedeemStage {
    data object Entering : RedeemStage
    data object Sending : RedeemStage
    data class Failed(val message: String) : RedeemStage
    data class Done(val alreadyActive: Boolean) : RedeemStage
}

@HiltViewModel
class RedeemViewModel @Inject constructor(private val premium: PremiumRepository) : ViewModel() {
    private val _stage = MutableStateFlow<RedeemStage>(RedeemStage.Entering)
    val stage: StateFlow<RedeemStage> = _stage.asStateFlow()

    fun canSubmit(code: String) = code.count { it.isLetterOrDigit() } >= 8 && _stage.value !is RedeemStage.Sending

    fun redeem(code: String) {
        if (!canSubmit(code)) return
        _stage.value = RedeemStage.Sending
        viewModelScope.launch {
            premium.redeem(code.trim())
                .onSuccess { _stage.value = RedeemStage.Done(it.alreadyActive) }
                .onFailure { e -> _stage.value = RedeemStage.Failed(e.failure.message) }
        }
    }

    fun edit() {
        if (_stage.value is RedeemStage.Failed) _stage.value = RedeemStage.Entering
    }
}

@Composable
fun RedeemCodeScreen(onBack: () -> Unit, onDone: () -> Unit, vm: RedeemViewModel = hiltViewModel()) {
    val stage by vm.stage.collectAsStateWithLifecycle()
    SecureScreen()
    // Held only in this composition; cleared on submit and never saved or restored.
    var code by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(stage) {
        when (stage) {
            is RedeemStage.Done -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            is RedeemStage.Failed -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
            else -> Unit
        }
    }

    ScreenFrame("Redeem code", onBack = onBack, subtitle = "Add Premium to this account") {
        item {
            AnimatedContent(stage is RedeemStage.Done, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "redeem") { done ->
                if (done) {
                    Success((stage as? RedeemStage.Done)?.alreadyActive == true, onDone)
                } else {
                    Panel {
                        Text(
                            "Enter the code exactly as you received it. Spaces and capital letters don't matter.",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.take(80); vm.edit() },
                            label = { Text("Code") },
                            singleLine = true,
                            enabled = stage !is RedeemStage.Sending,
                            isError = stage is RedeemStage.Failed,
                            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { if (vm.canSubmit(code)) { vm.redeem(code); code = "" } }),
                            trailingIcon = {
                                IconButton(onClick = { visible = !visible }) {
                                    Icon(
                                        if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (visible) "Hide code" else "Show code",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        (stage as? RedeemStage.Failed)?.let {
                            Text(
                                it.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        PrimaryButton(
                            "Redeem",
                            { vm.redeem(code); code = "" },
                            Modifier.fillMaxWidth(),
                            enabled = vm.canSubmit(code),
                            loading = stage is RedeemStage.Sending,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Success(alreadyActive: Boolean, onDone: () -> Unit) {
    val reduceMotion = rememberReduceMotion()
    var shown by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(
        if (shown) 1f else 0.6f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "check",
    )
    Column(
        Modifier.fillMaxWidth().padding(vertical = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(color = MaterialTheme.colorScheme.secondary, shape = CircleShape, modifier = Modifier.size(88.dp).scale(scale)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondary, modifier = Modifier.size(44.dp))
            }
        }
        Text("Lifetime Premium", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Text(
            if (alreadyActive) "This code is already on your account. Your Ascend Premium access is permanent." else LIFETIME_MESSAGE,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        PrimaryButton("Done", onDone, Modifier.fillMaxWidth())
    }
}
