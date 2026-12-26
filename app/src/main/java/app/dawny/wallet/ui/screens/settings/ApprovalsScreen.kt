package app.dawny.wallet.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.TransferDraft
import app.dawny.wallet.core.WalletException
import app.dawny.wallet.core.chain.Abi
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.data.ApprovalCheck
import app.dawny.wallet.data.TxStatus
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.PillAction
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.TokenLogo
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.theme.Dawny
import kotlinx.coroutines.launch

/** The token approvals this wallet has open, read from the chain, each with a way to revoke it. */
@Composable
fun ApprovalsScreen(container: AppContainer, wallet: WalletAccount, onBack: () -> Unit, onReview: () -> Unit) {
    val c = Dawny.colors
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    val records by container.activity.records.collectAsStateWithLifecycle()
    // "token key spender" of each revocation on its way.
    val revoking = remember(records) {
        records.filter { it.status == TxStatus.PENDING && it.revokes != null && it.from.equals(wallet.address, ignoreCase = true) }
            .map { "${it.tokenKey} ${it.revokes}".lowercase() }.toSet()
    }
    var checks by remember(wallet.address) { mutableStateOf<List<ApprovalCheck>?>(null) }
    var checking by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    var preparing by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(wallet.address, attempt, revoking) {
        checking = true
        checks = container.approvals.check(wallet.address)
        checking = false
    }

    fun revoke(check: ApprovalCheck) {
        val network = check.approval.network ?: return
        if (preparing != null) return
        preparing = check.approval.key
        scope.launch {
            try {
                container.transfers.quote(TransferDraft.revoking(wallet, network, check.approval))
                onReview()
            } catch (e: WalletException) {
                toast.show(e.message ?: "Couldn't prepare this", ToastKind.Error)
            } finally {
                preparing = null
            }
        }
    }

    DawnyScreen(onBack = onBack, title = "Token approvals") {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            Text(
                "Sites and contracts that can spend tokens from ${wallet.name}. Revoking costs a small network fee.",
                style = Dawny.type.bodySmall,
                color = c.textSecondary,
            )
            VSpace(20.dp)
            val list = checks
            when {
                list == null -> Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = c.brand, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    HSpace(12.dp)
                    Text("Checking through the mixnet", style = Dawny.type.body, color = c.textSecondary)
                }
                list.isEmpty() -> DawnyCard {
                    Text("No open approvals", style = Dawny.type.bodyStrong, color = c.textPrimary)
                }
                else -> DawnyCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    list.forEachIndexed { i, check ->
                        if (i > 0) Hairline()
                        val token = check.approval.asToken()
                        ApprovalRow(
                            check = check,
                            status = when {
                                "${token.key} ${check.approval.spender}".lowercase() in revoking -> "Revoking"
                                preparing == check.approval.key -> "Preparing"
                                else -> null
                            },
                            onRevoke = { revoke(check) },
                        )
                    }
                }
            }
            if (list != null && list.any { it.amount == null }) {
                VSpace(14.dp)
                PillAction(if (checking) "Checking" else "Check again", onClick = { if (!checking) attempt++ })
            }
            VSpace(16.dp)
            Text(
                "Lists approvals you confirmed in Dawny from version 0.2.8 on. Ones given by signing a message, or in another wallet app, aren't shown.",
                style = Dawny.type.caption,
                color = c.textTertiary,
            )
            VSpace(24.dp)
        }
    }
}

@Composable
private fun ApprovalRow(check: ApprovalCheck, status: String?, onRevoke: () -> Unit) {
    val c = Dawny.colors
    val approval = check.approval
    val amount = check.amount
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TokenLogo(approval.asToken(), size = 36.dp)
        HSpace(12.dp)
        Column(Modifier.weight(1f)) {
            val symbol = approval.symbol ?: "tokens"
            val decimals = approval.decimals
            Text(
                when {
                    amount == null -> "Couldn't check $symbol"
                    Abi.isUnlimited(amount) -> "Unlimited $symbol"
                    decimals == null -> "Some $symbol"
                    else -> "${Units.amount(amount, decimals)} $symbol"
                },
                style = Dawny.type.bodyStrong,
                color = if (amount != null && Abi.isUnlimited(amount)) c.warning else c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                approval.site ?: "Unknown site",
                style = Dawny.type.caption,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${EthAddress.short(approval.spender)}  ·  ${approval.network?.shortName ?: "Chain ${approval.chainId}"}",
                style = Dawny.type.caption,
                color = c.textTertiary,
            )
        }
        when {
            status != null -> Text(status, style = Dawny.type.label, color = c.textSecondary)
            amount != null -> PillAction("Revoke", onClick = onRevoke)
        }
    }
}
