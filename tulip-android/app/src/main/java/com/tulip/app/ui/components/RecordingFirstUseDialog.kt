package com.tulip.app.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.ui.theme.TulipBar
import com.tulip.app.ui.theme.TulipDim
import com.tulip.app.ui.theme.TulipInk
import com.tulip.app.ui.theme.TulipPurpleStart

@Composable
fun RecordingFirstUseDialog(
    onProceed: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(16.dp),
        containerColor = TulipBar,
        title = {
            Text(
                text = "Recording Information",
                color = TulipInk,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Recording captures the raw camera feed only.\n\nThe reference overlay, grid, and team/layer pan and zoom transforms are not included in the video.",
                color = TulipDim,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        },
        confirmButton = {
            TextButton(
                onClick = onProceed,
                colors = ButtonDefaults.textButtonColors(contentColor = TulipPurpleStart)
            ) {
                Text(text = "Start Recording", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                colors = ButtonDefaults.textButtonColors(contentColor = TulipDim)
            ) {
                Text(text = "Cancel")
            }
        }
    )
}
