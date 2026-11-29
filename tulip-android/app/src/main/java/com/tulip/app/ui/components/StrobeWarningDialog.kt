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
fun StrobeWarningDialog(
    onProceed: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RoundedCornerShape(16.dp),
        containerColor = TulipBar,
        title = {
            Text(
                text = "Strobe Mode",
                color = TulipInk,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Strobe smoothly fades the reference image in and out to help you compare your drawing with the reference without visual fatigue.\n\nYou can adjust the breathing speed with the slider in the Strobe menu.",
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
                Text(text = "Proceed", fontWeight = FontWeight.SemiBold)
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
