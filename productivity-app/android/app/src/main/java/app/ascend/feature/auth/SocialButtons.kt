package app.ascend.feature.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ascend.R
import app.ascend.core.auth.SocialProvider

/**
 * "Continue with Google" and "Continue with Apple", styled the way each company asks:
 * Google's neutral button with its colour mark, Apple's solid black (white in dark mode).
 * Only providers switched on in Clerk are passed in. Followed by an "or" rule.
 */
@Composable
fun SocialButtons(providers: List<SocialProvider>, busy: SocialProvider?, enabled: Boolean, onClick: (SocialProvider) -> Unit) {
    if (providers.isEmpty()) return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        providers.forEach { provider ->
            val style = buttonStyle(provider, dark)
            SocialButton(provider, style, loading = busy == provider, enabled = enabled, onClick = { onClick(provider) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f))
            Text("or", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.weight(1f))
        }
    }
}

private data class SocialStyle(val container: Color, val content: Color, val border: Color, val icon: Int, val tintIcon: Boolean)

private fun buttonStyle(provider: SocialProvider, dark: Boolean): SocialStyle = when (provider) {
    // Google's sign-in branding: neutral light (#FFFFFF / #747775 / #1F1F1F) or dark (#131314 / #8E918F / #E3E3E3).
    SocialProvider.Google ->
        if (dark) SocialStyle(Color(0xFF131314), Color(0xFFE3E3E3), Color(0xFF8E918F), R.drawable.ic_google_g, tintIcon = false)
        else SocialStyle(Color.White, Color(0xFF1F1F1F), Color(0xFF747775), R.drawable.ic_google_g, tintIcon = false)
    // Apple's button: black with white in light mode, white with black in dark mode.
    SocialProvider.Apple ->
        if (dark) SocialStyle(Color.White, Color.Black, Color.White, R.drawable.ic_apple_logo, tintIcon = true)
        else SocialStyle(Color.Black, Color.White, Color.Black, R.drawable.ic_apple_logo, tintIcon = true)
}

@Composable
private fun SocialButton(provider: SocialProvider, style: SocialStyle, loading: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    OutlinedButton(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, style.border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = style.container,
            contentColor = style.content,
            disabledContainerColor = style.container.copy(alpha = 0.6f),
            disabledContentColor = style.content.copy(alpha = 0.6f),
        ),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = style.content)
            } else {
                Icon(
                    painterResource(style.icon),
                    contentDescription = null,
                    tint = if (style.tintIcon) style.content else Color.Unspecified,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text("Continue with ${provider.label}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    }
}
