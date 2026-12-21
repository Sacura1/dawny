package app.dawny.wallet.ui.screens.onboarding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dawny.wallet.core.NewSecret
import app.dawny.wallet.core.WalletService
import app.dawny.wallet.core.crypto.Bip39
import kotlinx.coroutines.launch

enum class OnboardingPath { Create, Import }

/** Holds the in-progress passcode and phrase across onboarding screens, then forgets them. */
class OnboardingViewModel(private val service: WalletService) : ViewModel() {

    var path by mutableStateOf(OnboardingPath.Create)
        private set
    var mnemonic by mutableStateOf<List<String>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var pin: String? = null

    fun start(path: OnboardingPath) {
        this.path = path
        pin = null
        mnemonic = emptyList()
        error = null
    }

    fun setPin(value: String) {
        pin = value
    }

    fun ensureMnemonic() {
        if (mnemonic.isEmpty()) mnemonic = Bip39.generate(12)
    }

    fun finish(secret: NewSecret, backedUp: Boolean = true, onDone: () -> Unit) {
        val code = pin ?: run {
            error = "Your passcode was lost. Please start again."
            return
        }
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            runCatching { service.createFirstWallet(code, secret, backedUp = backedUp) }
                .onSuccess {
                    onDone()
                    forgetSecrets()
                }
                .onFailure { error = "Dawny couldn't save your wallet. Please try again." }
            busy = false
        }
    }

    private fun forgetSecrets() {
        pin = null
        mnemonic = emptyList()
    }

    override fun onCleared() {
        forgetSecrets()
    }
}
