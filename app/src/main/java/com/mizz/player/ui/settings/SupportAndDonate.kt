package com.mizz.player.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mizz.player.ui.components.OledHairlineDivider
import com.mizz.player.ui.theme.MizzSpacing
import com.mizz.player.ui.theme.MizzTextStyles
import com.mizz.player.ui.theme.OledColors
import kotlinx.coroutines.delay

/**
 * Single-file open-source & voluntary donation configuration for Mizz.
 *
 * Strictly FOSS / F-Droid / IzzyOnDroid compliant:
 * - Zero proprietary payment SDKs (no Play Billing, no Stripe SDK, no trackers).
 * - External links open via standard Android ACTION_VIEW intents only when tapped.
 * - Direct crypto wallet addresses copy offline via Android ClipboardManager.
 */
object MizzSupportConfig {
    // Public GitHub repository for source verification, bug reports & releases
    const val GITHUB_REPO_URL = "https://github.com/Danushkapramod/mizz"

    // GitHub Sponsors (officially supports Sri Lanka via Stripe Connect Express, 0% platform fee)
    const val GITHUB_SPONSORS_URL = "https://github.com/sponsors/Danushkapramod"

    // Optional Sri Lanka local support (LKR): PayHere link OR copyable local bank / LankaQR reference.
    // Leave blank ("") until needed; hidden automatically when empty.
    const val LOCAL_SRI_LANKA_URL = ""
    const val LOCAL_SRI_LANKA_BANK_DETAILS = ""

    // Direct crypto wallet addresses (borderless, zero middleman fees, offline one-tap copy)
    val CRYPTO_WALLETS: List<CryptoWalletOption> = listOf(
        CryptoWalletOption(
            symbol = "BTC",
            network = "Bitcoin (Native SegWit)",
            address = "bc1qc69r2866f2st6egjw03pa5evvlmwdyju3kcxh4"
        ),
        CryptoWalletOption(
            symbol = "LTC",
            network = "Litecoin (Native SegWit)",
            address = "ltc1qy560fphm92dwrewwvjpu4lmsjzpgd6e9j9nudm"
        ),
        CryptoWalletOption(
            symbol = "BNB",
            network = "BNB Smart Chain (BEP20)",
            address = "0x317596cCCbC1fBeab52Aabefde4E32dE815b60ec"
        ),
        CryptoWalletOption(
            symbol = "ETH",
            network = "Ethereum (ERC20)",
            address = "0x317596cCCbC1fBeab52Aabefde4E32dE815b60ec"
        )
    )

    fun isConfigured(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.isNotEmpty() && !trimmed.contains("YOUR_", ignoreCase = true)
    }
}

data class CryptoWalletOption(
    val symbol: String,
    val network: String,
    val address: String
)

internal fun openExternalUrlSafely(context: Context, url: String): Boolean {
    if (!MizzSupportConfig.isConfigured(url)) return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

private fun copyToClipboard(context: Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

@Composable
fun DonateSupportDialog(
    zeroNetworkOfflineMode: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var copiedKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(copiedKey) {
        if (copiedKey != null) {
            delay(2000L)
            copiedKey = null
        }
    }

    val visibleWallets = remember {
        MizzSupportConfig.CRYPTO_WALLETS.filter { it.address.isNotBlank() }
    }
    val hasLocalUrl = MizzSupportConfig.LOCAL_SRI_LANKA_URL.isNotBlank()
    val hasLocalBank = MizzSupportConfig.LOCAL_SRI_LANKA_BANK_DETAILS.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .heightIn(max = 620.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(OledColors.Surface1)
                .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(18.dp))
                .padding(MizzSpacing.lg)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Support Mizz",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "100% free, open-source & ad-free",
                        style = MaterialTheme.typography.bodySmall,
                        color = OledColors.TextSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = OledColors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(MizzSpacing.md))

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MizzSpacing.md)
            ) {
                // Transparency note
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(OledColors.Surface2)
                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(12.dp))
                        .padding(MizzSpacing.md)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Every feature in Mizz stays free forever. Voluntary donations help fund native DSP work, Android updates, and testing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = OledColors.TextSecondary
                        )
                        if (zeroNetworkOfflineMode) {
                            Text(
                                text = "Strict Offline Mode active · External links open only in your browser when tapped; address copy works offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OledColors.SafetyWarning
                            )
                        }
                    }
                }

                // Section 1: Online Platforms
                Text(
                    text = "GITHUB SPONSORS",
                    style = MizzTextStyles.SectionOverline
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(OledColors.CanvasBlack)
                        .border(1.dp, OledColors.Hairline, RoundedCornerShape(14.dp))
                ) {
                    DonateLinkRow(
                        icon = Icons.Outlined.FavoriteBorder,
                        title = "GitHub Sponsors",
                        subtitle = "0% platform fee · Monthly or one-time via GitHub",
                        isConfigured = MizzSupportConfig.isConfigured(MizzSupportConfig.GITHUB_SPONSORS_URL),
                        onClick = {
                            if (openExternalUrlSafely(context, MizzSupportConfig.GITHUB_SPONSORS_URL)) {
                                statusMessage = "Opening GitHub Sponsors in browser..."
                            } else {
                                statusMessage = "Unable to open GitHub Sponsors link."
                            }
                        }
                    )

                    if (hasLocalUrl) {
                        OledHairlineDivider()
                        DonateLinkRow(
                            icon = Icons.Outlined.AccountBalance,
                            title = "Sri Lanka Local (LKR)",
                            subtitle = "PayHere / Local cards & mobile wallets",
                            isConfigured = MizzSupportConfig.isConfigured(MizzSupportConfig.LOCAL_SRI_LANKA_URL),
                            onClick = {
                                if (openExternalUrlSafely(context, MizzSupportConfig.LOCAL_SRI_LANKA_URL)) {
                                    statusMessage = "Opening local Sri Lanka support link..."
                                } else {
                                    statusMessage = "Unable to open local support link."
                                }
                            }
                        )
                    }

                    if (hasLocalBank) {
                        OledHairlineDivider()
                        DonateCopyRow(
                            icon = Icons.Outlined.AccountBalance,
                            title = "Sri Lanka Bank / LankaQR",
                            subtitle = MizzSupportConfig.LOCAL_SRI_LANKA_BANK_DETAILS,
                            isConfigured = MizzSupportConfig.isConfigured(MizzSupportConfig.LOCAL_SRI_LANKA_BANK_DETAILS),
                            isCopied = copiedKey == "LOCAL_BANK",
                            onClick = {
                                if (MizzSupportConfig.isConfigured(MizzSupportConfig.LOCAL_SRI_LANKA_BANK_DETAILS) &&
                                    copyToClipboard(context, "Mizz Local Bank Details", MizzSupportConfig.LOCAL_SRI_LANKA_BANK_DETAILS)
                                ) {
                                    copiedKey = "LOCAL_BANK"
                                    statusMessage = "Copied Sri Lanka bank details to clipboard."
                                } else {
                                    statusMessage = "Unable to copy local bank details."
                                }
                            }
                        )
                    }
                }

                // Section 2: Direct Crypto
                if (visibleWallets.isNotEmpty()) {
                    Text(
                        text = "DIRECT CRYPTO (TAP TO COPY)",
                        style = MizzTextStyles.SectionOverline
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(OledColors.CanvasBlack)
                            .border(1.dp, OledColors.Hairline, RoundedCornerShape(14.dp))
                    ) {
                        visibleWallets.forEachIndexed { index, wallet ->
                            if (index > 0) OledHairlineDivider()
                            val configured = MizzSupportConfig.isConfigured(wallet.address)
                            val key = "${wallet.symbol}_${wallet.network}"
                            DonateCopyRow(
                                icon = Icons.Outlined.AccountBalanceWallet,
                                title = "${wallet.symbol} · ${wallet.network}",
                                subtitle = if (configured) wallet.address else "Wallet address not configured yet",
                                isConfigured = configured,
                                isCopied = copiedKey == key,
                                onClick = {
                                    if (configured && copyToClipboard(context, "${wallet.symbol} (${wallet.network})", wallet.address)) {
                                        copiedKey = key
                                        statusMessage = "Copied ${wallet.symbol} (${wallet.network}) address."
                                    } else {
                                        statusMessage = "Unable to copy ${wallet.symbol} address."
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Status / Feedback banner
            statusMessage?.let { msg ->
                Spacer(modifier = Modifier.height(MizzSpacing.md))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(OledColors.Surface2)
                        .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = msg,
                        style = MizzTextStyles.TabularSmall,
                        color = if (copiedKey != null) OledColors.SignalBitPerfect else OledColors.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun DonateLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isConfigured: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MizzSpacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isConfigured) {
                    SetupPendingBadge()
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = OledColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = "Open link",
            tint = OledColors.TextSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun DonateCopyRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isConfigured: Boolean,
    isCopied: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MizzSpacing.md, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isCopied) OledColors.SignalBitPerfect else OledColors.TextSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isConfigured) {
                    SetupPendingBadge()
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = if (isConfigured) MizzTextStyles.TabularSmall else MaterialTheme.typography.bodySmall,
                color = OledColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(OledColors.Surface2)
                .border(
                    1.dp,
                    if (isCopied) OledColors.SignalBitPerfect else OledColors.HairlineStrong,
                    RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isCopied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = if (isCopied) "Copied" else "Copy",
                    tint = if (isCopied) OledColors.SignalBitPerfect else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (isCopied) "Copied" else "Copy",
                    style = MizzTextStyles.TabularSmall,
                    color = if (isCopied) OledColors.SignalBitPerfect else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun SetupPendingBadge() {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(OledColors.Surface2)
            .border(1.dp, OledColors.HairlineStrong, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = "SETUP",
            style = MizzTextStyles.TabularSmall,
            color = OledColors.TextMuted
        )
    }
}
