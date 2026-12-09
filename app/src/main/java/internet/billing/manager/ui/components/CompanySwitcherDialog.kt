package internet.billing.manager.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import internet.billing.manager.ui.localization.LanguageManager
import internet.billing.manager.ui.theme.*
import internet.billing.manager.util.CompanyProfile
import internet.billing.manager.util.CompanyProfileManager

@Composable
fun CompanySwitcherDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isBangla = LanguageManager.isBengali()
    val profiles = CompanyProfileManager.profiles
    val activeId = CompanyProfileManager.activeCompanyId

    var newCompanyName by remember { mutableStateOf("") }
    var editingProfile by remember { mutableStateOf<CompanyProfile?>(null) }
    var editNameText by remember { mutableStateOf("") }
    var deletingProfile by remember { mutableStateOf<CompanyProfile?>(null) }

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
                                .background(AccentCyan.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Business,
                                contentDescription = null,
                                tint = AccentCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (isBangla) "কোম্পানি পরিবর্তন / ম্যানেজ" else "Switch / Manage Company",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp
                            )
                            Text(
                                text = if (isBangla) "প্রতিটি কোম্পানির হিসাব সম্পূর্ণ আলাদা" else "Each company keeps separate accounts",
                                color = TextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = TextMuted)
                    }
                }

                // Company List
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(profiles, key = { it.id }) { profile ->
                        val isActive = profile.id == activeId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isActive) AccentCyan.copy(alpha = 0.12f)
                                    else BgCardLight.copy(alpha = 0.6f)
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isActive) AccentCyan else CardBorder,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    if (!isActive) {
                                        onDismiss()
                                        CompanyProfileManager.switchCompany(context, profile.id)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (isActive) AccentGreen else TextMuted.copy(alpha = 0.4f))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.name,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isActive) {
                                        if (isBangla) "বর্তমানে চালু আছে" else "Currently Active"
                                    } else {
                                        if (isBangla) "ট্যাপ করে সুইচ করুন" else "Tap to switch"
                                    },
                                    color = if (isActive) AccentGreen else TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            IconButton(
                                onClick = {
                                    editingProfile = profile
                                    editNameText = profile.name
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Rename",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            if (profile.id != CompanyProfileManager.DEFAULT_ID) {
                                IconButton(
                                    onClick = { deletingProfile = profile },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete",
                                        tint = AccentRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Divider(color = CardBorder.copy(alpha = 0.5f))

                // Add New Company Section
                Text(
                    text = if (isBangla) "নতুন কোম্পানি যোগ করুন" else "Add New Company",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newCompanyName,
                        onValueChange = { newCompanyName = it },
                        placeholder = {
                            Text(
                                text = if (isBangla) "যেমন: Company 2" else "e.g. Company 2",
                                color = TextMuted,
                                fontSize = 13.sp
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentCyan,
                            unfocusedBorderColor = CardBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        )
                    )
                    Button(
                        onClick = {
                            val name = newCompanyName.trim()
                            if (name.isEmpty()) {
                                Toast.makeText(
                                    context,
                                    if (isBangla) "কোম্পানির নাম লিখুন" else "Enter company name",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@Button
                            }
                            val created = CompanyProfileManager.addCompany(context, name)
                            newCompanyName = ""
                            onDismiss()
                            CompanyProfileManager.switchCompany(context, created.id)
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = BgDark, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isBangla) "যোগ" else "Add",
                            color = BgDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }

    // Rename Dialog
    editingProfile?.let { target ->
        AlertDialog(
            onDismissRequest = { editingProfile = null },
            title = {
                Text(
                    text = if (isBangla) "কোম্পানির নাম পরিবর্তন" else "Rename Company",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                OutlinedTextField(
                    value = editNameText,
                    onValueChange = { editNameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        CompanyProfileManager.renameCompany(context, target.id, editNameText)
                        editingProfile = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                ) {
                    Text(if (isBangla) "সেভ" else "Save", color = BgDark, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingProfile = null }) {
                    Text(if (isBangla) "বাতিল" else "Cancel", color = TextMuted)
                }
            },
            containerColor = BgCard
        )
    }

    // Delete Confirmation Dialog
    deletingProfile?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingProfile = null },
            title = {
                Text(
                    text = if (isBangla) "কোম্পানি মুছে ফেলুন?" else "Delete Company?",
                    color = AccentRed,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Text(
                    text = if (isBangla) "'${target.name}'-এর সব গ্রাহক, বিল ও পেমেন্ট হিসাব স্থায়ীভাবে মুছে যাবে!"
                    else "All customers, bills, and payments for '${target.name}' will be permanently deleted!",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val wasActive = target.id == CompanyProfileManager.activeCompanyId
                        CompanyProfileManager.deleteCompany(context, target.id)
                        deletingProfile = null
                        if (wasActive) {
                            onDismiss()
                            CompanyProfileManager.switchCompany(context, CompanyProfileManager.DEFAULT_ID)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed)
                ) {
                    Text(if (isBangla) "মুছে ফেলুন" else "Delete", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProfile = null }) {
                    Text(if (isBangla) "বাতিল" else "Cancel", color = TextMuted)
                }
            },
            containerColor = BgCard
        )
    }
}
