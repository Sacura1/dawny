package app.dawny.wallet.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dawny.wallet.R
import app.dawny.wallet.ui.theme.Dawny

private val avatarPalettes = listOf(
    listOf(Color(0xFFFF4D1F), Color(0xFFFFC46B)),
    listOf(Color(0xFFFF8A3D), Color(0xFFFFD08A)),
    listOf(Color(0xFFE8590C), Color(0xFFFF9F43)),
    listOf(Color(0xFFC2410C), Color(0xFFFB923C)),
    listOf(Color(0xFFF59E0B), Color(0xFFEF4444)),
    listOf(Color(0xFFB45309), Color(0xFFFBBF24)),
)

/** Gradient monogram derived from the wallet address, so each wallet is recognisable. */
@Composable
fun WalletAvatar(name: String, address: String, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val palette = remember(address) {
        avatarPalettes[(address.lowercase().hashCode() and Int.MAX_VALUE) % avatarPalettes.size]
    }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(palette)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().firstOrNull()?.uppercase() ?: "W",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = (size.value * 0.42f).sp,
            style = Dawny.type.label,
        )
    }
}

/** Token logo: bundled artwork when we have it, otherwise a clean monogram. */
@Composable
fun TokenIcon(symbol: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val logo = when (symbol.uppercase()) {
        "BNB" -> R.drawable.token_bnb
        else -> null
    }
    if (logo != null) {
        Image(painterResource(logo), contentDescription = symbol, modifier = modifier.size(size))
    } else {
        Box(
            modifier
                .size(size)
                .clip(CircleShape)
                .background(Dawny.colors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                symbol.take(3).uppercase(),
                style = Dawny.type.caption,
                color = Dawny.colors.textSecondary,
            )
        }
    }
}
