package com.example.rfidpaymentsys.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.model.PayoutRequest
import com.example.rfidpaymentsys.data.model.Reconciliation
import com.example.rfidpaymentsys.ui.components.formatDateTime
import com.example.rfidpaymentsys.ui.components.formatPeso
import com.example.rfidpaymentsys.viewmodel.MainViewModel
import kotlin.math.abs

/** Admin: the money check, plus approving or rejecting operator payout requests. */
@Composable
fun AdminPayoutsTab(viewModel: MainViewModel) {
    val payouts = viewModel.payouts
    val pending = payouts.filter { it.status == "PENDING" }.sortedBy { it.createdAt }
    val approved = payouts.filter { it.status == "APPROVED" }.sortedBy { it.createdAt }
    val recent = payouts.filter { it.status == "PAID" || it.status == "REJECTED" }.take(20)
    var confirmReimburse by remember { mutableStateOf(false) }
    var toApprove by remember { mutableStateOf<PayoutRequest?>(null) }
    var toReject by remember { mutableStateOf<PayoutRequest?>(null) }
    var reason by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.refreshReconciliation() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        viewModel.payoutMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }

        val owed = viewModel.owedToLoader
        if (owed > 0.0) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("YOU OWE THE LOADER", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE65100))
                    Text(formatPeso(owed), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFE65100))
                    Text(
                        "For ${payouts.count { it.owedToLoader }} cash payout(s) the loader handed over at the booth.",
                        fontSize = 12.sp,
                        color = Color(0xFFE65100)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { confirmReimburse = true }, modifier = Modifier.fillMaxWidth()) { Text("I PAID THE LOADER BACK") }
                }
            }
        }

        ReconciliationCard(viewModel)

        Text("Waiting for your approval", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (pending.isEmpty()) {
            Text("No payout requests waiting.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        pending.forEach { r ->
            PayoutCard(r) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { toApprove = r }, modifier = Modifier.weight(1f)) { Text("APPROVE") }
                    OutlinedButton(onClick = { reason = ""; toReject = r }, modifier = Modifier.weight(1f)) { Text("REJECT") }
                }
            }
        }

        if (approved.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("Approved - waiting for the loader to pay", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            approved.forEach { r ->
                PayoutCard(r) {
                    OutlinedButton(onClick = { reason = ""; toReject = r }, modifier = Modifier.fillMaxWidth()) { Text("CANCEL AND RETURN MONEY") }
                }
            }
        }

        if (recent.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("Recently finished", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            recent.forEach { r ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(r.operatorName.ifBlank { r.operatorId }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(formatDateTime(r.paidAt.takeIf { it > 0 } ?: r.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (r.status == "PAID" && r.isCash) Text(
                            "Cash - given by ${r.paidBy}" + if (r.reimbursedAt > 0) " (paid back)" else " (not paid back yet)",
                            fontSize = 12.sp
                        )
                        else if (r.status == "PAID") Text("GCash ref ${r.reference} - sent by ${r.paidBy}", fontSize = 12.sp)
                        else if (r.note.isNotBlank()) Text(r.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatPeso(r.amount), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            if (r.status == "PAID") "Paid" else "Rejected",
                            fontSize = 12.sp,
                            color = if (r.status == "PAID") Color(0xFF2E7D32) else Color(0xFFC62828)
                        )
                    }
                }
                HorizontalDivider()
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }

    if (confirmReimburse) {
        AlertDialog(
            onDismissRequest = { confirmReimburse = false },
            title = { Text("Pay the loader back", fontWeight = FontWeight.Bold) },
            text = { Text("Confirm that you gave the loader ${formatPeso(viewModel.owedToLoader)} for the cash payouts. This clears what you owe.") },
            confirmButton = { Button(onClick = { confirmReimburse = false; viewModel.reimburseLoader() }) { Text("CONFIRM") } },
            dismissButton = { TextButton(onClick = { confirmReimburse = false }) { Text("CANCEL") } }
        )
    }
    toApprove?.let { r ->
        AlertDialog(
            onDismissRequest = { toApprove = null },
            title = { Text("Approve payout", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Approve ${formatPeso(r.amount)} for ${r.operatorName}? Check their earnings first. " +
                        if (r.isCash) "The loader will hand it over in cash at the booth, and you will owe the loader that amount."
                        else "The loader will then send it to GCash ${r.gcashName} ${r.gcashNumber}."
                )
            },
            confirmButton = { Button(onClick = { toApprove = null; viewModel.approvePayout(r) }) { Text("APPROVE") } },
            dismissButton = { TextButton(onClick = { toApprove = null }) { Text("CANCEL") } }
        )
    }
    toReject?.let { r ->
        AlertDialog(
            onDismissRequest = { toReject = null },
            title = { Text("Reject payout", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text("The ${formatPeso(r.amount)} goes back to ${r.operatorName}'s balance.")
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it.take(120) },
                        label = { Text("Reason (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = { Button(onClick = { toReject = null; viewModel.rejectPayout(r, reason) }) { Text("REJECT") } },
            dismissButton = { TextButton(onClick = { toReject = null }) { Text("CANCEL") } }
        )
    }
}

@Composable
private fun PayoutCard(r: PayoutRequest, actions: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(r.operatorName.ifBlank { r.operatorId }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("UID: ${r.operatorId}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            Text(formatPeso(r.amount), fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
            Text(
                if (r.isCash) "Cash at the booth" else "GCash: ${r.gcashName} - ${r.gcashNumber}",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(formatDateTime(r.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(10.dp))
            actions()
        }
    }
}

@Composable
private fun ReconciliationCard(viewModel: MainViewModel) {
    val rec = viewModel.reconciliation
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("MONEY CHECK", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                TextButton(onClick = { viewModel.refreshReconciliation() }, enabled = !viewModel.reconciliationBusy) {
                    Text(if (viewModel.reconciliationBusy) "LOADING..." else "REFRESH")
                }
            }
            viewModel.reconciliationError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            if (rec == null) {
                if (!viewModel.reconciliationBusy && viewModel.reconciliationError == null) Text("Nothing loaded yet.", fontSize = 13.sp)
            } else {
                Text("What the loader should be holding", fontSize = 12.sp)
                Text(formatPeso(rec.loaderShouldHold), fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                Text("Booth cash + GCash received - payouts given + what you already paid back. Count the drawer and the GCash wallet and compare.", fontSize = 11.sp)
                if (rec.adminOwesLoader > 0.009) {
                    Text("Still owed to the loader for cash payouts: ${formatPeso(rec.adminOwesLoader)}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider()
                MoneyRow("", "Today", "All time", header = true)
                MoneyRow("Booth cash", formatPeso(rec.boothCashToday), formatPeso(rec.boothCash))
                MoneyRow("GCash received", formatPeso(rec.gcashToday), formatPeso(rec.gcashReceived))
                MoneyRow("Paid to operators", formatPeso(rec.paidToday), formatPeso(rec.paidToOperators))
                HorizontalDivider()
                Text("Consistency checks (these include older records)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                GapRow("Client money", rec.clientGap)
                GapRow("Operator money", rec.operatorGap)
                Text(
                    "A difference can come from test data, balances edited by the admin, deleted accounts, or records saved before the cloud sync was added. New differences after that point need a look.",
                    fontSize = 11.sp
                )
                Text("Updated ${formatDateTime(rec.generatedAt)}", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun MoneyRow(label: String, today: String, allTime: String, header: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1.3f), fontSize = 13.sp)
        Text(today, modifier = Modifier.weight(1f), fontSize = 13.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Normal)
        Text(allTime, modifier = Modifier.weight(1f), fontSize = 13.sp, fontWeight = if (header) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun GapRow(label: String, gap: Double) {
    val balanced = abs(gap) < 0.01
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp)
        Text(
            if (balanced) "Balanced" else "Difference " + formatPeso(gap),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (balanced) Color(0xFF2E7D32) else Color(0xFFC62828)
        )
    }
}
