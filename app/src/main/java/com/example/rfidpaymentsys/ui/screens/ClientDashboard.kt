package com.example.rfidpaymentsys.ui.screens
import com.example.rfidpaymentsys.ui.components.BrandTopAppBar
import androidx.compose.material.icons.filled.Email
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import com.example.rfidpaymentsys.navigation.Screen
import androidx.compose.material.icons.filled.History

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.entity.Transaction
import com.example.rfidpaymentsys.data.entity.passengerTypeLabel
import com.example.rfidpaymentsys.ui.components.ActionTile
import com.example.rfidpaymentsys.ui.components.GradientBalanceCard
import com.example.rfidpaymentsys.ui.components.TransactionRow
import com.example.rfidpaymentsys.ui.components.formatPeso
import com.example.rfidpaymentsys.ui.components.maskMobile
import com.example.rfidpaymentsys.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientDashboard(viewModel: MainViewModel) {
    val user = viewModel.currentUser
    // The passenger type changes when the admin approves a discount, so read it from the live account list
    val allUsers by viewModel.allUsers.collectAsState()
    val livePassengerType = allUsers.firstOrNull { it.userID == user?.userID }?.passengerType ?: user?.passengerType ?: "REGULAR"
    val recentTransactions by if (user != null) {
        viewModel.getRecentTransactions(user.userID).collectAsState(emptyList())
    } else {
        remember { mutableStateOf(emptyList<Transaction>()) }
    }

    var showLoadDialog by remember { mutableStateOf(false) }

    // Android 13+ asks before an app may show notifications (used for the low-balance reminder)
    val context = androidx.compose.ui.platform.LocalContext.current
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
    var balanceVisible by remember { mutableStateOf(true) }
    var showCardConcerns by remember { mutableStateOf(false) }
    var showSendIdAgain by remember { mutableStateOf(false) }

    val activity = LocalContext.current as? Activity
    BackHandler {
        // A remembered user just leaves the app; logging out is done with the logout button.
        if (viewModel.isSessionRemembered) activity?.moveTaskToBack(true) else viewModel.showLogoutDialog = true
    }

    Scaffold(
        topBar = {
            BrandTopAppBar(
                title = {
                    Column {
                        Text(user?.name ?: "Client", fontWeight = FontWeight.Bold)
                        Text("UID: ${user?.userID ?: "-"}", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.navigateTo(Screen.ClientSupport.route) }) {
                        BadgedBox(badge = {
                            val unread = viewModel.myUnreadMessages
                            if (unread > 0) Badge { Text(unread.toString()) }
                        }) {
                            Icon(Icons.Default.Email, contentDescription = "Inbox")
                        }
                    }
                    IconButton(onClick = { viewModel.showLogoutDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Logout")
                    }
                }
            )
        }
    ) { padding ->
        if (user == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("User not found. Please login again.")
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                GradientBalanceCard(
                    title = "Available balance",
                    amountText = if (balanceVisible) formatPeso(user.balance) else "₱ ••••••",
                    footer = "Fare: " + formatPeso(viewModel.fareFor(livePassengerType)) +
                        " (" + passengerTypeLabel(livePassengerType) + ")",
                    trailing = {
                        IconButton(onClick = { balanceVisible = !balanceVisible }) {
                            Icon(
                                if (balanceVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = "Show or hide balance",
                                tint = Color.White
                            )
                        }
                    }
                )

                if (user.balance < viewModel.regularFare * 3) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFC62828))
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = if (user.balance < viewModel.regularFare) "Your balance is too low for your next ride. Please load now."
                                else "Low balance. Please load soon.",
                                color = Color(0xFFC62828),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionTile(Icons.Default.Add, "Load", { showLoadDialog = true }, Modifier.weight(1f))
                    ActionTile(Icons.Default.History, "History", { viewModel.navigateTo(Screen.ClientHistory.route) }, Modifier.weight(1f))
                    ActionTile(Icons.Default.CreditCard, "Card", { showCardConcerns = true }, Modifier.weight(1f))
                    ActionTile(Icons.Default.Lock, "Password", { viewModel.showChangePasswordDialog = true }, Modifier.weight(1f))
                }

                if (viewModel.currentCard?.status == "DISABLED") {
                    Spacer(modifier = Modifier.height(12.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Your card is disabled and cannot be used to pay.",
                                color = Color(0xFFE65100),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { showCardConcerns = true }) { Text("MANAGE") }
                        }
                    }
                }

                DiscountStatusCard(viewModel.myDiscount) { showSendIdAgain = true }

                TopUpStatusCard(viewModel.topUpRequests)

                FareNoticeCard(viewModel.fareNotice, user.registrationDate)

                Spacer(modifier = Modifier.height(16.dp))
                SupportPromptCard(
                    unread = viewModel.myUnreadMessages,
                    onClick = { viewModel.navigateTo(Screen.ClientSupport.route) }
                )

                Spacer(modifier = Modifier.height(28.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Recent activity", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    TextButton(onClick = { viewModel.navigateTo(Screen.ClientHistory.route) }) { Text("SEE ALL") }
                }
                Spacer(modifier = Modifier.height(4.dp))

                if (recentTransactions.isEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Text(
                            "No activity yet. Your rides and top-ups will show up here.",
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                            recentTransactions.forEachIndexed { index, tx ->
                                TransactionRow(tx)
                                if (index < recentTransactions.lastIndex) HorizontalDivider()
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    viewModel.pendingFareNotice?.let { notice ->
        FareNoticeDialog(notice) { viewModel.dismissFareNotice() }
    }
    if (showCardConcerns) {
        CardConcernsDialog(viewModel) { showCardConcerns = false }
    }
    viewModel.myDiscount?.let { request ->
        if (showSendIdAgain) SendIdAgainDialog(viewModel, request) { showSendIdAgain = false }
    }

    if (showLoadDialog) {
        GcashTopUpDialog(viewModel) { showLoadDialog = false }
    }
}
