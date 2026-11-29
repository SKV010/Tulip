package com.tulip.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.ui.theme.TulipBar
import com.tulip.app.ui.theme.TulipDim
import com.tulip.app.ui.theme.TulipInk
import com.tulip.app.ui.theme.TulipPurpleLight

@Composable
fun SettingsDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TulipBar,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = "About Tulip",
                color = TulipInk,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Tulip AR Tracing & Drawing",
                    color = TulipPurpleLight,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Version 1.0 (Phase 1 Build)",
                    color = TulipDim,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Place your phone on a stand or cup over a sheet of paper. Tulip overlays your reference image directly over the paper so you can trace contours with ease.",
                    color = TulipDim,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = TulipPurpleLight),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(text = "Close", color = TulipInk)
            }
        }
    )
}
