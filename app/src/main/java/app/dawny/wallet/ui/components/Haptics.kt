package app.dawny.wallet.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

fun View.hapticTick() {
    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
}

fun View.hapticConfirm() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.VIRTUAL_KEY,
    )
}

fun View.hapticReject() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT
        else HapticFeedbackConstants.LONG_PRESS,
    )
}
