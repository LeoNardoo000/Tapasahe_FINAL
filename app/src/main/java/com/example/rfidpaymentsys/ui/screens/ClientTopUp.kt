package com.example.rfidpaymentsys.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.model.TopUpRequest
import com.example.rfidpaymentsys.ui.components.formatPeso
import com.example.rfidpaymentsys.viewmodel.MainViewModel

private const val GCASH_PACKAGE = "com.globe.gcash.android"

/** Opens the GCash app, or its Play Store page if it is not installed. */
fun openGcashApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(GCASH_PACKAGE)
    try {
        context.startActivity(launch ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$GCASH_PACKAGE")))
    } catch (e: Exception) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$GCASH_PACKAGE"))
            )
        } catch (_: Exception) { }
    }
}

/** Client: pay the loader through GCash. Confirming sends the request and opens the GCash app. */
@Composable
fun GcashTopUpDialog(viewModel: MainViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val gcash = viewModel.loaderGcash
    val pending = viewModel.topUpRequests.firstOrNull { it.status == "PENDING" }

    var amount by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Load balance", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    pending != null -> {
                        Text(
                            "Your ${formatPeso(pending.amount)} top-up is still being processed. You can send another one after the loader confirms it.",
                            fontSize = 14.sp
                        )
                    }
                    gcash == null || gcash.number.isBlank() -> {
                        Text(
                            "GCash top-up is not available yet. Please load at the booth: the loader will tap your card and add the amount.",
                            fontSize = 14.sp
                        )
                    }
                    else -> {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                                Text("Pay this GCash account", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(gcash.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(gcash.number, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { clipboard.setText(AnnotatedString(gcash.number)) }) { Text("COPY") }
                                }
                            }
                        }
                        Text("Choose an amount or enter your own.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf("50", "100", "200", "500").chunked(2).forEach { rowValues ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowValues.forEach { v ->
                                    FilterChip(
                                        selected = amount == v,
                                        onClick = { amount = v; error = null },
                                        label = { Text("₱$v", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = amount,
                            onValueChange = { input ->
                                if (input.all { it.isDigit() } && input.length <= 4) { amount = input; error = null }
                            },
                            label = { Text("Amount") },
                            prefix = { Text("₱") },
                            singleLine = true,
                            supportingText = { Text("From ₱20 to ₱5,000") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = sender,
                            onValueChange = { input ->
                                if (input.all { it.isDigit() } && input.length <= 11) { sender = input; error = null }
                            },
                            label = { Text("Your GCash number") },
                            placeholder = { Text("09XXXXXXXXX") },
                            singleLine = true,
                            supportingText = { Text("The number you will pay from, so the loader can find your payment") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Tapping CONFIRM opens GCash. Send the exact amount, then come back here: your balance updates once the loader confirms your payment.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "At the booth instead? Just let the loader tap your card.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    }
                }
            }
        },
        confirmButton = {
            if (pending == null && gcash != null && gcash.number.isNotBlank()) {
                Button(onClick = {
                    val problem = viewModel.submitTopUpRequest(amount.toDoubleOrNull() ?: 0.0, sender)
                    if (problem == null) {
                        onDismiss()
                        openGcashApp(context)
                    } else {
                        error = problem
                    }
                }) { Text("CONFIRM") }
            } else {
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = {
            if (pending == null && gcash != null && gcash.number.isNotBlank()) {
                TextButton(onClick = onDismiss) { Text("CANCEL") }
            }
        }
    )
}

/** Shows where the client's latest GCash top-up stands: being processed, approved or rejected. */
@Composable
fun TopUpStatusCard(requests: List<TopUpRequest>) {
    val latest = requests.firstOrNull() ?: return
    val recentlyDecided = latest.status != "PENDING" &&
        System.currentTimeMillis() - (latest.reviewedAt.takeIf { it > 0 } ?: latest.createdAt) < 24L * 60 * 60 * 1000
    if (latest.status != "PENDING" && !recentlyDecided) return

    val (container, textColor, message) = when (latest.status) {
        "PENDING" -> Triple(
            Color(0xFFFFF3E0), Color(0xFFE65100),
            "Your ${formatPeso(latest.amount)} GCash top-up is being processed. The loader will confirm your payment soon."
        )
        "APPROVED" -> Triple(
            Color(0xFFE6F4EA), Color(0xFF1B5E20),
            "Your ${formatPeso(latest.amount)} GCash top-up was approved and added to your balance."
        )
        else -> Triple(
            Color(0xFFFFEBEE), Color(0xFFC62828),
            "Your ${formatPeso(latest.amount)} GCash top-up was rejected. If you already paid, please contact the loader."
        )
    }
    Spacer(modifier = Modifier.height(12.dp))
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (latest.status == "PENDING") {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = textColor)
                Spacer(Modifier.width(12.dp))
            }
            Text(message, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}
