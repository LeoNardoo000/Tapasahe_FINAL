package com.example.rfidpaymentsys.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.entity.passengerTypeLabel
import com.example.rfidpaymentsys.data.model.DiscountRequest
import com.example.rfidpaymentsys.ui.components.formatDateTime
import com.example.rfidpaymentsys.viewmodel.MainViewModel

/** Admin: look at each ID photo and approve or reject the discount. */
@Composable
fun AdminDiscountsTab(viewModel: MainViewModel) {
    val requests = viewModel.discountRequests
    val pending = requests.filter { it.status == "PENDING" }.sortedBy { it.submittedAt }
    val decided = requests.filter { it.status != "PENDING" }.take(20)
    var viewing by remember { mutableStateOf<DiscountRequest?>(null) }
    var rejecting by remember { mutableStateOf<DiscountRequest?>(null) }
    var reason by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        viewModel.discountMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text("Waiting for your check", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "Open the ID photo and make sure the name matches the account and the ID is valid for the discount. The photo is deleted once you decide.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (pending.isEmpty()) {
            Text("No discount requests waiting.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Text("${passengerTypeLabel(r.requestedType)} discount", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(formatDateTime(r.submittedAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = { viewing = r }, modifier = Modifier.fillMaxWidth()) { Text("VIEW ID") }
                }
            }
        }

        if (decided.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text("Recently decided", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            decided.forEach { r ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(r.userName.ifBlank { r.userId }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            "${passengerTypeLabel(r.requestedType)} - " + formatDateTime(r.reviewedAt.takeIf { it > 0 } ?: r.submittedAt),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (r.status == "REJECTED" && r.note.isNotBlank()) Text(r.note, fontSize = 12.sp)
                    }
                    Text(
                        if (r.status == "APPROVED") "Approved" else "Rejected",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (r.status == "APPROVED") Color(0xFF2E7D32) else Color(0xFFC62828)
                    )
                }
                HorizontalDivider()
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }

    viewing?.let { r ->
        var loadFailed by remember(r.userId, r.submittedAt) { mutableStateOf(false) }
        val photo by produceState<Bitmap?>(initialValue = null, r.userId, r.submittedAt) {
            value = viewModel.loadDiscountId(r.userId)
            if (value == null) loadFailed = true
        }
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text("${r.userName.ifBlank { r.userId }} - ${passengerTypeLabel(r.requestedType)}", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val bitmap = photo
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "ID photo",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            if (loadFailed) "The photo is not available yet. Check the internet connection and open it again." else "Loading the photo...",
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                        )
                    }
                    Text("Account name: ${r.userName}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(onClick = { viewing = null; viewModel.approveDiscount(r) }, enabled = photo != null) { Text("APPROVE") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { viewing = null }) { Text("CLOSE") }
                    TextButton(onClick = { viewing = null; reason = ""; rejecting = r }) { Text("REJECT") }
                }
            }
        )
    }

    rejecting?.let { r ->
        AlertDialog(
            onDismissRequest = { rejecting = null },
            title = { Text("Reject discount", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${r.userName} stays on the regular fare and can send a new photo.")
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it.take(120) },
                        label = { Text("Reason (shown to the client)") },
                        placeholder = { Text("e.g. The ID is blurry") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = { Button(onClick = { rejecting = null; viewModel.rejectDiscount(r, reason) }) { Text("REJECT") } },
            dismissButton = { TextButton(onClick = { rejecting = null }) { Text("CANCEL") } }
        )
    }
}
