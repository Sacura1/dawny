package app.dawny.wallet.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Dawny's line icons: one stroke weight, round ends, drawn on a 24-unit grid. Used where
 * a consistent set matters, like the tab bar and the side menu. Tinted by [androidx.compose.material3.Icon].
 */
object DawnyIcons {
    private fun line(name: String, vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        paths.forEach { data ->
            builder.addPath(
                pathData = addPathNodes(data),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    /** A wallet with its top flap and a clasp on the right. */
    val Wallet: ImageVector by lazy {
        line(
            "Wallet",
            "M17 8V5.5a1.5 1.5 0 0 0-1.5-1.5H6a2 2 0 0 0 0 4h12a1.5 1.5 0 0 1 1.5 1.5V11",
            "M19.5 16.5v2a1.5 1.5 0 0 1-1.5 1.5H6a2 2 0 0 1-2-2V6",
            "M20.5 11v5.5h-4a2.75 2.75 0 0 1 0-5.5z",
        )
    }

    /** Two sparkles. */
    val Agent: ImageVector by lazy {
        line(
            "Agent",
            "M10.5 4l1.6 4.4 4.4 1.6-4.4 1.6-1.6 4.4-1.6-4.4L4.5 10l4.4-1.6z",
            "M17.5 14.5l.75 1.75 1.75.75-1.75.75-.75 1.75-.75-1.75-1.75-.75 1.75-.75z",
        )
    }

    /** A clock turning back: past transactions. */
    val Activity: ImageVector by lazy {
        line(
            "Activity",
            "M3.6 13.2A8.5 8.5 0 1 0 5.6 6.3",
            "M3.5 3.8v3.4h3.4",
            "M12 8v4.2l2.8 1.8",
        )
    }

    /** A compass: the dApp browser. */
    val Browser: ImageVector by lazy {
        line(
            "Browser",
            "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z",
            "M15.6 8.4l-2 5.2-5.2 2 2-5.2z",
        )
    }

    /** A shield with a check. */
    val Privacy: ImageVector by lazy {
        line(
            "Privacy",
            "M12 3l7 2.8v5.4c0 4.4-2.9 8-7 9.8-4.1-1.8-7-5.4-7-9.8V5.8z",
            "M9 12l2.1 2.1L15.2 10",
        )
    }

    /** Two lines of unequal length: opens the side menu. */
    val Menu: ImageVector by lazy {
        line("Menu", "M4 8h16", "M4 16h10")
    }

    val Settings: ImageVector by lazy {
        line(
            "Settings",
            "M4 7h10", "M18 7h2", "M4 17h2", "M10 17h10",
            "M16 5a2 2 0 1 0 0 4a2 2 0 1 0 0-4z",
            "M8 15a2 2 0 1 0 0 4a2 2 0 1 0 0-4z",
        )
    }

    val Wallets: ImageVector by lazy {
        line(
            "Wallets",
            "M4 9.5A2.5 2.5 0 0 1 6.5 7h11A2.5 2.5 0 0 1 20 9.5v8a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17.5z",
            "M7 4h10",
            "M16 13.5h.5",
        )
    }

    val Lock: ImageVector by lazy {
        line(
            "Lock",
            "M6.5 11h11a1.5 1.5 0 0 1 1.5 1.5v6a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 5 18.5v-6A1.5 1.5 0 0 1 6.5 11z",
            "M8 11V8a4 4 0 0 1 8 0v3",
        )
    }

    val Plus: ImageVector by lazy { line("Plus", "M12 5v14", "M5 12h14") }
}
