@file:OptIn(ExperimentalLayoutApi::class)

package app.dawny.wallet.ui.screens.onboarding

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dawny.wallet.core.NewSecret
import app.dawny.wallet.core.crypto.Bip39
import app.dawny.wallet.core.crypto.EthAddress
import app.dawny.wallet.core.crypto.PrivateKeys
import app.dawny.wallet.ui.components.DawnyButton
import app.dawny.wallet.ui.components.DawnyScreen
import app.dawny.wallet.ui.components.HSpace
import app.dawny.wallet.ui.components.LocalToast
import app.dawny.wallet.ui.components.Notice
import app.dawny.wallet.ui.components.PillAction
import app.dawny.wallet.ui.components.ScreenHeader
import app.dawny.wallet.ui.components.SecureContent
import app.dawny.wallet.ui.components.SegmentedControl
import app.dawny.wallet.ui.components.ToastKind
import app.dawny.wallet.ui.components.VSpace
import app.dawny.wallet.ui.theme.Dawny

private sealed interface ImportStatus {
    data object Empty : ImportStatus
    data class Hint(val text: String) : ImportStatus
    data class Invalid(val text: String) : ImportStatus
    data class Ready(val text: String) : ImportStatus
}

@Composable
fun ImportScreen(
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onImport: (NewSecret) -> Unit,
) {
    SecureContent()
    val c = Dawny.colors
    val context = LocalContext.current
    val toast = LocalToast.current
    var mode by remember { mutableIntStateOf(0) }
    var phrase by remember { mutableStateOf("") }
    var keyText by remember { mutableStateOf("") }

    val words = remember(phrase) { Bip39.normalize(phrase) }
    val unknown = remember(words) { words.indices.filter { !Bip39.isWord(words[it]) }.toSet() }
    val phraseStatus: ImportStatus = remember(words, unknown) {
        when {
            words.isEmpty() -> ImportStatus.Empty
            unknown.isNotEmpty() && (unknown.size > 1 || unknown.first() != words.lastIndex || phrase.endsWith(" ")) ->
                ImportStatus.Invalid("\"${words[unknown.first()]}\" isn't a recovery word. Check the spelling.")
            unknown.isNotEmpty() -> ImportStatus.Hint("${words.size} of 12 or 24 words")
            words.size !in Bip39.VALID_WORD_COUNTS -> ImportStatus.Hint("${words.size} of 12 or 24 words")
            else -> when (Bip39.validate(words)) {
                Bip39.Validation.Valid -> ImportStatus.Ready("${words.size} words. Phrase is valid.")
                Bip39.Validation.BadChecksum -> ImportStatus.Invalid("These words don't form a valid phrase. Check the order.")
                else -> ImportStatus.Hint("${words.size} of 12 or 24 words")
            }
        }
    }
    val parsedKey = remember(keyText) { PrivateKeys.parse(keyText) }
    val keyStatus: ImportStatus = remember(keyText, parsedKey) {
        when {
            keyText.isBlank() -> ImportStatus.Empty
            parsedKey != null -> ImportStatus.Ready("Address ${EthAddress.short(EthAddress.fromPrivateKey(parsedKey), 8, 6)}")
            keyText.trim().removePrefix("0x").length < 64 -> ImportStatus.Hint("${keyText.trim().removePrefix("0x").length} of 64 characters")
            else -> ImportStatus.Invalid("That isn't a valid private key.")
        }
    }
    val status = if (mode == 0) phraseStatus else keyStatus

    fun pasteInto(setter: (String) -> Unit) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (text.isNullOrBlank()) {
            toast.show("Clipboard is empty", ToastKind.Info)
            return
        }
        setter(text.trim())
        clipboard.clearPrimaryClip()
        toast.show("Pasted, and clipboard cleared for safety")
    }

    DawnyScreen(
        onBack = onBack,
        bottomBar = {
            if (error != null) {
                Notice(error, kind = ToastKind.Error)
                VSpace(12.dp)
            }
            DawnyButton(
                text = "Import wallet",
                enabled = status is ImportStatus.Ready,
                loading = busy,
                onClick = {
                    if (mode == 0) onImport(NewSecret.Mnemonic(words))
                    else parsedKey?.let { onImport(NewSecret.PrivateKey(it)) }
                },
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            VSpace(8.dp)
            ScreenHeader(
                title = "Import a wallet",
                subtitle = "Bring an existing BNB Chain wallet into Dawny. It is encrypted on this phone and never sent anywhere.",
            )
            VSpace(24.dp)
            SegmentedControl(
                options = listOf("Recovery phrase", "Private key"),
                selected = mode,
                onSelect = { mode = it },
            )
            VSpace(16.dp)
            AnimatedContent(
                targetState = mode,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                label = "importMode",
            ) { current ->
                Column {
                    if (current == 0) {
                        SecretField(
                            value = phrase,
                            onValueChange = { phrase = it.lowercase() },
                            placeholder = "Enter your 12 or 24 words, separated by spaces",
                            minHeight = 132,
                            invalid = status is ImportStatus.Invalid,
                            onPaste = { pasteInto { phrase = it.lowercase() } },
                        )
                        if (words.isNotEmpty()) {
                            VSpace(14.dp)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                words.forEachIndexed { i, word ->
                                    WordChip(i + 1, word, unknown = i in unknown && (i != words.lastIndex || phrase.endsWith(" ")))
                                }
                            }
                        }
                    } else {
                        SecretField(
                            value = keyText,
                            onValueChange = { keyText = it.trim() },
                            placeholder = "Paste your private key (64 hex characters)",
                            minHeight = 96,
                            invalid = status is ImportStatus.Invalid,
                            onPaste = { pasteInto { keyText = it } },
                        )
                    }
                }
            }
            VSpace(14.dp)
            StatusLine(status)
            VSpace(24.dp)
        }
    }
}

@Composable
private fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    minHeight: Int,
    invalid: Boolean,
    onPaste: () -> Unit,
) {
    val c = Dawny.colors
    val shape = RoundedCornerShape(18.dp)
    val border by animateColorAsState(if (invalid) c.error else c.border, tween(160), label = "fieldBorder")
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight.dp)
            .clip(shape)
            .background(c.surface)
            .border(1.dp, border, shape)
            .padding(16.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = Dawny.type.mono.copy(color = c.textPrimary, fontSize = 15.sp, lineHeight = 24.sp),
            cursorBrush = SolidColor(c.textPrimary),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 40.dp),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(placeholder, style = Dawny.type.body, color = c.textTertiary)
                }
                inner()
            },
        )
        PillAction(
            text = "Paste",
            icon = Icons.Rounded.ContentPaste,
            onClick = onPaste,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

@Composable
private fun WordChip(number: Int, word: String, unknown: Boolean) {
    val c = Dawny.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (unknown) c.errorSoft else c.surfaceRaised)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$number", style = Dawny.type.monoSmall, color = if (unknown) c.error else c.textTertiary)
        HSpace(6.dp)
        Text(word, style = Dawny.type.monoSmall, color = if (unknown) c.error else c.textPrimary)
    }
}

@Composable
private fun StatusLine(status: ImportStatus) {
    val c = Dawny.colors
    val (text, color, icon) = when (status) {
        ImportStatus.Empty -> Triple(null, c.textTertiary, null)
        is ImportStatus.Hint -> Triple(status.text, c.textSecondary, null)
        is ImportStatus.Invalid -> Triple(status.text, c.error, Icons.Rounded.ErrorOutline)
        is ImportStatus.Ready -> Triple(status.text, c.success, Icons.Rounded.CheckCircle)
    }
    if (text == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = color, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        }
        Text(text, style = Dawny.type.bodySmall, color = color)
    }
}
