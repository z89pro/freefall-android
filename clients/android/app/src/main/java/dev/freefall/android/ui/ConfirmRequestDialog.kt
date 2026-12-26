package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.freefall.android.protocol.ConfirmRequest
import dev.freefall.android.ui.theme.FreefallColors
import kotlinx.coroutines.delay
import kotlin.math.ceil

/**
 * Fail-closed confirmation prompt for `confirm.request`.
 * Dismissing the dialog or letting the countdown expire denies the action.
 */
@Composable
fun ConfirmRequestDialog(
    request: ConfirmRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    val palette = FreefallColors.palette
    val totalSeconds = request.countdownS.coerceAtLeast(1.0)
    var remainingSeconds by remember(request.confirmId) { mutableDoubleStateOf(totalSeconds) }

    LaunchedEffect(request.confirmId) {
        while (remainingSeconds > 0.0) {
            delay(250L)
            remainingSeconds = (remainingSeconds - 0.25).coerceAtLeast(0.0)
        }
        onDeny()
    }

    val progress = (remainingSeconds / totalSeconds).toFloat().coerceIn(0f, 1f)

    AlertDialog(
        onDismissRequest = onDeny,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink2,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = palette.warn,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = "Confirm action",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.line),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = request.summary,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = palette.ink,
                        modifier = Modifier.padding(14.dp),
                    )
                }

                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.action,
                    trackColor = palette.line.copy(alpha = 0.4f),
                )

                Text(
                    text = "Auto-denying in ${ceil(remainingSeconds).toInt()} s. Dismissing denies this action.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDeny,
                border = BorderStroke(1.dp, palette.line),
            ) {
                Text("Deny", color = palette.ink)
            }
        },
        confirmButton = {
            Button(
                onClick = onApprove,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.action,
                    contentColor = palette.actionText,
                ),
            ) {
                Text("Allow once")
            }
        },
    )
}
