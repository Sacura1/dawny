package app.dawny.wallet.ui.screens.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnBackdrop
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyMark
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.components.staggerIn
import app.dawny.wallet.ui.theme.Dawny

@Composable
fun WelcomeScreen(onCreate: () -> Unit, onImport: () -> Unit) {
    val c = Dawny.colors
    Box(
        Modifier
            .fillMaxSize()
            .background(c.background),
    ) {
        DawnBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = ScreenPadding),
        ) {
            Spacer(Modifier.weight(1f))
            DawnyMark(size = 64.dp, modifier = Modifier.staggerIn(0, baseDelayMs = 120))
            VSpace(28.dp)
            Text(
                "Dawny",
                style = Dawny.type.display,
                color = c.textPrimary,
                modifier = Modifier.staggerIn(1, baseDelayMs = 120),
            )
            VSpace(12.dp)
            Text(
                "The BNB wallet that leaves no footprints on the network.",
                style = Dawny.type.body.copy(fontSize = Dawny.type.titleSmall.fontSize),
                color = c.textSecondary,
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .staggerIn(2, baseDelayMs = 120),
            )
            VSpace(36.dp)
            Column(Modifier.staggerIn(3, baseDelayMs = 120)) {
                Promise(Icons.Rounded.Hub, "Every request travels through the Nym mixnet")
                VSpace(14.dp)
                Promise(Icons.Rounded.Key, "Your keys are encrypted and never leave this phone")
                VSpace(14.dp)
                Promise(Icons.Rounded.VisibilityOff, "No accounts, no analytics, no trackers")
            }
            Spacer(Modifier.weight(1.1f))
            Column(Modifier.staggerIn(4, baseDelayMs = 120)) {
                DawnyButton("Create a new wallet", onClick = onCreate)
                VSpace(12.dp)
                DawnyButton("I already have a wallet", onClick = onImport, kind = ButtonKind.Secondary)
            }
            VSpace(16.dp)
        }
    }
}

@Composable
private fun Promise(icon: ImageVector, text: String) {
    val c = Dawny.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.surfaceRaised.copy(alpha = 0.8f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = c.textPrimary, modifier = Modifier.size(17.dp))
        }
        HSpace(14.dp)
        Text(text, style = Dawny.type.bodySmall, color = c.textSecondary)
    }
}
