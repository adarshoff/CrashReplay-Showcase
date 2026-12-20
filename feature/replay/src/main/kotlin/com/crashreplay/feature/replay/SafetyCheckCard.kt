package com.crashreplay.feature.replay

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * "Are you OK?" -- the first thing shown after a crash, before any replay.
 *
 * The golden hour: help that arrives early saves lives. Call 112 opens the dialler
 * with the number filled in and the rider places the call; nothing is sent or dialled
 * on its own, so no permission is needed and the phone still never acts without the
 * rider (DESIGN.md constraint 3).
 */
@Composable
fun SafetyCheckCard(modifier: Modifier = Modifier) {
    var dismissed by rememberSaveable { mutableStateOf(false) }
    if (dismissed) return
    val context = LocalContext.current

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Are you OK?", style = MaterialTheme.typography.headlineSmall)
            Text(
                "An impact was just recorded. If anyone is hurt, call for help first. " +
                    "The record is already saved on this phone.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_DIAL, Uri.parse("tel:112"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f),
                ) { Text("Call 112") }
                OutlinedButton(onClick = { dismissed = true }, modifier = Modifier.weight(1f)) {
                    Text("I'm OK")
                }
            }
        }
    }
}
