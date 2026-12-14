package app.ascend.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.ascend.designsystem.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import app.ascend.BuildConfig
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.AscendWordmark
import app.ascend.designsystem.HeaderButton
import androidx.compose.foundation.layout.Row
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.QuietButton

@Composable
fun AuthScreen(startWithSignUp: Boolean, onBack: () -> Unit, vm: AuthViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (ui.stage == AuthStage.Form) vm.setMode(if (startWithSignUp) AuthMode.SignUp else AuthMode.SignIn) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                HeaderButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = { if (ui.stage == AuthStage.Form) onBack() else vm.backToForm() })
                Spacer(Modifier.weight(1f))
                AscendWordmark()
            }
            val (title, subtitle) = heading(ui)
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            ui.info?.let { InfoNotice(it) }
            ui.error?.let { ErrorNotice(it) }

            when (ui.stage) {
                AuthStage.Form -> {
                    if (ui.mode == AuthMode.SignIn || ui.mode == AuthMode.SignUp) {
                        SocialButtons(ui.social, busy = ui.socialBusy, enabled = !ui.busy, onClick = vm::signInWith)
                    }
                    FormFields(ui, vm)
                }
                AuthStage.SocialFirstName -> OutlinedTextField(
                    value = ui.firstName,
                    onValueChange = { v -> vm.edit { copy(firstName = v.take(60)) } },
                    label = { Text("First name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.submit() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.PersonFirstName },
                )
                AuthStage.VerifySignUp, AuthStage.VerifySignIn -> CodeField(ui.code, onChange = { v -> vm.edit { copy(code = v.filter(Char::isDigit).take(6)) } }, onDone = vm::submit)
                AuthStage.ResetCode -> {
                    CodeField(ui.code, onChange = { v -> vm.edit { copy(code = v.filter(Char::isDigit).take(6)) } }, onDone = {})
                    PasswordField("New password", ui.newPassword, newPassword = true, onChange = { v -> vm.edit { copy(newPassword = v) } }, onDone = vm::submit)
                }
                AuthStage.SecondFactor -> Text(
                    "This account uses two-step verification, which this version of the app can't complete yet. " +
                        "Turn it off in your account settings on the web, or sign in with an email code.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (ui.stage != AuthStage.SecondFactor) {
                PrimaryButton(primaryLabel(ui), vm::submit, Modifier.fillMaxWidth(), enabled = ui.socialBusy == null, loading = ui.busy && ui.socialBusy == null)
            }
            if (ui.stage in setOf(AuthStage.VerifySignIn, AuthStage.VerifySignUp, AuthStage.ResetCode)) {
                QuietButton("Send a new code", vm::resend, Modifier.fillMaxWidth())
            }
            if (ui.stage == AuthStage.Form || ui.stage == AuthStage.SecondFactor) SwitchLinks(ui.mode, vm::setMode)
            Spacer(Modifier.height(8.dp))
            Text(
                "Sign-in is handled by Clerk. Ascend never sees or stores your password. " +
                    "By continuing, including with Google or Apple, you agree to how Ascend uses your data.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val uri = LocalUriHandler.current
            QuietButton("How Ascend uses your data", { uri.openUri(BuildConfig.PRIVACY_POLICY_URL) }, Modifier.fillMaxWidth())
        }
    }
}

private fun heading(ui: AuthUi): Pair<String, String> = when (ui.stage) {
    AuthStage.VerifySignUp -> "Check your email" to "Enter the code we sent to confirm your address."
    AuthStage.VerifySignIn -> "Check your email" to "Enter the code we sent to sign you in."
    AuthStage.ResetCode -> "Choose a new password" to "Enter the code from your email and a new password."
    AuthStage.SecondFactor -> "One more step" to "Your account asks for a second factor."
    AuthStage.SocialFirstName -> "One last thing" to "What should we call you? This is the name you'll see in the app."
    AuthStage.Form -> when (ui.mode) {
        AuthMode.SignUp -> "Create your account" to "It takes a minute. You can delete it any time."
        AuthMode.SignIn -> "Welcome back" to "Sign in to pick up where you left off."
        AuthMode.EmailCode -> "Sign in with a code" to "We'll email you a 6-digit code. No password needed."
        AuthMode.Reset -> "Reset your password" to "We'll email you a code to set a new one."
    }
}

private fun primaryLabel(ui: AuthUi) = when (ui.stage) {
    AuthStage.Form -> when (ui.mode) {
        AuthMode.SignUp -> "Create account"
        AuthMode.SignIn -> "Sign in"
        AuthMode.EmailCode, AuthMode.Reset -> "Email me a code"
    }
    AuthStage.ResetCode -> "Save new password"
    AuthStage.SocialFirstName -> "Finish"
    else -> "Continue"
}

@Composable
private fun FormFields(ui: AuthUi, vm: AuthViewModel) {
    if (ui.mode == AuthMode.SignUp) {
        OutlinedTextField(
            value = ui.firstName,
            onValueChange = { v -> vm.edit { copy(firstName = v.take(60)) } },
            label = { Text("First name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.PersonFirstName },
        )
    }
    OutlinedTextField(
        value = ui.email,
        onValueChange = { v -> vm.edit { copy(email = v.trim().take(254)) } },
        label = { Text("Email") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = if (ui.mode in setOf(AuthMode.SignIn, AuthMode.SignUp)) ImeAction.Next else ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { vm.submit() }),
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress + ContentType.Username },
    )
    if (ui.mode == AuthMode.SignIn || ui.mode == AuthMode.SignUp) {
        PasswordField("Password", ui.password, newPassword = ui.mode == AuthMode.SignUp, onChange = { v -> vm.edit { copy(password = v) } }, onDone = vm::submit)
    }
}

@Composable
private fun PasswordField(label: String, value: String, newPassword: Boolean, onChange: (String) -> Unit, onDone: () -> Unit) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        supportingText = if (newPassword) ({ Text("Use a long password. A short phrase of a few words works well.") }) else null,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = if (visible) "Hide password" else "Show password")
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentType = if (newPassword) ContentType.NewPassword else ContentType.Password },
    )
}

@Composable
private fun CodeField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("6-digit code") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.SmsOtpCode },
    )
}

@Composable
private fun SwitchLinks(mode: AuthMode, setMode: (AuthMode) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        when (mode) {
            AuthMode.SignUp -> QuietButton("I already have an account", { setMode(AuthMode.SignIn) }, Modifier.fillMaxWidth())
            AuthMode.SignIn -> {
                QuietButton("Email me a sign-in code instead", { setMode(AuthMode.EmailCode) }, Modifier.fillMaxWidth())
                QuietButton("Forgot password?", { setMode(AuthMode.Reset) }, Modifier.fillMaxWidth())
                QuietButton("Create a new account", { setMode(AuthMode.SignUp) }, Modifier.fillMaxWidth())
            }
            AuthMode.EmailCode, AuthMode.Reset -> QuietButton("Sign in with a password", { setMode(AuthMode.SignIn) }, Modifier.fillMaxWidth())
        }
    }
}
