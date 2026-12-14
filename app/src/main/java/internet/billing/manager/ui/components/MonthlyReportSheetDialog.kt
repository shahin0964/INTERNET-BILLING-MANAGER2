package internet.billing.manager.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import internet.billing.manager.InternetBillingApp
import internet.billing.manager.data.model.BillEntry
import internet.billing.manager.data.model.Customer
import internet.billing.manager.data.model.Expense
import internet.billing.manager.data.model.IspSettings
import internet.billing.manager.data.model.PaymentTransaction
import internet.billing.manager.ui.localization.LanguageManager
import internet.billing.manager.ui.theme.*
import internet.billing.manager.ui.viewmodel.BillingViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun MonthlyReportSheetDialog(
    viewModel: BillingViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isBangla = LanguageManager.isBengali()
    val ispSettings by viewModel.ispSettings.collectAsState()
    val allCustomers by viewModel.allCustomers.collectAsState()

    var selectedCalendar by remember { mutableStateOf(Calendar.getInstance()) }
    val monthYearKey = remember(selectedCalendar.timeInMillis) {
        SimpleDateFormat("yyyy-MM", Locale.US).format(selectedCalendar.time)
    }
    val monthDisplay = remember(selectedCalendar.timeInMillis) {
        SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(selectedCalendar.time)
    }

    var monthBills by remember { mutableStateOf<List<BillEntry>>(emptyList()) }
    var monthPayments by remember { mutableStateOf<List<PaymentTransaction>>(emptyList()) }
    var monthExpenses by remember { mutableStateOf<List<Expense>>(emptyList()) }
    var isExporting by remember { mutableStateOf(false) }

    LaunchedEffect(monthYearKey) {
        withContext(Dispatchers.IO) {
            val db = (context.applicationContext as InternetBillingApp).database
            monthBills = db.billDao().getBillsForMonth(monthYearKey).first()
            monthPayments = db.paymentDao().getPaymentsForMonth(monthYearKey).first()
            monthExpenses = db.expenseDao().getExpensesForMonth(monthYearKey).first()
        }
    }

    val totalBilled = monthBills.sumOf { it.billAmount }
    val totalCollected = monthPayments.sumOf { it.amount }
    val totalDiscount = monthPayments.sumOf { it.discount }
    val totalExpenses = monthExpenses.sumOf { it.amount }
    val netProfit = (totalCollected - totalExpenses).coerceAtLeast(0.0)
    val totalDue = allCustomers.sumOf { it.dueAmount }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wrapContentHeight(),
            shape = RoundedCornerShape(18.dp),
            color = BgCard,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(AccentGreen.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Assessment,
                                contentDescription = null,
                                tint = AccentGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (isBangla) "মাসিক হিসাব শিট (Monthly Sheet)" else "Monthly Report Sheet",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp
                            )
                            Text(
                                text = if (isBangla) "প্রতি মাসের পূর্ণাঙ্গ হিসাব PDF বা Excel/CSV-তে নিন" else "Export complete monthly report as PDF or CSV",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = TextMuted)
                    }
                }

                // Month Selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(BgCardLight)
                        .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = {
                            selectedCalendar = (selectedCalendar.clone() as Calendar).apply {
                                add(Calendar.MONTH, -1)
                            }
                        },
                        modifier = Modifier.size(34.dp).clip(CircleShape)
                    ) {
                        Icon(Icons.Default.ChevronLeft, contentDescription = "Prev", tint = AccentCyan)
                    }
                    Text(
                        text = monthDisplay,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp
                    )
                    IconButton(
                        onClick = {
                            selectedCalendar = (selectedCalendar.clone() as Calendar).apply {
                                add(Calendar.MONTH, 1)
                            }
                        },
                        modifier = Modifier.size(34.dp).clip(CircleShape)
                    ) {
                        Icon(Icons.Default.ChevronRight, contentDescription = "Next", tint = AccentCyan)
                    }
                }

                // Summary Preview Card
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BgDark.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, CardBorderSubtle)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SheetSummaryRow(
                            label = if (isBangla) "মোট গ্রাহক" else "Total Customers",
                            value = "${allCustomers.size} (${allCustomers.count { it.status == Customer.STATUS_ACTIVE }} Active)",
                            valueColor = TextPrimary
                        )
                        SheetSummaryRow(
                            label = if (isBangla) "এই মাসের বিল" else "Billed This Month",
                            value = "৳${totalBilled.toInt()}",
                            valueColor = AccentCyan
                        )
                        SheetSummaryRow(
                            label = if (isBangla) "এই মাসের আদায়" else "Collected This Month",
                            value = "৳${totalCollected.toInt()}",
                            valueColor = AccentGreen
                        )
                        SheetSummaryRow(
                            label = if (isBangla) "ডিসকাউন্ট ও খরচ" else "Discount & Expenses",
                            value = "৳${totalDiscount.toInt()} / ৳${totalExpenses.toInt()}",
                            valueColor = AccentOrange
                        )
                        SheetSummaryRow(
                            label = if (isBangla) "নিট লাভ (Profit)" else "Net Profit",
                            value = "৳${netProfit.toInt()}",
                            valueColor = AccentGreen
                        )
                        SheetSummaryRow(
                            label = if (isBangla) "বর্তমান মোট বকেয়া" else "Total Outstanding Due",
                            value = "৳${totalDue.toInt()}",
                            valueColor = AccentRed
                        )
                    }
                }

                // Export Buttons
                Button(
                    onClick = {
                        isExporting = true
                        scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                generateMonthlyPdfSheet(
                                    context = context,
                                    monthYearKey = monthYearKey,
                                    monthDisplay = monthDisplay,
                                    settings = ispSettings,
                                    customers = allCustomers,
                                    bills = monthBills,
                                    payments = monthPayments,
                                    expenses = monthExpenses
                                )
                            }
                            isExporting = false
                            if (file != null) {
                                shareExportedFile(context, file, "application/pdf", "Monthly Report ($monthDisplay)")
                            } else {
                                Toast.makeText(context, "PDF export failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isExporting,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = BgDark, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isBangla) "PDF শিট তৈরি ও শেয়ার করুন" else "Generate & Share PDF Sheet",
                        color = BgDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp
                    )
                }

                OutlinedButton(
                    onClick = {
                        isExporting = true
                        scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                generateMonthlyCsvSheet(
                                    context = context,
                                    monthYearKey = monthYearKey,
                                    monthDisplay = monthDisplay,
                                    settings = ispSettings,
                                    customers = allCustomers,
                                    bills = monthBills,
                                    payments = monthPayments,
                                    expenses = monthExpenses
                                )
                            }
                            isExporting = false
                            if (file != null) {
                                shareExportedFile(context, file, "text/csv", "Monthly Sheet CSV ($monthDisplay)")
                            } else {
                                Toast.makeText(context, "CSV export failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isExporting,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AccentGreen.copy(alpha = 0.6f))
                ) {
                    Icon(Icons.Default.TableChart, contentDescription = null, tint = AccentGreen, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isBangla) "Excel / CSV শিট ডাউনলোড ও শেয়ার" else "Export & Share Excel / CSV Sheet",
                        color = AccentGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetSummaryRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = TextSecondary, fontSize = 12.sp)
        Text(text = value, color = valueColor, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
    }
}

private fun shareExportedFile(context: Context, file: File, mimeType: String, title: String) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, title))
    } catch (e: Exception) {
        Toast.makeText(context, "Share error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}

private fun generateMonthlyCsvSheet(
    context: Context,
    monthYearKey: String,
    monthDisplay: String,
    settings: IspSettings?,
    customers: List<Customer>,
    bills: List<BillEntry>,
    payments: List<PaymentTransaction>,
    expenses: List<Expense>
): File? {
    return try {
        val dir = File(context.cacheDir, "reports").apply { if (!exists()) mkdirs() }
        val file = File(dir, "IBM_Sheet_${monthYearKey}.csv")
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM for Excel
        val companyName = settings?.companyName?.ifBlank { "Internet Billing Manager" } ?: "Internet Billing Manager"
        sb.appendLine("\"$companyName - Monthly Sheet ($monthDisplay)\"")
        sb.appendLine("Code,Name,Phone,Package,Monthly Bill,Billed ($monthYearKey),Paid ($monthYearKey),Current Due,Status")

        val billByCust = bills.associateBy { it.customerId }
        val paidByCust = payments.groupBy { it.customerId }.mapValues { entry -> entry.value.sumOf { it.amount } }

        for (c in customers) {
            val billedAmt = billByCust[c.id]?.billAmount ?: 0.0
            val paidAmt = paidByCust[c.id] ?: 0.0
            sb.appendLine(
                "\"${c.customerCode}\",\"${c.name.replace("\"", "\"\"")}\",\"${c.phone}\",\"${c.packageName}\",${c.monthlyBill.toInt()},${billedAmt.toInt()},${paidAmt.toInt()},${c.dueAmount.toInt()},\"${c.status}\""
            )
        }

        val totalBilled = bills.sumOf { it.billAmount }
        val totalPaid = payments.sumOf { it.amount }
        val totalExpenses = expenses.sumOf { it.amount }
        sb.appendLine()
        sb.appendLine("Summary,Amount")
        sb.appendLine("Total Billed,${totalBilled.toInt()}")
        sb.appendLine("Total Collected,${totalPaid.toInt()}")
        sb.appendLine("Total Expenses,${totalExpenses.toInt()}")
        sb.appendLine("Net Profit,${(totalPaid - totalExpenses).coerceAtLeast(0.0).toInt()}")
        sb.appendLine("Total Outstanding Due,${customers.sumOf { it.dueAmount }.toInt()}")

        file.writeText(sb.toString(), Charsets.UTF_8)
        file
    } catch (_: Exception) {
        null
    }
}

private fun generateMonthlyPdfSheet(
    context: Context,
    monthYearKey: String,
    monthDisplay: String,
    settings: IspSettings?,
    customers: List<Customer>,
    bills: List<BillEntry>,
    payments: List<PaymentTransaction>,
    expenses: List<Expense>
): File? {
    return try {
        val dir = File(context.cacheDir, "reports").apply { if (!exists()) mkdirs() }
        val file = File(dir, "IBM_Sheet_${monthYearKey}.pdf")

        val pageWidth = 595
        val pageHeight = 842
        val pdf = PdfDocument()

        val titlePaint = Paint().apply {
            color = AndroidColor.parseColor("#0F172A")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint().apply {
            color = AndroidColor.parseColor("#475569")
            textSize = 10f
        }
        val headerPaint = Paint().apply {
            color = AndroidColor.WHITE
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val headerBgPaint = Paint().apply {
            color = AndroidColor.parseColor("#0F172A")
        }
        val rowPaint = Paint().apply {
            color = AndroidColor.parseColor("#1E293B")
            textSize = 8.5f
        }
        val linePaint = Paint().apply {
            color = AndroidColor.parseColor("#CBD5E1")
            strokeWidth = 0.8f
        }

        val billByCust = bills.associateBy { it.customerId }
        val paidByCust = payments.groupBy { it.customerId }.mapValues { entry -> entry.value.sumOf { it.amount } }

        val companyName = settings?.companyName?.ifBlank { "Internet Billing Manager" } ?: "Internet Billing Manager"
        val totalBilled = bills.sumOf { it.billAmount }.toInt()
        val totalPaid = payments.sumOf { it.amount }.toInt()
        val totalExpenses = expenses.sumOf { it.amount }.toInt()
        val totalDue = customers.sumOf { it.dueAmount }.toInt()

        var pageNum = 1
        var pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
        var page = pdf.startPage(pageInfo)
        var canvas = page.canvas

        fun drawHeader() {
            canvas.drawText("$companyName — Monthly Sheet ($monthDisplay)", 28f, 36f, titlePaint)
            canvas.drawText(
                "Billed: Tk $totalBilled  |  Collected: Tk $totalPaid  |  Expenses: Tk $totalExpenses  |  Profit: Tk ${(totalPaid - totalExpenses).coerceAtLeast(0)}  |  Due: Tk $totalDue",
                28f,
                54f,
                subPaint
            )
            canvas.drawRect(24f, 66f, pageWidth - 24f, 84f, headerBgPaint)
            canvas.drawText("Code", 30f, 78f, headerPaint)
            canvas.drawText("Customer Name", 78f, 78f, headerPaint)
            canvas.drawText("Phone", 215f, 78f, headerPaint)
            canvas.drawText("Bill", 315f, 78f, headerPaint)
            canvas.drawText("Paid", 375f, 78f, headerPaint)
            canvas.drawText("Due", 435f, 78f, headerPaint)
            canvas.drawText("Status", 500f, 78f, headerPaint)
        }

        drawHeader()
        var y = 100f

        for (c in customers) {
            if (y > pageHeight - 40f) {
                pdf.finishPage(page)
                pageNum++
                pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                page = pdf.startPage(pageInfo)
                canvas = page.canvas
                drawHeader()
                y = 100f
            }

            val billedAmt = (billByCust[c.id]?.billAmount ?: 0.0).toInt()
            val paidAmt = (paidByCust[c.id] ?: 0.0).toInt()
            val nameSafe = c.name.ifBlank { c.pppoeUsername }.take(22)

            canvas.drawText(c.customerCode.take(8), 30f, y, rowPaint)
            canvas.drawText(nameSafe, 78f, y, rowPaint)
            canvas.drawText(c.phone.take(14), 215f, y, rowPaint)
            canvas.drawText("Tk $billedAmt", 315f, y, rowPaint)
            canvas.drawText("Tk $paidAmt", 375f, y, rowPaint)
            canvas.drawText("Tk ${c.dueAmount.toInt()}", 435f, y, rowPaint)
            canvas.drawText(c.status, 500f, y, rowPaint)
            canvas.drawLine(24f, y + 5f, pageWidth - 24f, y + 5f, linePaint)
            y += 18f
        }

        pdf.finishPage(page)
        FileOutputStream(file).use { pdf.writeTo(it) }
        pdf.close()
        file
    } catch (_: Exception) {
        null
    }
}
