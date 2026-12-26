package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.freefall.android.core.DisclosureReport
import dev.freefall.android.ui.theme.FreefallColors

/**
 * Shown before the first screen frame is transmitted to any brain.
 * Names the brain host and every hosted service reported by `session.created`.
 * Dismissing the dialog declines consent and sends zero frames.
 */
@Composable
fun ConsentDisclosureDialog(
    report: DisclosureReport,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val palette = FreefallColors.palette

    AlertDialog(
        onDismissRequest = onDecline,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink2,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = palette.accentText,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = "Before sharing your screen",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (report.recipients.isEmpty()) {
                        "Freefall reads your screen, text you type or speak, and non-password app structure for this local brain only."
                    } else {
                        "Freefall will share your screen frames, prompts, and non-password accessibility text while running."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink,
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Brain host",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink2,
                        )
                        Text(
                            text = report.brainHost ?: report.brainUrl,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.ink,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Hosted services & recipients",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink2,
                        )
                        Text(
                            text = report.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink,
                        )
                    }
                }

                if (report.newRecipients.isNotEmpty() && report.newRecipients.size != report.recipients.size) {
                    Text(
                        text = "New since you last agreed: ${report.newRecipients.joinToString(", ")}.",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = palette.accentText,
                    )
                }

                if (report.isCleartextRemote) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.dangerContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = palette.danger,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "This brain uses unencrypted ws:// over the network. Prefer wss:// for remote hosts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.danger,
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = palette.ok,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Password fields and their contents are always skipped.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2,
                    )
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDecline,
                border = BorderStroke(1.dp, palette.line),
            ) {
                Text("Decline", color = palette.ink)
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.action,
                    contentColor = palette.actionText,
                ),
            ) {
                Text("I understand & share")
            }
        },
    )
}
