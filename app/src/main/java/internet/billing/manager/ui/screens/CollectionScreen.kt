package internet.billing.manager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import internet.billing.manager.data.model.Customer
import internet.billing.manager.data.model.Expense
import internet.billing.manager.ui.components.GlassCard
import internet.billing.manager.ui.components.GlowStatCard
import internet.billing.manager.ui.localization.appStrings
import internet.billing.manager.ui.theme.*
import internet.billing.manager.ui.viewmodel.BillingViewModel
import internet.billing.manager.ui.viewmodel.PaymentReceiptData
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun CollectionScreen(
    viewModel: BillingViewModel,
    onNavigateToDailyEntry: () -> Unit,
    onNavigateToExpense: () -> Unit,
    modifier: Modifier = Modifier
) {
    val monthDisplay by viewModel.currentMonthYearDisplay.collectAsState()
    val monthlyBill by viewModel.totalActiveMonthlyBill.collectAsState()
    val totalCollected by viewModel.totalCollectedThisMonth.collectAsState()
    val totalDue by viewModel.totalOutstandingDue.collectAsState()
    val outflow by viewModel.expenseOutflow.collectAsState()
    val ispSettings by viewModel.ispSettings.collectAsState()
    val dynamicBandwidthBill by viewModel.monthlyBandwidthBill.collectAsState()
    val recentPayments by viewModel.selectedMonthPayments.collectAsState()
    val allCustomers by viewModel.allCustomers.collectAsState()

    var selectedPaymentMethodFilter by remember { mutableStateOf("All") }
    var showPaymentFilterMenu by remember { mutableStateOf(false) }
    val paymentFilterOptions = listOf("All", "Cash", "bKash", "Nagad", "Bank")

    val filteredPayments = remember(recentPayments, selectedPaymentMethodFilter) {
        if (selectedPaymentMethodFilter == "All") {
            recentPayments
        } else {
            recentPayments.filter {
                it.paymentMethod.equals(selectedPaymentMethodFilter, ignoreCase = true)
            }
        }
    }

    val totalDiscountThisMonth by viewModel.totalDiscountThisMonth.collectAsState()
    val bandwidthBill = if (dynamicBandwidthBill > 0.0) dynamicBandwidthBill else (ispSettings?.bandwidthBill ?: 0.0)
    val discount = totalDiscountThisMonth
    val previousDue = (totalDue - monthlyBill).coerceAtLeast(0.0)
    val otherExpenses = (outflow - dynamicBandwidthBill).coerceAtLeast(0.0)
    val monthlyProfit = (totalCollected - bandwidthBill - otherExpenses).coerceAtLeast(0.0)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .padding(horizontal = 12.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Header: Billing & Collection Overview
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = appStrings.collectionTitle,
                        color = TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Track payments, dues & financial metrics",
                        color = TextSecondary,
                        fontSize = 10.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(BgCard)
                        .clickable { viewModel.showCollectPaymentDialog = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Collect",
                        tint = AccentGreen,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 2. Month Selector (< October 2026 >)
        item {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                borderColor = CardBorderSubtle
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.previousMonth() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Previous Month",
                            tint = AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Text(
                        text = monthDisplay,
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )

                    IconButton(
                        onClick = { viewModel.nextMonth() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Next Month",
                            tint = AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 3. Financial Metrics Cards Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Row 1: Total Bill & Total Collected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlowStatCard(
                        title = appStrings.totalBillAmount,
                        value = "৳${monthlyBill.toInt()}",
                        accentColor = AccentCyan,
                        icon = Icons.Default.Receipt,
                        subtitle = "Billed this month",
                        modifier = Modifier.weight(1f)
                    )
                    GlowStatCard(
                        title = appStrings.totalPaidAmount,
                        value = "৳${totalCollected.toInt()}",
                        accentColor = AccentGreen,
                        icon = Icons.Default.CheckCircle,
                        subtitle = "Payments received",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Row 2: Previous Due & Total Due
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlowStatCard(
                        title = appStrings.previousDueTitle,
                        value = "৳${previousDue.toInt()}",
                        accentColor = AccentPurple,
                        icon = Icons.Default.History,
                        subtitle = "Unpaid past balance",
                        modifier = Modifier.weight(1f)
                    )
                    GlowStatCard(
                        title = appStrings.totalDueAmount,
                        value = "৳${totalDue.toInt()}",
                        accentColor = AccentOrange,
                        icon = Icons.Default.Warning,
                        subtitle = "Total pending",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Row 3: Bandwidth Bill & Monthly Profit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlowStatCard(
                        title = appStrings.bandwidthBillTitle,
                        value = "৳${bandwidthBill.toInt()}",
                        accentColor = AccentBlue,
                        icon = Icons.Default.Speed,
                        subtitle = appStrings.bandwidthBillSubtitle,
                        modifier = Modifier.weight(1f)
                    )
                    GlowStatCard(
                        title = appStrings.monthlyProfitTitle,
                        value = "৳${monthlyProfit.toInt()}",
                        accentColor = AccentGold,
                        icon = Icons.Default.TrendingUp,
                        subtitle = appStrings.monthlyProfitSubtitle,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Row 4: Discount
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlowStatCard(
                        title = "Discount",
                        value = "৳${discount.toInt()}",
                        accentColor = Color(0xFFE0E0E0),
                        icon = Icons.Default.Discount,
                        subtitle = "Customer rebates",
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        // 4. Quick Action Cards: Daily Bill Entry & Expense Management
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Card 1: Daily Bill Entry
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigateToDailyEntry() },
                    shape = RoundedCornerShape(12.dp),
                    borderColor = CardBorderSubtle
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AccentCyan.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = null,
                                    tint = AccentCyan,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = appStrings.dailyBillEntry,
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "View daily collection entries by date",
                                    color = TextSecondary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Card 2: Expense Management
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigateToExpense() },
                    shape = RoundedCornerShape(12.dp),
                    borderColor = CardBorderSubtle
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AccentPurple.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Receipt,
                                    contentDescription = null,
                                    tint = AccentPurple,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = appStrings.expenseTitle,
                                    color = TextPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Track and manage office & maintenance costs",
                                    color = TextSecondary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // 5. Button: Record Customer Payment
        item {
            Button(
                onClick = { viewModel.showCollectPaymentDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentGreen)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = BgDark,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = appStrings.recordCollectionTitle,
                    color = BgDark,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }

        // 6. Recent Collections List
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = appStrings.paymentHistory,
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isMethodFiltered = selectedPaymentMethodFilter != "All"
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (isMethodFiltered) AccentCyan.copy(alpha = 0.18f) else BgCard
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isMethodFiltered) AccentCyan else CardBorder,
                                    shape = RoundedCornerShape(50)
                                )
                                .clickable { showPaymentFilterMenu = true }
                                .padding(horizontal = if (isMethodFiltered) 8.dp else 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = "Filter Payment Method",
                                tint = if (isMethodFiltered) AccentCyan else TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            if (isMethodFiltered) {
                                Text(
                                    text = selectedPaymentMethodFilter,
                                    color = AccentCyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showPaymentFilterMenu,
                            onDismissRequest = { showPaymentFilterMenu = false },
                            modifier = Modifier.background(BgCard)
                        ) {
                            paymentFilterOptions.forEach { method ->
                                val selected = selectedPaymentMethodFilter == method
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = method,
                                                color = if (selected) AccentCyan else TextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = AccentCyan,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        selectedPaymentMethodFilter = method
                                        showPaymentFilterMenu = false
                                    }
                                )
                            }
                        }
                    }

                    Text(
                        text = "${filteredPayments.size} entries",
                        color = TextMuted,
                        fontSize = 10.5.sp
                    )
                }
            }
        }

        if (filteredPayments.isEmpty()) {
            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "No collection records yet",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Tap 'Record Customer Payment' to collect bill",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        } else {
            items(filteredPayments, key = { it.id }) { tx ->
                val dateStr = remember(tx.dateMillis) {
                    SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(tx.dateMillis))
                }
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    borderColor = CardBorderSubtle
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(AccentGreen.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = AccentGreen,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = tx.customerName,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "${tx.customerCode} • ${tx.paymentMethod} • $dateStr",
                                    color = TextSecondary,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "+৳${tx.amount.toInt()}",
                                    color = AccentGreen,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (tx.discount > 0) {
                                    Text(
                                        text = "ছাড়: ৳${tx.discount.toInt()}",
                                        color = AccentCyan,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            // Money Receipt Icon Button
                            IconButton(
                                onClick = {
                                    val matchedCustomer = allCustomers.find { it.id == tx.customerId }
                                        ?: allCustomers.find { it.customerCode.equals(tx.customerCode, ignoreCase = true) || it.pppoeUsername.equals(tx.customerCode, ignoreCase = true) }
                                        ?: Customer(
                                            id = tx.customerId,
                                            name = tx.customerName,
                                            pppoeUsername = tx.customerCode,
                                            customerCode = tx.customerCode,
                                            phone = "",
                                            dueAmount = 0.0,
                                            monthlyBill = tx.amount
                                        )
                                    viewModel.lastPaymentReceiptData = PaymentReceiptData(
                                        customer = matchedCustomer,
                                        amount = tx.amount,
                                        discount = tx.discount,
                                        method = tx.paymentMethod,
                                        note = tx.note,
                                        timestamp = tx.dateMillis
                                    )
                                    viewModel.showPaymentReceiptPopup = true
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ReceiptLong,
                                    contentDescription = "Money Receipt",
                                    tint = AccentCyan,
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            IconButton(
                                onClick = { viewModel.paymentToDelete = tx },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Delete Payment",
                                    tint = AccentRed.copy(alpha = 0.85f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
