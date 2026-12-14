package app.ascend.feature.premium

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
import app.ascend.core.network.PremiumStatus
import app.ascend.core.network.failure
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.premium.PremiumState
import app.ascend.designsystem.SecureScreen
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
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

/** Plain words for the server's answer. */
fun premiumHeadline(status: PremiumStatus?): String = when {
    status == null || !status.hasPremium -> "Ascend Free"
    status.entitlementType == "founder_lifetime" -> "Lifetime Premium"
    status.entitlementType == "google_play_yearly" -> "Premium, yearly"
    else -> "Premium, monthly"
}

fun premiumDetail(status: PremiumStatus?): String = when {
    status == null -> "We couldn't check your Premium status yet. It will update when you're back online."
    !status.hasPremium -> "Everything you use today stays free."
    status.entitlementType == "founder_lifetime" -> "Founder access. It doesn't renew or expire, and it follows your account to any phone."
    else -> status.expiresAt?.let { "Renews or ends on ${runCatching { OffsetDateTime.parse(it).format(DateTimeFormatter.ofPattern("d MMMM yyyy")) }.getOrDefault(it)}." }
        ?: "Active through Google Play."
}

data class PremiumUi(val checking: Boolean = true, val error: String? = null)

@HiltViewModel
class PremiumViewModel @Inject constructor(private val premium: PremiumRepository) : ViewModel() {
    val state: StateFlow<PremiumState> = premium.state
    private val _ui = MutableStateFlow(PremiumUi())
    val ui: StateFlow<PremiumUi> = _ui.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        _ui.update { it.copy(checking = true, error = null) }
        premium.refresh()
            .onSuccess { _ui.update { it.copy(checking = false) } }
            .onFailure { e -> _ui.update { it.copy(checking = false, error = e.failure.message) } }
    }
}

@Composable
fun PremiumScreen(onBack: () -> Unit, onRedeem: () -> Unit, vm: PremiumViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val status = (state as? PremiumState.Known)?.status
    ScreenFrame("Premium", onBack = onBack, subtitle = "Your plan and access") {
        item { StatusCard(status, ui.checking && status == null) }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.refresh() }) } }
        if (!state.isLifetime) {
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
            item { InfoNotice("Monthly and yearly Premium through Google Play is coming. Nothing is charged in this version.") }
        }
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
