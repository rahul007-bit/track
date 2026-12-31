package app.track.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.core.content.FileProvider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.core.parser.SmsMasker
import java.io.File

/** Where donated SMS templates go when the user picks "Email" instead of the share sheet. */
const val SUPPORT_EMAIL = "rahulnixonbit@gmail.com"

/** One SMS the user asked to inspect for donation; exactly one id is set. */
data class DonationRequest(
    val sender: String,
    val body: String,
    val payee: String? = null,
    val reviewId: Long? = null,
    val transactionId: Long? = null,
)

/**
 * Full-page consent surface: shows each original next to its exact masked text,
 * explains every substitution, and hands the masked bodies to the system share
 * sheet in one go. The app only downloads app and rules updates, so this page is
 * the only way text can leave.
 */
@Composable
fun DonationScreen(
    requests: List<DonationRequest>,
    onBack: () -> Unit,
    onShared: () -> Unit,
) {
    val context = LocalContext.current
    val masked = remember(requests) {
        requests.map { request ->
            request to SmsMasker.mask(request.sender, request.body, request.payee)
        }
    }
    val payload = remember(masked) {
        masked.joinToString("\n\n") { (_, sms) -> sms.sharePayload }
    }
    var shared by remember(requests) { mutableStateOf(false) }
    var copied by remember(requests) { mutableStateOf(false) }
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val enterAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(180),
        label = "donation-alpha",
    )
    val enterOffset by animateFloatAsState(
        targetValue = if (entered) 0f else 16f,
        animationSpec = tween(200),
        label = "donation-offset",
    )

    BackHandler(onBack = onBack)

    val maskedFileUri = {
        val dir = File(context.cacheDir, "shared-sms").apply { mkdirs() }
        val file = File(dir, "track-masked-sms.txt")
        file.writeText(payload)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    val share = {
        val intent = if (requests.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "track: masked SMS example")
                putExtra(Intent.EXTRA_TEXT, payload)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "track: ${requests.size} masked SMS")
                putExtra(Intent.EXTRA_STREAM, maskedFileUri())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        context.startActivity(Intent.createChooser(intent, "Share masked messages"))
        shared = true
        onShared()
    }

    val email = {
        val intent = if (requests.size == 1) {
            Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:$SUPPORT_EMAIL")
                putExtra(Intent.EXTRA_SUBJECT, "track: masked SMS example")
                putExtra(Intent.EXTRA_TEXT, payload)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                putExtra(Intent.EXTRA_SUBJECT, "track: ${requests.size} masked SMS")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "${requests.size} masked SMS are attached, exported from track.",
                )
                putExtra(Intent.EXTRA_STREAM, maskedFileUri())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Email masked messages"))
        }
        shared = true
        onShared()
    }

    val copy = {
        clipboard.setPrimaryClip(ClipData.newPlainText("track masked SMS", payload))
        copied = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackColors.Background)
            .graphicsLayer {
                alpha = enterAlpha
                translationY = enterOffset.dp.toPx()
            }
            .pointerInput(Unit) { detectTapGestures { } }
            .systemBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackIconButton(
                icon = TrackIcons.Back,
                contentDescription = "Back",
                active = false,
                onClick = onBack,
            )
            Text(
                text = if (requests.size > 1) {
                    "Share ${requests.size} masked messages"
                } else {
                    "Share masked messages"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        HorizontalDivider(color = TrackColors.Divider)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (requests.size > 1) {
                    "Verify each masked preview below before sharing. Names, amounts, accounts, " +
                        "references, dates, and phone numbers are masked on this device."
                } else {
                    "Personal details are masked on this device before sharing. Review the preview below."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TrackColors.TextSecondary,
            )

            masked.forEachIndexed { index, (request, sms) ->
                if (requests.size > 1) {
                    Text(
                        text = "SMS ${index + 1} of ${requests.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextSecondary,
                        modifier = Modifier.padding(top = if (index == 0) 0.dp else 4.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PreviewCard(
                        title = "Original",
                        text = request.body,
                        titleColor = TrackColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    PreviewCard(
                        title = "Masked",
                        text = sms.sharePayload,
                        titleColor = TrackColors.IncomeGreen,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
                shape = CardShape,
                border = BorderStroke(1.dp, TrackColors.Divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "What gets replaced",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = TrackColors.TextPrimary,
                    )
                    Spacer(Modifier.height(8.dp))
                    MaskRuleRow("Amount (₹1 or ₹1 crore)", "Rs.1234, written the way your bank does")
                    MaskRuleRow("Account / card digits", "xx0000")
                    MaskRuleRow("Reference / UPI IDs", "000000000000")
                    MaskRuleRow("Dates", "00-00-0000")
                    MaskRuleRow("Phone numbers", "0000000000")
                    MaskRuleRow("Person / merchant names", "Person A / Merchant A")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Kept: the sender ID, the bank name and the rest of the wording, so messages like this can be recognised.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TrackColors.TextSecondary,
                    )
                }
            }

            if (shared) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = TrackColors.IncomeGreen.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (requests.size > 1) {
                                "${requests.size} SMS shared"
                            } else {
                                "Shared"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = TrackColors.IncomeGreen,
                        )
                        Text(
                            text = "Only the masked text left track. You can share again, email it, or copy it below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TrackColors.TextSecondary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            Button(shape = ControlShape, 
                onClick = share,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when {
                        shared -> "Share again"
                        requests.size > 1 -> "Share ${requests.size} masked SMS"
                        else -> "Share masked SMS"
                    },
                )
            }
            TrackOutlinedButton(
                onClick = email,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Email to $SUPPORT_EMAIL")
            }
            TrackTextButton(
                onClick = copy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (copied) "Copied" else "Copy masked text",
                    color = TrackColors.TextPrimary,
                )
            }
            Text(
                text = "Share opens any app; Email opens a draft to the address above. Nothing is sent automatically.",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )

            if (shared) {
                TrackTextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                    Text("Done", color = TrackColors.TextSecondary)
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Closing this page sends nothing. You can review or share again later.",
                style = MaterialTheme.typography.labelSmall,
                color = TrackColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun PreviewCard(
    title: String,
    text: String,
    titleColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.SurfaceVariant),
        shape = ControlShape,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = titleColor,
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = TrackColors.TextPrimary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun MaskRuleRow(what: String, maskedAs: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = what,
            style = MaterialTheme.typography.labelSmall,
            color = TrackColors.TextSecondary,
        )
        Text(
            text = maskedAs,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = TrackColors.TextPrimary,
        )
    }
}

/** Compact consent prompt reused in review and transaction sheets. */
@Composable
fun DonationPromptCard(
    subtitle: String,
    donated: Boolean = false,
    onPreview: () -> Unit,
) {
    val highlight = if (donated) TrackColors.IncomeGreen else TrackColors.WarningAmber
    Card(
        colors = CardDefaults.cardColors(containerColor = TrackColors.Surface),
        shape = ControlShape,
        border = BorderStroke(1.dp, TrackColors.Divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (donated) "Shared" else "Help recognise more bank messages",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = highlight,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TrackColors.TextSecondary,
                )
            }
            TrackTextButton(onClick = onPreview) {
                Text(if (donated) "Share again" else "Preview", color = TrackColors.TextPrimary)
            }
        }
    }
}
