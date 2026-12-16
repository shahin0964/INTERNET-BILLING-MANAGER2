package internet.billing.manager.util

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import internet.billing.manager.InternetBillingApp
import internet.billing.manager.data.model.BillEntry
import internet.billing.manager.data.model.Customer
import internet.billing.manager.data.model.Expense
import internet.billing.manager.data.model.InternetPackage
import internet.billing.manager.data.model.IspSettings
import internet.billing.manager.data.model.PaymentTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Temporary importer for migrating local backups (.ispbackup encrypted & .json plain)
 * from the legacy `internet-Billing-Manager` app into `INTERNET-BILLING-MANAGER2`.
 */
object LegacyBackupImporter {
    private const val MAGIC_HEADER = "ISPBKUP1"
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val KEY_SIZE_BITS = 256
    private const val GCM_TAG_LENGTH_BITS = 128

    enum class LegacyFileType {
        ENCRYPTED_ISPBACKUP,
        PLAIN_JSON,
        UNKNOWN
    }

    data class ImportResult(
        val success: Boolean,
        val customerCount: Int = 0,
        val packageCount: Int = 0,
        val billCount: Int = 0,
        val paymentCount: Int = 0,
        val expenseCount: Int = 0,
        val errorMessage: String? = null
    )

    fun detectFileType(context: Context, uri: Uri): LegacyFileType {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(1024)
                val read = stream.read(buf)
                if (read > 0) buf.copyOf(read) else ByteArray(0)
            } ?: return LegacyFileType.UNKNOWN

            if (bytes.size >= 8) {
                val header = String(bytes.copyOfRange(0, 8), Charsets.US_ASCII)
                if (header == MAGIC_HEADER) {
                    return LegacyFileType.ENCRYPTED_ISPBACKUP
                }
            }

            val preview = String(bytes, Charsets.UTF_8).trimStart()
            if (preview.startsWith("{")) {
                return LegacyFileType.PLAIN_JSON
            }
            LegacyFileType.UNKNOWN
        } catch (_: Exception) {
            LegacyFileType.UNKNOWN
        }
    }

    fun decryptIspBackup(encryptedBytes: ByteArray, password: String): String {
        if (encryptedBytes.size < 8 + SALT_SIZE + IV_SIZE + 4) {
            throw IllegalArgumentException("CORRUPTED_FILE")
        }

        val buffer = ByteBuffer.wrap(encryptedBytes)
        val headerBytes = ByteArray(8)
        buffer.get(headerBytes)

        val headerStr = String(headerBytes, Charsets.US_ASCII)
        if (headerStr != MAGIC_HEADER) {
            throw IllegalArgumentException("CORRUPTED_FILE")
        }

        val salt = ByteArray(SALT_SIZE)
        buffer.get(salt)

        val iv = ByteArray(IV_SIZE)
        buffer.get(iv)

        val iterations = buffer.int
        if (iterations <= 0 || iterations > 500_000) {
            throw IllegalArgumentException("CORRUPTED_FILE")
        }

        val ciphertextLength = buffer.remaining()
        if (ciphertextLength <= 0) {
            throw IllegalArgumentException("CORRUPTED_FILE")
        }

        val ciphertext = ByteArray(ciphertextLength)
        buffer.get(ciphertext)

        val secretKey = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))

        val decryptedBytes = cipher.doFinal(ciphertext)
        return String(decryptedBytes, Charsets.UTF_8)
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val pbeKeySpec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_SIZE_BITS)
        val secretKeyFactory = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        } catch (_: Exception) {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        }
        val keyBytes = secretKeyFactory.generateSecret(pbeKeySpec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        password: String? = null
    ): ImportResult {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return ImportResult(success = false, errorMessage = "Cannot open file")

            if (bytes.isEmpty()) {
                return ImportResult(success = false, errorMessage = "File is empty")
            }

            val isEncrypted = bytes.size >= 8 &&
                String(bytes.copyOfRange(0, 8), Charsets.US_ASCII) == MAGIC_HEADER

            val jsonStr = if (isEncrypted) {
                if (password.isNullOrEmpty()) {
                    return ImportResult(success = false, errorMessage = "PASSWORD_REQUIRED")
                }
                try {
                    decryptIspBackup(bytes, password)
                } catch (e: AEADBadTagException) {
                    return ImportResult(success = false, errorMessage = "INCORRECT_PASSWORD")
                } catch (e: BadPaddingException) {
                    return ImportResult(success = false, errorMessage = "INCORRECT_PASSWORD")
                } catch (e: Exception) {
                    val msg = e.message ?: ""
                    return if (msg.contains("Tag mismatch", true) || msg.contains("cipher", true) || msg.contains("BadPadding", true)) {
                        ImportResult(success = false, errorMessage = "INCORRECT_PASSWORD")
                    } else {
                        ImportResult(success = false, errorMessage = "CORRUPTED_FILE")
                    }
                }
            } else {
                String(bytes, Charsets.UTF_8)
            }

            importLegacyJson(context, jsonStr)
        } catch (e: Exception) {
            ImportResult(success = false, errorMessage = e.localizedMessage ?: "Import failed")
        }
    }

    suspend fun importLegacyJson(context: Context, jsonStr: String): ImportResult {
        return try {
            val root = JSONObject(jsonStr)
            val app = context.applicationContext as InternetBillingApp
            val db = app.database

            val pkgArray = root.optJSONArray("packages") ?: JSONArray()
            val custArray = root.optJSONArray("customers") ?: JSONArray()
            val billArray = root.optJSONArray("bills") ?: JSONArray()
            val payArray = root.optJSONArray("payments") ?: JSONArray()
            val expArray = root.optJSONArray("expenses") ?: JSONArray()
            val settObj = root.optJSONObject("settings")

            val monthFormat = SimpleDateFormat("yyyy-MM", Locale.US)

            fun parseDateMillis(obj: JSONObject, vararg keys: String): Long {
                for (key in keys) {
                    if (!obj.has(key) || obj.isNull(key)) continue
                    val raw = obj.opt(key) ?: continue
                    if (raw is Number) {
                        val v = raw.toLong()
                        if (v > 0L) return if (v < 10_000_000_000L) v * 1000L else v
                    }
                    val str = raw.toString().trim()
                    if (str.isEmpty() || str.equals("null", ignoreCase = true)) continue
                    str.toLongOrNull()?.let { v ->
                        if (v > 0L) return if (v < 10_000_000_000L) v * 1000L else v
                    }
                    val patterns = arrayOf(
                        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                        "yyyy-MM-dd'T'HH:mm:ss'Z'",
                        "yyyy-MM-dd'T'HH:mm:ss.SSS",
                        "yyyy-MM-dd'T'HH:mm:ss",
                        "yyyy-MM-dd HH:mm:ss",
                        "yyyy-MM-dd",
                        "dd/MM/yyyy",
                        "dd-MM-yyyy",
                        "MMM dd, yyyy",
                        "dd MMM yyyy"
                    )
                    for (pattern in patterns) {
                        try {
                            val parsed = SimpleDateFormat(pattern, Locale.US).parse(str)
                            if (parsed != null) return parsed.time
                        } catch (_: Exception) {}
                    }
                }
                return System.currentTimeMillis()
            }

            fun normalizeMonthYear(raw: String, fallbackMillis: Long): String {
                val trimmed = raw.trim()
                if (Regex("^\\d{4}-\\d{2}$").matches(trimmed)) return trimmed
                if (Regex("^\\d{4}-\\d{1}$").matches(trimmed)) {
                    val parts = trimmed.split("-")
                    return "${parts[0]}-0${parts[1]}"
                }
                val monthPatterns = arrayOf("MMMM yyyy", "MMM yyyy", "yyyy/MM", "MM-yyyy", "MM/yyyy")
                for (pattern in monthPatterns) {
                    try {
                        val parsed = SimpleDateFormat(pattern, Locale.US).parse(trimmed)
                        if (parsed != null) return monthFormat.format(parsed)
                    } catch (_: Exception) {}
                }
                return monthFormat.format(Date(fallbackMillis))
            }

            val packages = mutableListOf<InternetPackage>()
            val packageSpeedById = mutableMapOf<Long, Int>()
            val packageColors = listOf("#00E5FF", "#00E676", "#7C4DFF", "#FF9100", "#2979FF")
            for (i in 0 until pkgArray.length()) {
                val p = pkgArray.getJSONObject(i)
                val id = p.optLong("id", 0L)
                val speed = p.optInt("speedMbps", 10)
                if (id > 0L) packageSpeedById[id] = speed
                packages.add(
                    InternetPackage(
                        id = id,
                        name = p.optString("name", "Package ${i + 1}"),
                        speedMbps = speed,
                        monthlyPrice = p.optDouble("monthlyPrice", 500.0),
                        description = p.optString("description", "High-speed optical fiber connection"),
                        colorHex = p.optString("colorHex", packageColors[i % packageColors.size])
                    )
                )
            }

            val bills = mutableListOf<BillEntry>()
            val dueSumByCustomerId = mutableMapOf<Long, Double>()
            val dueSumByCustomerCode = mutableMapOf<String, Double>()
            for (i in 0 until billArray.length()) {
                val b = billArray.getJSONObject(i)
                val custId = b.optLong("customerId", 0L)
                val custCode = b.optString("customerCode", "").trim()
                val billAmt = if (b.has("billAmount")) b.optDouble("billAmount", 0.0) else b.optDouble("amount", 0.0)
                val paidAmt = b.optDouble("paidAmount", 0.0)
                val dueAmt = if (b.has("dueAmount")) {
                    b.optDouble("dueAmount", maxOf(0.0, billAmt - paidAmt))
                } else {
                    maxOf(0.0, billAmt - paidAmt)
                }
                val statusStr = b.optString("status", "").trim()
                val isPaid = when {
                    b.has("isPaid") -> b.optBoolean("isPaid", false)
                    statusStr.equals("Paid", ignoreCase = true) -> true
                    statusStr.equals("Unpaid", ignoreCase = true) || statusStr.equals("Partial", ignoreCase = true) -> false
                    else -> dueAmt <= 0.001
                }
                val dateMillis = parseDateMillis(b, "billDateMillis", "generatedDate", "updatedAt")
                val rawMonth = b.optString("monthYear").ifBlank { b.optString("billingMonth") }
                val monthYear = normalizeMonthYear(rawMonth, dateMillis)
                val note = b.optString("notes").ifBlank { b.optString("billNumber", "") }

                if (!isPaid && dueAmt > 0.0) {
                    if (custId > 0L) {
                        dueSumByCustomerId[custId] = (dueSumByCustomerId[custId] ?: 0.0) + dueAmt
                    }
                    if (custCode.isNotEmpty()) {
                        val key = custCode.lowercase()
                        dueSumByCustomerCode[key] = (dueSumByCustomerCode[key] ?: 0.0) + dueAmt
                    }
                }

                bills.add(
                    BillEntry(
                        id = b.optLong("id", 0L),
                        customerId = custId,
                        customerName = b.optString("customerName", ""),
                        customerCode = custCode,
                        monthYear = monthYear,
                        billAmount = billAmt,
                        paidAmount = paidAmt,
                        dueAmount = dueAmt,
                        isPaid = isPaid,
                        billDateMillis = dateMillis,
                        notes = note
                    )
                )
            }

            val customers = mutableListOf<Customer>()
            val codeByCustomerId = mutableMapOf<Long, String>()
            for (i in 0 until custArray.length()) {
                val c = custArray.getJSONObject(i)
                val id = c.optLong("id", 0L)
                val code = c.optString("customerCode", "").ifBlank { "U${i + 1}" }
                if (id > 0L) codeByCustomerId[id] = code

                val pkgId = c.optLong("packageId", 0L)
                val speed = if (c.has("speedMbps")) c.optInt("speedMbps", 0) else (packageSpeedById[pkgId] ?: 0)
                val monthlyBill = if (c.has("monthlyBill")) c.optDouble("monthlyBill", 0.0) else c.optDouble("monthlyFee", 0.0)
                val dueAmount = if (c.has("dueAmount")) {
                    c.optDouble("dueAmount", 0.0)
                } else {
                    dueSumByCustomerId[id] ?: dueSumByCustomerCode[code.trim().lowercase()] ?: 0.0
                }
                val rawStatus = c.optString("status", Customer.STATUS_ACTIVE)
                val normalizedStatus = when {
                    rawStatus.equals("Suspended", ignoreCase = true) -> Customer.STATUS_SUSPENDED
                    rawStatus.equals("Inactive", ignoreCase = true) -> Customer.STATUS_INACTIVE
                    else -> Customer.STATUS_ACTIVE
                }
                val createdMillis = parseDateMillis(c, "createdDateMillis", "joiningDate", "updatedAt")

                customers.add(
                    Customer(
                        id = id,
                        customerCode = code,
                        name = c.optString("name", ""),
                        pppoeUsername = c.optString("pppoeUsername", ""),
                        phone = c.optString("phone", ""),
                        packageId = pkgId,
                        packageName = c.optString("packageName", ""),
                        speedMbps = speed,
                        monthlyBill = monthlyBill,
                        dueAmount = dueAmount,
                        billDueDay = c.optInt("billDueDay", 10),
                        status = normalizedStatus,
                        connectionType = c.optString("connectionType", "Fiber"),
                        address = c.optString("address", ""),
                        area = c.optString("area", ""),
                        nidNumber = c.optString("nidNumber", ""),
                        staticIp = c.optString("staticIp").ifBlank { c.optString("ipAddress", "") },
                        notes = c.optString("notes", ""),
                        createdDateMillis = createdMillis
                    )
                )
            }

            val payments = mutableListOf<PaymentTransaction>()
            for (i in 0 until payArray.length()) {
                val p = payArray.getJSONObject(i)
                val custId = p.optLong("customerId", 0L)
                val dateMillis = parseDateMillis(p, "dateMillis", "paymentDate", "updatedAt")
                val rawMonth = p.optString("monthYear")
                val monthYear = normalizeMonthYear(rawMonth, dateMillis)
                val custCode = p.optString("customerCode").ifBlank { codeByCustomerId[custId] ?: "" }
                val note = p.optString("note").ifBlank {
                    p.optString("notes").ifBlank { p.optString("paymentReceiptNo", "") }
                }

                payments.add(
                    PaymentTransaction(
                        id = p.optLong("id", 0L),
                        customerId = custId,
                        customerName = p.optString("customerName", ""),
                        customerCode = custCode,
                        amount = p.optDouble("amount", 0.0),
                        discount = p.optDouble("discount", 0.0),
                        paymentMethod = p.optString("paymentMethod", "Cash").ifBlank { "Cash" },
                        dateMillis = dateMillis,
                        monthYear = monthYear,
                        note = note
                    )
                )
            }

            val expenses = mutableListOf<Expense>()
            for (i in 0 until expArray.length()) {
                val e = expArray.getJSONObject(i)
                val dateMillis = parseDateMillis(e, "dateMillis", "date", "createdAt", "updatedAt")
                val rawMonth = e.optString("monthYear")
                val monthYear = normalizeMonthYear(rawMonth, dateMillis)
                expenses.add(
                    Expense(
                        id = e.optLong("id", 0L),
                        title = e.optString("title", "Expense"),
                        category = e.optString("category", Expense.CAT_OTHER).ifBlank { Expense.CAT_OTHER },
                        amount = e.optDouble("amount", 0.0),
                        dateMillis = dateMillis,
                        monthYear = monthYear,
                        note = e.optString("note", "")
                    )
                )
            }

            val existingSettings = db.settingsDao().getSettingsSync() ?: IspSettings()
            val updatedSettings = if (settObj != null) {
                existingSettings.copy(
                    id = 1,
                    companyName = settObj.optString("companyName").ifBlank { settObj.optString("ispName", existingSettings.companyName) },
                    phone = settObj.optString("phone").ifBlank { settObj.optString("hotline", existingSettings.phone) },
                    address = settObj.optString("address", existingSettings.address),
                    currencySymbol = settObj.optString("currencySymbol", existingSettings.currencySymbol).ifBlank { "৳" },
                    email = settObj.optString("email", existingSettings.email),
                    networkStatus = settObj.optString("networkStatus", existingSettings.networkStatus).ifBlank { "Operational" }
                )
            } else {
                existingSettings
            }

            db.withTransaction {
                db.clearAllTables()
                packages.forEach { db.packageDao().insertPackage(it) }
                customers.forEach { db.customerDao().insertCustomer(it) }
                bills.forEach { db.billDao().insertBill(it) }
                payments.forEach { db.paymentDao().insertPayment(it) }
                expenses.forEach { db.expenseDao().insertExpense(it) }
                db.settingsDao().insertOrUpdate(updatedSettings)
            }

            AutoBackupManager.scheduleDebouncedBackup(context, delayMs = 500L)

            ImportResult(
                success = true,
                customerCount = customers.size,
                packageCount = packages.size,
                billCount = bills.size,
                paymentCount = payments.size,
                expenseCount = expenses.size
            )
        } catch (e: Exception) {
            e.printStackTrace()
            ImportResult(
                success = false,
                errorMessage = e.localizedMessage ?: "Invalid legacy backup format"
            )
        }
    }
}
