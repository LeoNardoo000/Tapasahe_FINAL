package com.example.rfidpaymentsys.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.entity.passengerTypeLabel
import com.example.rfidpaymentsys.data.model.DISCOUNT_PENDING_NOTICE
import com.example.rfidpaymentsys.data.model.DiscountRequest
import com.example.rfidpaymentsys.ui.components.IdPhotoPicker
import com.example.rfidpaymentsys.ui.components.idLabelFor
import com.example.rfidpaymentsys.util.IdPhoto
import com.example.rfidpaymentsys.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Client dashboard: where the discount request stands (waiting, approved or rejected). */
@Composable
fun DiscountStatusCard(request: DiscountRequest?, onSendAgain: () -> Unit) {
    if (request == null) return
    val recentlyDecided = request.status != "PENDING" &&
        System.currentTimeMillis() - (request.reviewedAt.takeIf { it > 0 } ?: request.submittedAt) < 24L * 60 * 60 * 1000
    // An approval is only announced for a day; a rejection stays until a new photo is sent
    if (request.status == "APPROVED" && !recentlyDecided) return

    val label = passengerTypeLabel(request.requestedType)
    val container: Color
    val textColor: Color
    val title: String
    val detail: String
    when (request.status) {
        "PENDING" -> {
            container = Color(0xFFFFF3E0); textColor = Color(0xFFE65100)
            title = DISCOUNT_PENDING_NOTICE
            detail = "$label discount requested. You pay the regular fare until the admin approves it."
        }
        "APPROVED" -> {
            container = Color(0xFFE6F4EA); textColor = Color(0xFF1B5E20)
            title = "Your $label discount was approved."
            detail = "You now pay the discounted fare."
        }
        else -> {
            container = Color(0xFFFFEBEE); textColor = Color(0xFFC62828)
            title = "Your $label discount request was not approved."
            detail = (if (request.note.isNotBlank()) request.note + " " else "") + "You can send a new photo of your ID."
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (request.status == "PENDING") {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = textColor)
                    Spacer(Modifier.width(10.dp))
                }
                Text(title, color = textColor, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Text(detail, color = textColor, fontSize = 12.sp)
            if (request.status == "REJECTED") {
                Spacer(modifier = Modifier.height(4.dp))
                Button(onClick = onSendAgain) { Text("SEND ID AGAIN") }
            }
        }
    }
}

/** Client: take or choose a new photo of the ID after a rejection. */
@Composable
fun SendIdAgainDialog(viewModel: MainViewModel, request: DiscountRequest, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photoUri by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Send your ID again", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IdPhotoPicker(
                    idLabel = idLabelFor(request.requestedType),
                    photoUri = photoUri,
                    onPhotoChange = { photoUri = it; error = null }
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(
                enabled = photoUri != null && !busy,
                onClick = {
                    val chosen = photoUri ?: return@Button
                    busy = true
                    scope.launch {
                        val image = withContext(Dispatchers.IO) { IdPhoto.encode(context, Uri.parse(chosen)) }
                        if (image == null) {
                            error = "Could not read the photo. Please take or choose it again."
                            busy = false
                        } else {
                            val problem = viewModel.resubmitDiscountId(image)
                            busy = false
                            if (problem == null) onDismiss() else error = problem
                        }
                    }
                }
            ) { Text(if (busy) "SENDING..." else "SEND") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("CANCEL") } }
    )
}
