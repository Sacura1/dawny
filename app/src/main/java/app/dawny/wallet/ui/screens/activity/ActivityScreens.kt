package app.dawny.wallet.ui.screens.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.dawny.wallet.AppContainer
import app.dawny.wallet.core.chain.Units
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.data.TxRecord
import app.dawny.wallet.data.TxStatus
import app.dawny.wallet.data.WalletAccount
import app.dawny.wallet.ui.components.ButtonKind
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyCard
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.DetailRow
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.Hairline
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.MiniIconButton
import app.dawny.wallet.ui.components.ScreenPadding
import app.dawny.wallet.ui.components.TabHeader
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.screens.main.MainActions
import app.dawny.wallet.ui.theme.Dawny

fun relativeTime(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
fun ActivityTab(container: AppContainer, wallet: WalletAccount, actions: MainActions) {
    val c = Dawny.colors
    val records by container.activity.records.collectAsStateWithLifecycle()
    val mine = remember(records, wallet.address) { records.filter { it.involves(wallet.address) } }

    Column(Modifier.fillMaxSize()) {
        TabHeader("Activity")
        if (mine.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(c.surfaceRaised),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.History, null, tint = c.textSecondary, modifier = Modifier.size(28.dp))
                }
                VSpace(16.dp)
                Text("No activity yet", style = Dawny.type.titleSmall, color = c.textPrimary)
                VSpace(6.dp)
                Text(
                    "Transfers you send and receive with ${wallet.name} appear here. Dawny keeps this history on your phone instead of asking a block explorer, so no one learns which addresses are yours.",
                    style = Dawny.type.bodySmall,
                    color = c.textSecondary,
                    textAlign = TextAlign.Center,
                )
                VSpace(80.dp)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(mine, key = { it.hash }) { record ->
                    TxRow(record, owner = wallet.address, compact = false) { actions.openTx(record.hash) }
                }
            }
        }
    }
}

@Composable
fun TxRow(record: TxRecord, owner: String, compact: Boolean, onClick: () -> Unit) {
    val c = Dawny.colors
    val incoming = record.incomingFor(owner)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (compact) 0.dp else ScreenPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(
                    when (record.status) {
                        TxStatus.FAILED -> c.errorSoft
                        TxStatus.PENDING -> c.brandSoft
                        TxStatus.CONFIRMED -> if (incoming) c.successSoft else c.surfaceRaised
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (record.status) {
                TxStatus.PENDING -> CircularProgressIndicator(color = c.brand, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                TxStatus.FAILED -> Icon(Icons.Rounded.Close, null, tint = c.error, modifier = Modifier.size(20.dp))
                TxStatus.CONFIRMED -> Icon(
                    if (incoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    null,
                    tint = if (incoming) c.success else c.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        HSpace(14.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.label ?: if (incoming) "Received ${record.symbol}" else "Sent ${record.symbol}",
                    style = Dawny.type.bodyStrong,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (record.viaAgent) {
                    HSpace(6.dp)
                    Icon(Icons.Rounded.AutoAwesome, "Drafted by agent", tint = c.brand, modifier = Modifier.size(14.dp))
                }
            }
            Text(
                when (record.status) {
                    TxStatus.PENDING -> "Confirming…"
                    TxStatus.FAILED -> "Failed  ·  ${relativeTime(record.createdAt)}"
                    TxStatus.CONFIRMED -> when {
                        record.detected -> "Deposit  ·  ${relativeTime(record.createdAt)}"
                        incoming -> "From ${EthAddress.short(record.from)}  ·  ${relativeTime(record.createdAt)}"
                        record.origin != null -> "${android.net.Uri.parse(record.origin).host ?: record.origin}  ·  ${relativeTime(record.createdAt)}"
                        else -> "To ${EthAddress.short(record.to)}  ·  ${relativeTime(record.createdAt)}"
                    }
                },
                style = Dawny.type.caption,
                color = if (record.status == TxStatus.FAILED) c.error else c.textSecondary,
            )
        }
        // An approval or its removal moves nothing.
        if (record.label == null || record.amount.signum() != 0) Text(
            (if (incoming) "+" else "-") + "${Units.amount(record.amount, record.decimals)} ${record.symbol}",
            style = Dawny.type.label,
            color = when {
                record.status == TxStatus.FAILED -> c.textTertiary
                incoming -> c.success
                else -> c.textPrimary
            },
        )
    }
}

@Composable
/** [onExplore] opens a URL in Dawny's own browser, so looking up a transaction stays in the mixnet. */
fun TxDetailScreen(container: AppContainer, hash: String, onBack: () -> Unit, onExplore: (String) -> Unit) {
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    val records by container.activity.records.collectAsStateWithLifecycle()
    val record = records.firstOrNull { it.hash == hash }
    if (record == null) {
        DawnyScreen(onBack = onBack, title = "Transaction") {
            Text("This transaction isn't in your history.", style = Dawny.type.body, color = c.textSecondary)
        }
        return
    }
    val network = record.network
    val wallets by container.wallets.wallets.collectAsStateWithLifecycle()
    val fromName = wallets.firstOrNull { it.address.equals(record.from, ignoreCase = true) }?.name
    val toName = wallets.firstOrNull { it.address.equals(record.to, ignoreCase = true) }?.name
    val viewer = app.dawny.wallet.ui.screens.main.activeWallet(container)?.address ?: record.from
    val incoming = record.incomingFor(viewer)

    fun copy(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        toast.show("$label copied")
    }

    DawnyScreen(
        onBack = onBack,
        title = "Transaction",
        bottomBar = {
            if (network != null && !record.detected) {
                DawnyButton(
                    "View on ${network.explorer.removePrefix("https://")}",
                    onClick = { onExplore(network.txUrl(record.hash)) },
                    kind = ButtonKind.Secondary,
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                )
            }
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(12.dp)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    record.label?.takeIf { record.amount.signum() == 0 }
                        ?: ((if (incoming) "+" else "-") + "${Units.amount(record.amount, record.decimals)} ${record.symbol}"),
                    style = Dawny.type.headline,
                    textAlign = TextAlign.Center,
                    color = if (incoming) c.success else c.textPrimary,
                )
                VSpace(8.dp)
                val (label, color) = when (record.status) {
                    TxStatus.PENDING -> "Confirming" to c.brand
                    TxStatus.CONFIRMED -> (if (record.detected) "Received" else "Confirmed") to c.success
                    TxStatus.FAILED -> "Failed" to c.error
                }
                Text(label, style = Dawny.type.label, color = color)
                record.error?.let {
                    VSpace(6.dp)
                    Text(it, style = Dawny.type.caption, color = c.textSecondary, textAlign = TextAlign.Center)
                }
            }
            VSpace(24.dp)
            if (record.detected) {
                DawnyCard(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                    DetailRow("To", toName ?: EthAddress.short(record.to, 8, 6), mono = toName == null)
                    Hairline()
                    DetailRow("Network", network?.displayName ?: "Chain ${record.chainId}")
                    Hairline()
                    DetailRow("Noticed", relativeTime(record.createdAt))
                }
                VSpace(12.dp)
                Text(
                    "Dawny noticed this deposit when your balance went up. It doesn't ask a block explorer for your history, " +
                        "because that would tell a third party which addresses are yours, so the sender and transaction hash aren't shown here.",
                    style = Dawny.type.caption,
                    color = c.textTertiary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                VSpace(24.dp)
                return@Column
            }
            DawnyCard(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
                DetailRow("From", fromName ?: EthAddress.short(record.from, 8, 6), mono = fromName == null)
                Hairline()
                DetailRow("To", toName ?: EthAddress.short(record.to, 8, 6), mono = toName == null) {
                    MiniIconButton(Icons.Rounded.ContentCopy, "Copy recipient") { copy("Recipient address", record.to) }
                }
                Hairline()
                record.label?.let {
                    DetailRow("Action", it)
                    Hairline()
                }
                record.origin?.let {
                    DetailRow("Requested by", android.net.Uri.parse(it).host ?: it)
                    Hairline()
                }
                DetailRow("Network", network?.displayName ?: "Chain ${record.chainId}")
                Hairline()
                DetailRow(
                    "Network fee",
                    if (record.sponsored) "Free, paid by Dawny" else "${Units.amount(record.fee, 18)} ${network?.symbol ?: "BNB"}",
                )
                Hairline()
                DetailRow("Nonce", record.nonce.toString())
                record.blockNumber?.let {
                    Hairline()
                    DetailRow("Block", "%,d".format(it))
                }
                Hairline()
                DetailRow("Sent", relativeTime(record.createdAt))
                Hairline()
                DetailRow("Hash", EthAddress.short(record.hash, 8, 6), mono = true) {
                    MiniIconButton(Icons.Rounded.ContentCopy, "Copy hash") { copy("Transaction hash", record.hash) }
                }
            }
            if (record.viaAgent) {
                VSpace(12.dp)
                Text(
                    "Drafted by Dawny Agent and approved by you.",
                    style = Dawny.type.caption,
                    color = c.textTertiary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            VSpace(24.dp)
        }
    }
}
