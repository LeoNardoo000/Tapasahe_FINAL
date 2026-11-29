package com.example.rfidpaymentsys.ui.components

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.rfidpaymentsys.data.entity.PassengerType
import com.example.rfidpaymentsys.util.IdPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The kind of ID that proves a discount. */
fun idLabelFor(passengerType: String): String = when (passengerType) {
    PassengerType.STUDENT -> "Student ID"
    PassengerType.PWD -> "PWD ID"
    PassengerType.SENIOR -> "Senior Citizen ID"
    else -> "ID"
}

/** Take a photo of an ID with the camera, or choose one from the phone. [photoUri] is the chosen picture. */
@Composable
fun IdPhotoPicker(
    idLabel: String,
    photoUri: String?,
    onPhotoChange: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingCamera by rememberSaveable { mutableStateOf<String?>(null) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (saved) pendingCamera?.let { onPhotoChange(it) }
        pendingCamera = null
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onPhotoChange(uri.toString())
    }
    val preview by produceState<Bitmap?>(initialValue = null, photoUri) {
        value = photoUri?.let { withContext(Dispatchers.IO) { IdPhoto.preview(context, Uri.parse(it)) } }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Photo of your $idLabel", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
                "Your name and photo must be clear and easy to read. The admin uses it only to check your discount.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val bitmap = preview
            if (photoUri != null && bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Photo of your ID",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                )
            } else if (photoUri != null) {
                Text("Loading photo...", fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            } else {
                Text(
                    "No photo yet",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    textAlign = TextAlign.Center
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        try {
                            val folder = File(context.cacheDir, "id_photos").apply { mkdirs() }
                            val file = File(folder, "id_${System.currentTimeMillis()}.jpg")
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            pendingCamera = uri.toString()
                            takePicture.launch(uri)
                        } catch (e: Exception) {
                            Toast.makeText(context, "No camera app was found on this phone.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(if (photoUri == null) "TAKE PHOTO" else "RETAKE", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        try { pickImage.launch("image/*") } catch (e: Exception) {
                            Toast.makeText(context, "Could not open the gallery.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("UPLOAD", maxLines = 1) }
            }
        }
    }
}
