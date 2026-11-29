package com.example.rfidpaymentsys.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.model.PayoutRequest
import com.example.rfidpaymentsys.ui.components.formatDateTime
import com.example.rfidpaymentsys.ui.components.formatPeso
import com.example.rfidpaymentsys.viewmodel.MainViewModel
import java.util.Locale

/** Operator: see what can be paid out, ask for a payout and follow its progress. */
@Composable
fun OperatorPayoutSection(viewModel: MainViewModel) {
    val operator = viewModel.currentUser ?: return
    val users by viewModel.allUsers.collectAsState()
    val allTransactions by viewModel.allTransactions.collectAsState()
    val me = users.firstOrNull { it.userID == operator.userID } ?: operator
    val payable = remember(me.balance, allTransactions) { viewModel.payableFor(me.balance, me.userID) }
    val todayFares = remember(allTransactions) { viewModel.getDailyProfit(me.userID) }
    val active = viewModel.payouts.firstOrNull { it.status == "PENDING" || it.status == "APPROVED" }

    var amountText by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("BOOTH") }
    var gcashName by remember { mutableStateOf("") }
    var gcash by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val amount = amountText.toDoubleOrNull() ?: 0.0

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PAYOUT", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Available now", fontSize = 13.sp)
            Text(formatPeso(payable), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
            Text(
                "Today's fares (${formatPeso(todayFares)}) can be paid out starting tomorrow.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            when {
                active != null -> {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(
                                when {
                                    active.status == "PENDING" -> "Waiting for admin approval"
                                    active.isCash -> "Approved - collect your cash from the loader at the booth"
                                    else -> "Approved - the loader will send it to your GCash"
                                },
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFE65100),
                                fontSize = 14.sp
                            )
                            Text(
                                if (active.isCash) "${formatPeso(active.amount)} in cash at the booth"
                                else "${formatPeso(active.amount)} to GCash ${active.gcashName} ${active.gcashNumber}",
                                fontSize = 13.sp,
                                color = Color(0xFFE65100)
                            )
                        }
                    }
                }
                payable >= viewModel.minPayout -> {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { v ->
                            if (Regex("^\\d{0,6}(\\.\\d{0,2})?$").matches(v)) { amountText = v; error = null }
                        },
                        label = { Text("Amount") },
                        prefix = { Text("₱") },
                        singleLine = true,
                        supportingText = { Text("Minimum ${formatPeso(viewModel.minPayout)}") },
                        trailingIcon = {
                            TextButton(onClick = { amountText = String.format(Locale.US, "%.2f", payable); error = null }) { Text("MAX") }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("How do you want to be paid?", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = method == "BOOTH",
                            onClick = { method = "BOOTH"; error = null },
                            label = { Text("Cash at the booth") }
                        )
                        FilterChip(
                            selected = method == "GCASH",
                            onClick = { method = "GCASH"; error = null },
                            label = { Text("GCash") }
                        )
                    }
                    if (method == "GCASH") {
                        OutlinedTextField(
                            value = gcashName,
                            onValueChange = { v -> gcashName = v.take(40); error = null },
                            label = { Text("Name on your GCash account") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = gcash,
                            onValueChange = { v -> if (v.all { it.isDigit() } && v.length <= 11) { gcash = v; error = null } },
                            label = { Text("Your GCash number") },
                            placeholder = { Text("09XXXXXXXXX") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            "After the admin approves, go to the booth and the loader hands you the cash.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    Button(
                        onClick = { confirm = true },
                        enabled = amount > 0 && (method == "BOOTH" || (gcash.isNotBlank() && gcashName.isNotBlank())),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("REQUEST PAYOUT") }
                }
                else -> {
                    Text(
                        "You can request a payout once ${formatPeso(viewModel.minPayout)} or more is available.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            viewModel.payoutMessage?.let {
                Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }

            val history = viewModel.payouts.filter { it.status != "PENDING" && it.status != "APPROVED" }.take(5)
            if (history.isNotEmpty()) {
                HorizontalDivider()
                Text("Past payouts", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                history.forEach { PayoutHistoryRow(it) }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Request payout", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    (if (method == "BOOTH") "Ask for ${formatPeso(amount)} in cash at the booth? "
                    else "Ask for ${formatPeso(amount)} to be sent to GCash ${gcashName.trim()} $gcash? ") +
                        "The amount comes off your balance now and returns if the request is rejected."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirm = false
                    val problem = viewModel.requestPayout(amount, method, gcashName, gcash)
                    if (problem != null) error = problem else amountText = ""
                }) { Text("REQUEST") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("CANCEL") } }
        )
    }
}

@Composable
private fun PayoutHistoryRow(p: PayoutRequest) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(formatDateTime(p.paidAt.takeIf { it > 0 } ?: p.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                p.status == "PAID" && p.isCash -> Text("Received in cash", fontSize = 12.sp)
                p.status == "PAID" && p.reference.isNotBlank() -> Text("GCash ref: ${p.reference}", fontSize = 12.sp)
                p.status == "REJECTED" && p.note.isNotBlank() -> Text(p.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
            Text(formatPeso(p.amount), fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(
                if (p.status == "PAID") "Paid" else "Rejected",
                fontSize = 12.sp,
                color = if (p.status == "PAID") Color(0xFF2E7D32) else Color(0xFFC62828)
            )
        }
    }
}
