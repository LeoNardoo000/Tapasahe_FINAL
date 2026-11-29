package com.example.rfidpaymentsys.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** "Welcome back, Name!" slides in from the top after login. It goes away by itself, or swipe it away. */
@Composable
fun WelcomeBanner(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val message = viewModel.welcomeMessage
    var lastMessage by remember { mutableStateOf("") }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(message) {
        if (message != null) {
            dragX = 0f
            dragY = 0f
            lastMessage = message
            delay(3500)
            viewModel.clearWelcome()
        }
    }

    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primary,
            shadowElevation = 12.dp,
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth()
                .offset { IntOffset(dragX.roundToInt(), dragY.roundToInt()) }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = {
                            // Swiped far enough sideways or up: dismiss. Otherwise spring back.
                            if (abs(dragX) > size.width * 0.3f || dragY < -size.height * 0.6f) {
                                viewModel.clearWelcome()
                            } else {
                                dragX = 0f
                                dragY = 0f
                            }
                        },
                        onDragCancel = { dragX = 0f; dragY = 0f }
                    ) { change, amount ->
                        change.consume()
                        dragX += amount.x
                        dragY = (dragY + amount.y).coerceAtMost(0f)
                    }
                }
        ) {
            Row(modifier = Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = Color.White)
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text(lastMessage, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                    Text("You are now logged in.", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                }
            }
        }
    }
}
