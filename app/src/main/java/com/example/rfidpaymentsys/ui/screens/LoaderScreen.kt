package com.example.rfidpaymentsys.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.model.TopUpRequest
import com.example.rfidpaymentsys.ui.components.BrandTopAppBar
import com.example.rfidpaymentsys.ui.components.formatDateTime
import com.example.rfidpaymentsys.ui.components.formatPeso
import com.example.rfidpaymentsys.viewmodel.MainViewModel

/** Home screen of a loader: load cards at the booth, approve GCash top-ups and set the GCash account. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoaderScreen(viewModel: MainViewModel) {
    val user = viewModel.currentUser
    var tab by remember { mutableIntStateOf(0) }
    val pending = viewModel.topUpRequests.count { it.status == "PENDING" }
    val toPay = viewModel.payouts.count { it.status == "APPROVED" }

    // Android 13+ asks before an app may show notifications (used for GCash payouts to send)
    val context = LocalContext.current
    val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val activity = LocalContext.current as? Activity
    BackHandler {
        if (viewModel.isSessionRemembered) activity?.moveTaskToBack(true) else viewModel.showLogoutDialog = true
    }

    Scaffold(
        topBar = {
            BrandTopAppBar(
                title = {
                    Column {
                        Text(user?.name ?: "Loader", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("UID: ${user?.userID ?: "-"}", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.showChangePasswordDialog = true }) {
                        Icon(Icons.Default.Lock, contentDescription = "Change password")
                    }
                    IconButton(onClick = { viewModel.showLogoutDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Logout")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                listOf("Booth", if (pending > 0) "Top-ups ($pending)" else "Top-ups", if (toPay > 0) "Payouts ($toPay)" else "Payouts", "My GCash").forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title, maxLines = 1) })
                }
            }
            when (tab) {
                0 -> BoothTab(viewModel)
                1 -> GcashRequestsTab(viewModel)
                2 -> LoaderPayoutsTab(viewModel)
                else -> MyGcashTab(viewModel)
            }
        }
    }
}

@Composable
private fun BoothTab(viewModel: MainViewModel) {
    val target = viewModel.loaderTarget
    var amountText by remember(target?.userID) { mutableStateOf("") }
    var idText by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val amount = amountText.toDoubleOrNull() ?: 0.0
    val valid = amount >= viewModel.minTopUp && amount <= viewModel.maxTopUp

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Card reader: ", fontSize = 14.sp)
            Text(
                if (viewModel.isConnected) "Ready" else "Not found",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = if (viewModel.isConnected) Color(0xFF2E7D32) else Color(0xFFC62828)
            )
            if (!viewModel.isConnected) {
                TextButton(onClick = { viewModel.connectArduino() }) { Text("Search") }
            }
        }

        if (target == null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Tap the client's card on the reader", fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Then enter the amount the client handed you.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            OutlinedTextField(
                value = idText,
                onValueChange = { idText = it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '~' }.take(40) },
                label = { Text("Or type the client's UID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            OutlinedButton(
                onClick = { viewModel.loaderFindClient(idText) },
                enabled = idText.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("FIND CLIENT") }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(target.name, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text("UID: ${target.userID}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Current balance", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatPeso(target.balance), fontWeight = FontWeight.ExtraBold, fontSize = 28.sp)
                }
            }

            viewModel.loaderReceipt?.let { receipt ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFE6F4EA))
                ) {
                    Text(receipt, modifier = Modifier.padding(16.dp), color = Color(0xFF1B5E20), fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = { viewModel.clearLoaderTarget() }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("DONE - NEXT CLIENT")
                }
            } ?: run {
                listOf("50", "100", "200", "500").chunked(2).forEach { rowValues ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowValues.forEach { v ->
                            FilterChip(
                                selected = amountText == v,
                                onClick = { amountText = v },
                                label = { Text("₱$v", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input -> if (input.all { it.isDigit() } && input.length <= 4) amountText = input },
                    label = { Text("Amount") },
                    prefix = { Text("₱") },
                    singleLine = true,
                    supportingText = { Text("From ₱20 to ₱5,000") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { confirm = true },
                    enabled = valid && !viewModel.loaderBusy,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) { Text(if (viewModel.loaderBusy) "LOADING..." else "LOAD BALANCE") }
                TextButton(onClick = { viewModel.clearLoaderTarget() }, modifier = Modifier.fillMaxWidth()) { Text("CANCEL") }
            }
        }

        viewModel.loaderStatus?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
    }

    if (confirm && target != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Confirm top-up", fontWeight = FontWeight.Bold) },
            text = { Text("Add ${formatPeso(amount)} to ${target.name}'s balance? Make sure you have received the cash.") },
            confirmButton = {
                Button(onClick = { confirm = false; viewModel.loaderBoothTopUp(amount) }) { Text("YES, LOAD IT") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("CANCEL") } }
        )
    }
}

@Composable
private fun GcashRequestsTab(viewModel: MainViewModel) {
    val all = viewModel.topUpRequests
    val pending = all.filter { it.status == "PENDING" }.sortedBy { it.createdAt }
    val done = all.filter { it.status != "PENDING" }.take(20)
    var toApprove by remember { mutableStateOf<TopUpRequest?>(null) }
    var toReject by remember { mutableStateOf<TopUpRequest?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        viewModel.loaderStatus?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text("Waiting for your confirmation", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (pending.isEmpty()) {
            Text("No pending GCash top-ups.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        }
        pending.forEach { r ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(r.userName.ifBlank { r.userId }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("UID: ${r.userId}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(formatPeso(r.amount), fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                    Text("Paying from GCash ${r.senderNumber}", fontSize = 13.sp)
                    Text(formatDateTime(r.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { toApprove = r }, modifier = Modifier.weight(1f)) { Text("APPROVE") }
                        OutlinedButton(onClick = { toReject = r }, modifier = Modifier.weight(1f)) { Text("REJECT") }
                    }
                }
            }
        }

        if (done.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text("Recently handled", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            done.forEach { r ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(r.userName.ifBlank { r.userId }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(formatDateTime(r.reviewedAt.takeIf { it > 0 } ?: r.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatPeso(r.amount), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            if (r.status == "APPROVED") "Approved" else "Rejected",
                            fontSize = 12.sp,
                            color = if (r.status == "APPROVED") Color(0xFF2E7D32) else Color(0xFFC62828)
                        )
                    }
                }
                HorizontalDivider()
            }
        }
    }

    toApprove?.let { r ->
        AlertDialog(
            onDismissRequest = { toApprove = null },
            title = { Text("Approve top-up", fontWeight = FontWeight.Bold) },
            text = {
                Text("Open your GCash app and check that you received ${formatPeso(r.amount)} from ${r.senderNumber}. Approving adds the amount to ${r.userName}'s balance.")
            },
            confirmButton = {
                Button(onClick = { toApprove = null; viewModel.approveTopUp(r) }) { Text("I RECEIVED IT") }
            },
            dismissButton = { TextButton(onClick = { toApprove = null }) { Text("CANCEL") } }
        )
    }
    toReject?.let { r ->
        AlertDialog(
            onDismissRequest = { toReject = null },
            title = { Text("Reject top-up", fontWeight = FontWeight.Bold) },
            text = { Text("Reject ${formatPeso(r.amount)} from ${r.userName}? Do this only if the payment did not arrive.") },
            confirmButton = {
                Button(onClick = { toReject = null; viewModel.rejectTopUp(r) }) { Text("REJECT") }
            },
            dismissButton = { TextButton(onClick = { toReject = null }) { Text("CANCEL") } }
        )
    }
}

@Composable
private fun MyGcashTab(viewModel: MainViewModel) {
    val current = viewModel.loaderGcash
    var name by remember(current?.updatedAt) { mutableStateOf(current?.name ?: "") }
    var number by remember(current?.updatedAt) { mutableStateOf(current?.number ?: "") }
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("GCash account clients pay to", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "Clients see this name and number when they top up through GCash.",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40); message = null },
            label = { Text("Name on the GCash account") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = number,
            onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 11) { number = it; message = null } },
            label = { Text("GCash number") },
            placeholder = { Text("09XXXXXXXXX") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val error = viewModel.saveLoaderGcash(name, number)
                isError = error != null
                message = error ?: "Saved. Clients will see this account now."
            },
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) { Text("SAVE") }
        message?.let {
            Text(it, fontSize = 13.sp, color = if (isError) MaterialTheme.colorScheme.error else Color(0xFF2E7D32))
        }
    }
}

/** Loader: payouts the admin approved. Send GCash ones, hand over cash ones, and see what the admin owes you. */
@Composable
private fun LoaderPayoutsTab(viewModel: MainViewModel) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val approved = viewModel.payouts.filter { it.status == "APPROVED" }.sortedBy { it.createdAt }
    val gcashToSend = approved.filter { !it.isCash }
    val cashToGive = approved.filter { it.isCash }
    val done = viewModel.payouts.filter { it.status == "PAID" || it.status == "REJECTED" }.take(15)
    val owed = viewModel.owedToLoader
    var paying by remember { mutableStateOf<com.example.rfidpaymentsys.data.model.PayoutRequest?>(null) }
    var givingCash by remember { mutableStateOf<com.example.rfidpaymentsys.data.model.PayoutRequest?>(null) }
    var cannotPay by remember { mutableStateOf<com.example.rfidpaymentsys.data.model.PayoutRequest?>(null) }
    var reference by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        viewModel.payoutMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }

        if (owed > 0.0) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("THE ADMIN OWES YOU", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE65100))
                    Text(formatPeso(owed), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFE65100))
                    Text("For cash payouts you handed out at the booth.", fontSize = 12.sp, color = Color(0xFFE65100))
                }
            }
        }

        Text("Send through GCash", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (gcashToSend.isEmpty()) {
            Text("No GCash payouts waiting.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        }
        gcashToSend.forEach { r ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(r.operatorName.ifBlank { r.operatorId }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(formatPeso(r.amount), fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                    Text("GCash name: ${r.gcashName}", fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("GCash ${r.gcashNumber}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(r.gcashNumber)) }) { Text("COPY") }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { reference = ""; error = null; paying = r }, modifier = Modifier.weight(1f)) { Text("MARK SENT") }
                        OutlinedButton(onClick = { reason = ""; cannotPay = r }, modifier = Modifier.weight(1f)) { Text("CAN'T PAY") }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text("Give cash at the booth", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        if (cashToGive.isEmpty()) {
            Text("No cash payouts waiting.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        }
        cashToGive.forEach { r ->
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
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { givingCash = r }, modifier = Modifier.weight(1f)) { Text("CASH GIVEN") }
                        OutlinedButton(onClick = { reason = ""; cannotPay = r }, modifier = Modifier.weight(1f)) { Text("CAN'T PAY") }
                    }
                }
            }
        }

        if (done.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text("Recently finished", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            done.forEach { r ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(r.operatorName.ifBlank { r.operatorId }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(formatDateTime(r.paidAt.takeIf { it > 0 } ?: r.createdAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (r.status == "PAID") {
                            Text(
                                if (r.isCash) "Cash" + if (r.reimbursedAt > 0) " (admin paid you back)" else " (admin still owes you)"
                                else "GCash ref ${r.reference}",
                                fontSize = 12.sp
                            )
                        }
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
    }

    paying?.let { r ->
        AlertDialog(
            onDismissRequest = { paying = null },
            title = { Text("Mark as sent", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Send ${formatPeso(r.amount)} to ${r.gcashName} (GCash ${r.gcashNumber}) first, then enter the reference number GCash gives you.")
                    OutlinedTextField(
                        value = reference,
                        onValueChange = { reference = it.filter { c -> c.isLetterOrDigit() }.take(30); error = null },
                        label = { Text("GCash reference number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val problem = viewModel.markPayoutPaid(r, reference)
                    if (problem != null) error = problem else paying = null
                }) { Text("CONFIRM") }
            },
            dismissButton = { TextButton(onClick = { paying = null }) { Text("CANCEL") } }
        )
    }
    givingCash?.let { r ->
        AlertDialog(
            onDismissRequest = { givingCash = null },
            title = { Text("Cash given", fontWeight = FontWeight.Bold) },
            text = { Text("Hand ${formatPeso(r.amount)} in cash to ${r.operatorName}, then confirm. The admin will owe you this amount.") },
            confirmButton = { Button(onClick = { givingCash = null; viewModel.markCashGiven(r) }) { Text("I GAVE THE CASH") } },
            dismissButton = { TextButton(onClick = { givingCash = null }) { Text("CANCEL") } }
        )
    }
    cannotPay?.let { r ->
        AlertDialog(
            onDismissRequest = { cannotPay = null },
            title = { Text("Can't pay this", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The ${formatPeso(r.amount)} goes back to ${r.operatorName}'s balance.")
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it.take(120) },
                        label = { Text("Reason (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = { Button(onClick = { cannotPay = null; viewModel.rejectPayout(r, reason) }) { Text("RETURN MONEY") } },
            dismissButton = { TextButton(onClick = { cannotPay = null }) { Text("CANCEL") } }
        )
    }
}
