package com.example.rfidpaymentsys.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.rfidpaymentsys.data.entity.Transaction
import com.example.rfidpaymentsys.navigation.Screen
import com.example.rfidpaymentsys.ui.components.BrandTopAppBar
import com.example.rfidpaymentsys.ui.components.TransactionRow
import com.example.rfidpaymentsys.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HistoryFilter(val label: String) {
    ALL("All"), RIDES("Rides"), TOP_UPS("Top-ups"), OTHER("Other")
}

private fun Transaction.matches(filter: HistoryFilter): Boolean = when (filter) {
    HistoryFilter.ALL -> true
    HistoryFilter.RIDES -> method == "RFID"
    HistoryFilter.TOP_UPS -> method == "TOP_UP" || method == "DEPOSIT" || method == "BOOTH_TOPUP" || method.startsWith("ONLINE_")
    HistoryFilter.OTHER -> !(method == "RFID" || method == "TOP_UP" || method == "DEPOSIT" || method == "BOOTH_TOPUP" || method.startsWith("ONLINE_"))
}

/** Full transaction history of the signed-in client: rides, top-ups and everything else on the account. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientHistoryScreen(viewModel: MainViewModel) {
    val user = viewModel.currentUser
    val history by if (user != null) {
        viewModel.getTransactionHistory(user.userID).collectAsState(emptyList())
    } else {
        remember { mutableStateOf(emptyList<Transaction>()) }
    }
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    val shown = remember(history, filter) { history.filter { it.matches(filter) } }

    BackHandler { viewModel.navigateTo(Screen.ClientDashboard.route) }

    Scaffold(
        topBar = {
            BrandTopAppBar(
                title = { Text("Transaction history") },
                navigationIcon = {
                    IconButton(onClick = { viewModel.navigateTo(Screen.ClientDashboard.route) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HistoryFilter.values().forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                }
            }

            if (shown.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    Text(
                        if (history.isEmpty()) "No activity yet. Your rides and top-ups will show up here."
                        else "Nothing here for this filter.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp
                    )
                }
            } else {
                val dayFormat = remember { SimpleDateFormat("EEEE, MMM d, yyyy", Locale.US) }
                // Group by calendar day so the list reads like a statement
                val grouped = remember(shown) { shown.groupBy { dayFormat.format(Date(it.timestamp)) } }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp)
                ) {
                    grouped.forEach { (day, dayItems) ->
                        item(key = "h-$day") {
                            Text(
                                day,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
                            )
                        }
                        item(key = "c-$day") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    dayItems.forEachIndexed { index, tx ->
                                        TransactionRow(tx)
                                        if (index < dayItems.lastIndex) HorizontalDivider()
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(modifier = Modifier.height(24.dp)) }
                }
            }
        }
    }
}
