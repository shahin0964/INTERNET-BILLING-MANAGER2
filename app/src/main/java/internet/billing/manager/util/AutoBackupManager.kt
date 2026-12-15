package internet.billing.manager.util

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import internet.billing.manager.InternetBillingApp
import internet.billing.manager.MainActivity
import internet.billing.manager.R
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

object AutoBackupManager {
    private const val PREFS_NAME = "auto_backup_preferences"
    private const val KEY_LAST_BACKUP_TIME = "last_backup_time"
    private const val KEY_LAST_BACKUP_SIZE = "last_backup_size"
    private const val KEY_LAST_BACKUP_PATH = "last_backup_path"
    private const val KEY_LAST_CUSTOMERS_COUNT = "last_cust_count"
    private const val KEY_LAST_BILLS_COUNT = "last_bills_count"
    private const val KEY_LAST_PAYMENTS_COUNT = "last_pay_count"
    private const val KEY_LAST_DRIVE_BACKUP_TIME = "last_drive_backup_time"
    private const val KEY_LAST_DRIVE_BACKUP_SIZE = "last_drive_backup_size"
    private const val ALARM_REQUEST_CODE = 9922
    private val BACKUP_FILENAME: String
        get() = CompanyProfileManager.getActiveBackupFilename()
    private val ACTIVE_DB_NAME: String
        get() = CompanyProfileManager.getActiveDbName()
    private fun getBackupPrefs(context: Context) = context.getSharedPreferences(
        PREFS_NAME + CompanyProfileManager.getBackupPrefsSuffix(),
        Context.MODE_PRIVATE
    )

    private val backupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var debounceJob: Job? = null

    data class BackupInfo(
        val exists: Boolean,
        val timestampMillis: Long,
        val formattedDate: String,
        val sizeBytes: Long,
        val formattedSize: String,
        val filePath: String,
        val customerCount: Int,
        val billCount: Int,
        val paymentCount: Int
    )

    data class DriveBackupInfo(
        val exists: Boolean,
        val timestampMillis: Long,
        val formattedDate: String,
        val sizeBytes: Long,
        val formattedSize: String
    )

    data class BackupValidationResult(
        val isValid: Boolean,
        val customerCount: Int = 0,
        val billCount: Int = 0,
        val paymentCount: Int = 0,
        val errorMessage: String? = null,
        val tempFile: File? = null
    )

    private const val PUBLIC_BACKUP_FOLDER = "IBM_BACKUP"
    private const val LEGACY_PUBLIC_BACKUP_FOLDER = "IBM_Backup"

    fun hasFullStoragePermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun ensurePublicBackupFolderExists(): Boolean {
        return try {
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val backupDir = File(downloadDir, PUBLIC_BACKUP_FOLDER)
            if (!backupDir.exists()) {
                backupDir.mkdirs()
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun initialize(context: Context) {
        ensurePublicBackupFolderExists()
        scheduleDailyBackupAlarm(context)
        // Only run initial backup if never backed up AND database actually has data
        val prefs = getBackupPrefs(context)
        val lastTime = prefs.getLong(KEY_LAST_BACKUP_TIME, 0L)
        if (lastTime == 0L || System.currentTimeMillis() - lastTime > 24 * 60 * 60 * 1000L) {
            scheduleDebouncedBackup(context, delayMs = 3000L)
        }
    }

    /**
     * Call this whenever data is created, updated, or deleted.
     * Uses a debounce timer so batch operations (e.g., bulk billing) only write once.
     */
    fun scheduleDebouncedBackup(context: Context, delayMs: Long = 1500L) {
        debounceJob?.cancel()
        debounceJob = backupScope.launch {
            delay(delayMs)
            performBackup(context.applicationContext)
        }
    }

    @Synchronized
    fun performBackupForAllCompanies(context: Context): Int {
        CompanyProfileManager.initialize(context)
        val profiles = CompanyProfileManager.profiles
        val activeId = CompanyProfileManager.activeCompanyId
        var successCount = 0
        for (profile in profiles) {
            val ok = if (profile.id == activeId) {
                performBackup(context)
            } else {
                performBackupForInactiveProfile(context, profile)
            }
            if (ok) successCount++
        }
        return successCount
    }

    @Synchronized
    private fun performBackupForInactiveProfile(context: Context, profile: CompanyProfile): Boolean {
        return try {
            val sourceFile = context.getDatabasePath(profile.dbName)
            if (!sourceFile.exists() || sourceFile.length() == 0L) return false

            var custCount = 0
            var billCount = 0
            var payCount = 0
            try {
                SQLiteDatabase.openDatabase(sourceFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { sdb ->
                    try {
                        sdb.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
                    } catch (_: Exception) {}
                    try {
                        sdb.rawQuery("SELECT COUNT(*) FROM customers", null).use { c ->
                            if (c.moveToFirst()) custCount = c.getInt(0)
                        }
                        sdb.rawQuery("SELECT COUNT(*) FROM bill_entries WHERE customerId IN (SELECT id FROM customers)", null).use { c ->
                            if (c.moveToFirst()) billCount = c.getInt(0)
                        }
                        sdb.rawQuery("SELECT COUNT(*) FROM payments", null).use { c ->
                            if (c.moveToFirst()) payCount = c.getInt(0)
                        }
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}

            val backupFileName = CompanyProfileManager.getBackupFilenameForProfile(profile)
            var anySaved = false
            var bestFileSize = 0L

            try {
                val publicSaved = saveToPublicDownloadsWithName(context, sourceFile, backupFileName)
                if (publicSaved != null && publicSaved.exists() && publicSaved.length() > 0L) {
                    anySaved = true
                    bestFileSize = publicSaved.length()
                }
            } catch (_: Exception) {}

            try {
                val extDir = context.getExternalFilesDir("backup")
                if (extDir != null) {
                    if (!extDir.exists()) extDir.mkdirs()
                    val extTarget = File(extDir, backupFileName)
                    copyFileAtomically(sourceFile, extTarget)
                    if (extTarget.exists() && extTarget.length() > 0L) {
                        anySaved = true
                        if (bestFileSize == 0L) bestFileSize = extTarget.length()
                    }
                }
            } catch (_: Exception) {}

            try {
                val internalDir = File(context.filesDir, "backup")
                if (!internalDir.exists()) internalDir.mkdirs()
                val internalTarget = File(internalDir, backupFileName)
                copyFileAtomically(sourceFile, internalTarget)
                if (internalTarget.exists() && internalTarget.length() > 0L) {
                    anySaved = true
                    if (bestFileSize == 0L) bestFileSize = internalTarget.length()
                }
            } catch (_: Exception) {}

            if (anySaved) {
                val prefs = context.getSharedPreferences(
                    PREFS_NAME + CompanyProfileManager.getBackupPrefsSuffixForProfile(profile),
                    Context.MODE_PRIVATE
                )
                prefs.edit()
                    .putLong(KEY_LAST_BACKUP_TIME, System.currentTimeMillis())
                    .putLong(KEY_LAST_BACKUP_SIZE, if (bestFileSize > 0L) bestFileSize else sourceFile.length())
                    .putString(KEY_LAST_BACKUP_PATH, "Download/$PUBLIC_BACKUP_FOLDER/$backupFileName")
                    .putInt(KEY_LAST_CUSTOMERS_COUNT, custCount)
                    .putInt(KEY_LAST_BILLS_COUNT, billCount)
                    .putInt(KEY_LAST_PAYMENTS_COUNT, payCount)
                    .apply()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getBestAvailableBackupFileForProfile(context: Context, profile: CompanyProfile): File? {
        if (profile.id == CompanyProfileManager.activeCompanyId) {
            return prepareFreshBackupFile(context)
        }
        val backupFileName = CompanyProfileManager.getBackupFilenameForProfile(profile)
        try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val primaryFile = File(downloadsDir, "$PUBLIC_BACKUP_FOLDER/$backupFileName")
            if (primaryFile.exists() && primaryFile.canRead() && primaryFile.length() > 0L) return primaryFile
        } catch (_: Exception) {}
        try {
            val extDir = context.getExternalFilesDir("backup")
            if (extDir != null) {
                val extFile = File(extDir, backupFileName)
                if (extFile.exists() && extFile.canRead() && extFile.length() > 0L) return extFile
            }
        } catch (_: Exception) {}
        try {
            val fallbackFile = File(context.filesDir, "backup/$backupFileName")
            if (fallbackFile.exists() && fallbackFile.canRead() && fallbackFile.length() > 0L) return fallbackFile
        } catch (_: Exception) {}
        return null
    }

    /**
     * Performs a full atomic backup of the entire app data across 3 tiers:
     * Tier 1: Public Download/IBM_Backup/IBM_AutoBackup.db (via MediaStore on Android 10-17 + direct File on Android 8-9/granted)
     * Tier 2: App-specific external storage (Android/data/.../files/backup/IBM_AutoBackup.db)
     * Tier 3: Internal app storage (filesDir/backup/IBM_AutoBackup.db)
     */
    @Synchronized
    fun performBackup(context: Context, forceOverwrite: Boolean = false): Boolean {
        return try {
            val app = context.applicationContext as InternetBillingApp
            val db = app.database

            // 1. Flush SQLite WAL to disk so main database file is 100% up-to-date
            try {
                val cursor = db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)")
                cursor.moveToFirst()
                cursor.close()
            } catch (_: Exception) {}

            // 2. Embed SharedPreferences into an SQLite table inside the database
            try {
                val sdb = db.openHelper.writableDatabase
                sdb.execSQL("CREATE TABLE IF NOT EXISTS app_preferences_backup (key_name TEXT PRIMARY KEY, value_json TEXT)")
                val prefsJson = JSONObject().apply {
                    put("auto_sms", getPrefsAsJson(context, "ibm_auto_sms_prefs"))
                    put("app_theme", getPrefsAsJson(context, "ibm_theme_prefs"))
                    put("language", getPrefsAsJson(context, "ibm_language_prefs"))
                    put("network_tools", getPrefsAsJson(context, "network_tools_prefs"))
                    put("auto_billing", getPrefsAsJson(context, "auto_billing_preferences"))
                    put("receipt_customization", getPrefsAsJson(context, "ibm_receipt_customization_prefs"))
                }
                sdb.execSQL(
                    "INSERT OR REPLACE INTO app_preferences_backup (key_name, value_json) VALUES ('all_preferences', ?)",
                    arrayOf(prefsJson.toString())
                )
                val c2 = sdb.query("PRAGMA wal_checkpoint(FULL)")
                c2.moveToFirst()
                c2.close()
            } catch (_: Exception) {}

            // Count current records for summary
            var custCount = 0
            var billCount = 0
            var payCount = 0
            try {
                val sdb = db.openHelper.readableDatabase
                val cCust = sdb.query("SELECT COUNT(*) FROM customers")
                if (cCust.moveToFirst()) custCount = cCust.getInt(0)
                cCust.close()

                val cBill = sdb.query("SELECT COUNT(*) FROM bill_entries WHERE customerId IN (SELECT id FROM customers)")
                if (cBill.moveToFirst()) billCount = cBill.getInt(0)
                cBill.close()

                val cPay = sdb.query("SELECT COUNT(*) FROM payments")
                if (cPay.moveToFirst()) payCount = cPay.getInt(0)
                cPay.close()
            } catch (_: Exception) {}

            // 3. Source DB file
            val sourceFile = context.getDatabasePath(ACTIVE_DB_NAME)
            if (!sourceFile.exists()) return false

            // Safety Guard: Never automatically overwrite an existing populated backup with an empty 0-record DB
            if (!forceOverwrite && custCount == 0 && billCount == 0 && payCount == 0) {
                val existingBackup = getBestAvailableBackupFile(context)
                if (existingBackup != null && existingBackup.exists() && existingBackup.length() > 0L) {
                    val existingCheck = validateBackupUri(context, Uri.fromFile(existingBackup))
                    existingCheck.tempFile?.delete()
                    if (existingCheck.isValid && (existingCheck.customerCount > 0 || existingCheck.billCount > 0 || existingCheck.paymentCount > 0)) {
                        return false
                    }
                }
            }

            var anySaved = false
            var bestFileSize = 0L

            // Tier 1: Public Download folder (MediaStore on Android 10-17 + Direct File where permitted)
            try {
                val publicSaved = saveToPublicDownloads(context, sourceFile)
                if (publicSaved != null && publicSaved.exists() && publicSaved.length() > 0L) {
                    anySaved = true
                    bestFileSize = publicSaved.length()
                }
            } catch (_: Exception) {}

            // Tier 2: App-specific External Storage (Always writable without permissions across Android 8-17)
            try {
                val extDir = context.getExternalFilesDir("backup")
                if (extDir != null) {
                    if (!extDir.exists()) extDir.mkdirs()
                    val extTarget = File(extDir, BACKUP_FILENAME)
                    copyFileAtomically(sourceFile, extTarget)
                    if (extTarget.exists() && extTarget.length() > 0L) {
                        anySaved = true
                        if (bestFileSize == 0L) bestFileSize = extTarget.length()
                    }
                }
            } catch (_: Exception) {}

            // Tier 3: Internal Fallback: context.filesDir/backup/IBM_AutoBackup.db
            try {
                val internalDir = File(context.filesDir, "backup")
                if (!internalDir.exists()) internalDir.mkdirs()
                val internalTarget = File(internalDir, BACKUP_FILENAME)
                copyFileAtomically(sourceFile, internalTarget)
                if (internalTarget.exists() && internalTarget.length() > 0L) {
                    anySaved = true
                    if (bestFileSize == 0L) bestFileSize = internalTarget.length()
                }
            } catch (_: Exception) {}

            if (anySaved) {
                val prefs = getBackupPrefs(context)
                prefs.edit()
                    .putLong(KEY_LAST_BACKUP_TIME, System.currentTimeMillis())
                    .putLong(KEY_LAST_BACKUP_SIZE, if (bestFileSize > 0L) bestFileSize else sourceFile.length())
                    .putString(KEY_LAST_BACKUP_PATH, "Download/$PUBLIC_BACKUP_FOLDER/$BACKUP_FILENAME")
                    .putInt(KEY_LAST_CUSTOMERS_COUNT, custCount)
                    .putInt(KEY_LAST_BILLS_COUNT, billCount)
                    .putInt(KEY_LAST_PAYMENTS_COUNT, payCount)
                    .apply()
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Restores full app database from the best available local backup file across all storage tiers.
     */
    @Synchronized
    fun restoreBackup(context: Context): Boolean {
        return try {
            val backupFile = getBestAvailableBackupFile(context)
            if (backupFile == null || !backupFile.exists() || backupFile.length() == 0L) return false

            val currentDb = context.getDatabasePath(ACTIVE_DB_NAME)
            val walDb = context.getDatabasePath("$ACTIVE_DB_NAME-wal")
            val shmDb = context.getDatabasePath("$ACTIVE_DB_NAME-shm")

            // Reset & Close DB
            try {
                internet.billing.manager.data.local.AppDatabase.resetDatabase()
            } catch (_: Exception) {}

            // Overwrite main DB file
            copyFileAtomically(backupFile, currentDb)
            if (walDb.exists()) walDb.delete()
            if (shmDb.exists()) shmDb.delete()

            // Restore preferences if stored in DB
            try {
                val db = (context.applicationContext as InternetBillingApp).database
                val sdb = db.openHelper.readableDatabase
                val cursor = sdb.query("SELECT value_json FROM app_preferences_backup WHERE key_name = 'all_preferences'")
                if (cursor.moveToFirst()) {
                    val jsonStr = cursor.getString(0)
                    restorePrefsFromJson(context, jsonStr)
                }
                cursor.close()
            } catch (_: Exception) {}

            // Sync all tiers with the restored data
            performBackup(context)

            true
        } catch (_: Exception) {
            false
        }
    }

    fun getBackupInfo(context: Context): BackupInfo {
        val backupFile = getBestAvailableBackupFile(context)
        val prefs = getBackupPrefs(context)

        val timestamp = if (backupFile != null && backupFile.exists()) backupFile.lastModified() else prefs.getLong(KEY_LAST_BACKUP_TIME, 0L)
        val size = if (backupFile != null && backupFile.exists()) backupFile.length() else prefs.getLong(KEY_LAST_BACKUP_SIZE, 0L)

        val formattedDate = if (timestamp > 0L) {
            val fmt = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
            fmt.format(Date(timestamp))
        } else {
            "Never"
        }

        val formattedSize = formatBytes(size)
        val path = if (size > 0L) "Download/$PUBLIC_BACKUP_FOLDER/$BACKUP_FILENAME" else "Not generated yet"

        var custCount = prefs.getInt(KEY_LAST_CUSTOMERS_COUNT, 0)
        var billCount = prefs.getInt(KEY_LAST_BILLS_COUNT, 0)
        var payCount = prefs.getInt(KEY_LAST_PAYMENTS_COUNT, 0)

        // If prefs has 0 (e.g. fresh install) but a backup file exists on disk, read its actual counts
        if (custCount == 0 && billCount == 0 && payCount == 0 && backupFile != null && backupFile.exists() && backupFile.length() > 0L) {
            val check = validateBackupUri(context, Uri.fromFile(backupFile))
            check.tempFile?.delete()
            if (check.isValid) {
                custCount = check.customerCount
                billCount = check.billCount
                payCount = check.paymentCount
            }
        }

        return BackupInfo(
            exists = (backupFile != null && backupFile.exists() && backupFile.length() > 0L) || size > 0L,
            timestampMillis = timestamp,
            formattedDate = formattedDate,
            sizeBytes = size,
            formattedSize = formattedSize,
            filePath = path,
            customerCount = custCount,
            billCount = billCount,
            paymentCount = payCount
        )
    }

    fun shareBackup(context: Context): Boolean {
        return try {
            val backupFile = getBestAvailableBackupFile(context) ?: return false
            if (!backupFile.exists() || backupFile.length() == 0L) return false

            // Ensure file is in cacheDir under a configured FileProvider path
            val shareDir = File(context.cacheDir, "shared_backup")
            if (!shareDir.exists()) shareDir.mkdirs()
            val shareFile = File(shareDir, BACKUP_FILENAME)
            copyFileAtomically(backupFile, shareFile)

            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                shareFile
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "IBM Full App Backup")
                putExtra(Intent.EXTRA_TEXT, "Internet Billing Manager Full Database Backup ($BACKUP_FILENAME)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val chooser = Intent.createChooser(shareIntent, "Share Backup File").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getDriveBackupInfo(context: Context): DriveBackupInfo {
        val prefs = getBackupPrefs(context)
        val timestamp = prefs.getLong(KEY_LAST_DRIVE_BACKUP_TIME, 0L)
        val size = prefs.getLong(KEY_LAST_DRIVE_BACKUP_SIZE, 0L)

        val formattedDate = if (timestamp > 0L) {
            val fmt = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
            fmt.format(Date(timestamp))
        } else {
            "Never"
        }

        val formattedSize = formatBytes(size)
        return DriveBackupInfo(
            exists = timestamp > 0L,
            timestampMillis = timestamp,
            formattedDate = formattedDate,
            sizeBytes = size,
            formattedSize = formattedSize
        )
    }

    /**
     * Prepares a 100% up-to-date backup snapshot by forcing a WAL checkpoint,
     * writing app preferences into the DB, and copying it to a file.
     * Also keeps the 24/7 local auto-backup file in sync.
     */
    @Synchronized
    fun prepareFreshBackupFile(context: Context): File? {
        performBackup(context)
        return getBestAvailableBackupFile(context)
    }

    /**
     * Resolves the best available, readable backup file across all storage tiers.
     */
    fun getBestAvailableBackupFile(context: Context): File? {
        // 1. Check direct Public Download folder (IBM_BACKUP first, then legacy IBM_Backup)
        try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val primaryFile = File(downloadsDir, "$PUBLIC_BACKUP_FOLDER/$BACKUP_FILENAME")
            if (primaryFile.exists() && primaryFile.canRead() && primaryFile.length() > 0L) {
                return primaryFile
            }
            val legacyFile = File(downloadsDir, "$LEGACY_PUBLIC_BACKUP_FOLDER/$BACKUP_FILENAME")
            if (legacyFile.exists() && legacyFile.canRead() && legacyFile.length() > 0L) {
                return legacyFile
            }
        } catch (_: Exception) {}

        // 2. Check App-Specific External Storage (guaranteed accessible across Android 8-17)
        try {
            val extDir = context.getExternalFilesDir("backup")
            if (extDir != null) {
                val extFile = File(extDir, BACKUP_FILENAME)
                if (extFile.exists() && extFile.canRead() && extFile.length() > 0L) {
                    return extFile
                }
            }
        } catch (_: Exception) {}

        // 3. Check MediaStore.Downloads (for Android 10-17 when direct File path is restricted)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val cacheCopy = File(context.cacheDir, "mediastore_backup_cache.db")
                if (readFromMediaStoreDownloads(context, cacheCopy)) {
                    return cacheCopy
                }
            } catch (_: Exception) {}
        }

        // 4. Check Internal App Storage
        try {
            val fallbackFile = File(context.filesDir, "backup/$BACKUP_FILENAME")
            if (fallbackFile.exists() && fallbackFile.canRead() && fallbackFile.length() > 0L) {
                return fallbackFile
            }
        } catch (_: Exception) {}

        return null
    }

    /**
     * Saves a single overwritten copy of the database to public Downloads/IBM_BACKUP/<BACKUP_FILENAME>
     * using direct File write (when permitted) or MediaStore.Downloads on Android 10+.
     */
    private fun saveToPublicDownloads(context: Context, sourceFile: File): File? {
        return saveToPublicDownloadsWithName(context, sourceFile, BACKUP_FILENAME)
    }

    private fun saveToPublicDownloadsWithName(context: Context, sourceFile: File, targetFileName: String): File? {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val backupDir = File(downloadDir, PUBLIC_BACKUP_FOLDER)
        var fileSucceeded = false
        val targetFile = File(backupDir, targetFileName)

        // Attempt direct File write if accessible (Android 8-9 or if MANAGE_EXTERNAL_STORAGE is granted)
        try {
            if (!backupDir.exists()) {
                backupDir.mkdirs()
            }
            if (backupDir.exists()) {
                copyFileAtomically(sourceFile, targetFile)
                if (targetFile.exists() && targetFile.length() > 0L) {
                    fileSucceeded = true
                }
            }
        } catch (_: Exception) {}

        // Only fall back to MediaStore.Downloads if direct File write was not permitted,
        // so we never create duplicate (1) files in the same folder.
        if (!fileSucceeded && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                writeToMediaStoreDownloads(context, sourceFile, targetFileName)
            } catch (_: Exception) {}
        }

        return if (fileSucceeded) targetFile else null
    }

    /**
     * Writes database bytes to MediaStore.Downloads on Android 10+ without requiring any permissions.
     */
    private fun writeToMediaStoreDownloads(
        context: Context,
        sourceFile: File,
        targetFileName: String = BACKUP_FILENAME
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_BACKUP_FOLDER"

        // Search for existing file in MediaStore
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val selectionArgs = arrayOf(targetFileName, "$relativePath/", relativePath)

        var existingUri: Uri? = null
        try {
            resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    existingUri = ContentUris.withAppendedId(collection, id)
                }
            }
        } catch (_: Exception) {}

        if (existingUri != null) {
            try {
                resolver.openOutputStream(existingUri!!, "rwt")?.use { outStream ->
                    FileInputStream(sourceFile).use { inStream ->
                        inStream.copyTo(outStream)
                    }
                    outStream.flush()
                    return existingUri
                }
            } catch (_: Exception) {
                // If existing entry cannot be written in place, delete and re-insert
                try {
                    resolver.delete(existingUri!!, null, null)
                } catch (_: Exception) {}
            }
        }

        // Insert new entry into MediaStore
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, targetFileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val newUri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(newUri)?.use { outStream ->
                FileInputStream(sourceFile).use { inStream ->
                    inStream.copyTo(outStream)
                }
                outStream.flush()
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(newUri, values, null, null)
            newUri
        } catch (e: Exception) {
            try { resolver.delete(newUri, null, null) } catch (_: Exception) {}
            null
        }
    }

    /**
     * Reads database bytes from MediaStore.Downloads into destinationFile.
     */
    fun readFromMediaStoreDownloads(context: Context, destinationFile: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_BACKUP_FOLDER"

        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val selectionArgs = arrayOf(BACKUP_FILENAME, "$relativePath/", relativePath)

        var uri: Uri? = null
        try {
            resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    uri = ContentUris.withAppendedId(collection, id)
                }
            }
        } catch (_: Exception) {}

        if (uri == null) return false

        return try {
            resolver.openInputStream(uri!!)?.use { inStream ->
                FileOutputStream(destinationFile).use { outStream ->
                    inStream.copyTo(outStream)
                    outStream.flush()
                }
            }
            destinationFile.exists() && destinationFile.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Saves the current database backup directly into a destination URI provided by SAF (e.g. Google Drive).
     */
    fun saveBackupToUri(context: Context, destinationUri: Uri): Boolean {
        return try {
            val backupFile = prepareFreshBackupFile(context) ?: return false
            context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                FileInputStream(backupFile).use { input ->
                    input.copyTo(output)
                }
                output.flush()
            } ?: return false

            val prefs = getBackupPrefs(context)
            prefs.edit()
                .putLong(KEY_LAST_DRIVE_BACKUP_TIME, System.currentTimeMillis())
                .putLong(KEY_LAST_DRIVE_BACKUP_SIZE, backupFile.length())
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Direct upload trigger targeting the official Google Drive Android app.
     */
    fun openGoogleDriveDirectUpload(context: Context): Boolean {
        return try {
            val backupFile = prepareFreshBackupFile(context) ?: return false
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                backupFile
            )

            val driveIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "IBM Cloud Backup ($BACKUP_FILENAME)")
                putExtra(Intent.EXTRA_TEXT, "Internet Billing Manager Full Database Backup ($BACKUP_FILENAME)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                setPackage("com.google.android.apps.docs")
            }

            val resolveInfos = context.packageManager.queryIntentActivities(driveIntent, 0)
            val launchIntent = if (resolveInfos.isNotEmpty()) {
                driveIntent.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            } else {
                val genericIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "IBM Cloud Backup ($BACKUP_FILENAME)")
                    putExtra(Intent.EXTRA_TEXT, "Internet Billing Manager Full Database Backup ($BACKUP_FILENAME)")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                Intent.createChooser(genericIntent, "Save to Google Drive").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            context.startActivity(launchIntent)

            val prefs = getBackupPrefs(context)
            prefs.edit()
                .putLong(KEY_LAST_DRIVE_BACKUP_TIME, System.currentTimeMillis())
                .putLong(KEY_LAST_DRIVE_BACKUP_SIZE, backupFile.length())
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Validates a backup file from a selected content Uri (Google Drive or file picker),
     * verifying SQLite integrity and table presence (customers, bill_entries).
     */
    fun validateBackupUri(context: Context, sourceUri: Uri): BackupValidationResult {
        return try {
            val tempDir = File(context.cacheDir, "drive_restore")
            if (!tempDir.exists()) tempDir.mkdirs()
            val tempFile = File(tempDir, "temp_restore_${System.currentTimeMillis()}.db")

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return BackupValidationResult(isValid = false, errorMessage = "Cannot open selected file stream")

            if (!tempFile.exists() || tempFile.length() < 100L) {
                tempFile.delete()
                return BackupValidationResult(isValid = false, errorMessage = "Selected file is empty or corrupted")
            }

            var custCount = 0
            var billCount = 0
            var payCount = 0
            var integrityPassed = false

            val sqliteDb = android.database.sqlite.SQLiteDatabase.openDatabase(
                tempFile.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )

            try {
                val checkCursor = sqliteDb.rawQuery("PRAGMA integrity_check", null)
                if (checkCursor.moveToFirst()) {
                    val status = checkCursor.getString(0)
                    integrityPassed = status.equals("ok", ignoreCase = true)
                }
                checkCursor.close()

                if (!integrityPassed) {
                    sqliteDb.close()
                    tempFile.delete()
                    return BackupValidationResult(isValid = false, errorMessage = "SQLite integrity check failed")
                }

                val masterCursor = sqliteDb.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='customers'",
                    null
                )
                val hasCustomers = masterCursor.count > 0
                masterCursor.close()

                if (!hasCustomers) {
                    sqliteDb.close()
                    tempFile.delete()
                    return BackupValidationResult(
                        isValid = false,
                        errorMessage = "Invalid database schema: missing 'customers' table"
                    )
                }

                val cCust = sqliteDb.rawQuery("SELECT COUNT(*) FROM customers", null)
                if (cCust.moveToFirst()) custCount = cCust.getInt(0)
                cCust.close()

                val cBill = sqliteDb.rawQuery("SELECT COUNT(*) FROM bill_entries WHERE customerId IN (SELECT id FROM customers)", null)
                if (cBill.moveToFirst()) billCount = cBill.getInt(0)
                cBill.close()

                try {
                    val cPay = sqliteDb.rawQuery("SELECT COUNT(*) FROM payments", null)
                    if (cPay.moveToFirst()) payCount = cPay.getInt(0)
                    cPay.close()
                } catch (_: Exception) {}

            } finally {
                try { sqliteDb.close() } catch (_: Exception) {}
            }

            BackupValidationResult(
                isValid = true,
                customerCount = custCount,
                billCount = billCount,
                paymentCount = payCount,
                tempFile = tempFile
            )
        } catch (e: Exception) {
            BackupValidationResult(
                isValid = false,
                errorMessage = e.localizedMessage ?: "Failed to validate backup file"
            )
        }
    }

    /**
     * Atomically restores the application database from a pre-validated database file.
     * Replaces main database, resets Room connection, restores preferences,
     * and immediately updates the local 24/7 backup so local protection continues seamlessly.
     */
    @Synchronized
    fun restoreFromValidatedFile(context: Context, validatedTempFile: File): Boolean {
        return try {
            if (!validatedTempFile.exists() || validatedTempFile.length() == 0L) return false

            val currentDb = context.getDatabasePath(ACTIVE_DB_NAME)
            val walDb = context.getDatabasePath("$ACTIVE_DB_NAME-wal")
            val shmDb = context.getDatabasePath("$ACTIVE_DB_NAME-shm")

            // 1. Close active database connections
            try {
                internet.billing.manager.data.local.AppDatabase.resetDatabase()
            } catch (_: Exception) {}

            // 2. Overwrite main DB file
            copyFileAtomically(validatedTempFile, currentDb)
            if (walDb.exists()) walDb.delete()
            if (shmDb.exists()) shmDb.delete()

            // 3. Restore preferences if stored in DB
            try {
                val db = (context.applicationContext as InternetBillingApp).database
                val sdb = db.openHelper.readableDatabase
                val cursor = sdb.query("SELECT value_json FROM app_preferences_backup WHERE key_name = 'all_preferences'")
                if (cursor.moveToFirst()) {
                    val jsonStr = cursor.getString(0)
                    restorePrefsFromJson(context, jsonStr)
                }
                cursor.close()
            } catch (_: Exception) {}

            // 4. Immediately sync local 24/7 auto-backup file with the restored data
            performBackup(context)

            // 5. Delete temp file
            try {
                validatedTempFile.delete()
            } catch (_: Exception) {}

            true
        } catch (_: Exception) {
            false
        }
    }

    fun scheduleDailyBackupAlarm(context: Context) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, AutoBackupReceiver::class.java).apply {
                action = AutoBackupReceiver.ACTION_LOCAL_BACKUP_DAILY
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(context, ALARM_REQUEST_CODE, intent, flags)

            // Target 11:30 PM every day
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 30)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (before(Calendar.getInstance())) {
                    add(Calendar.DAY_OF_MONTH, 1)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        calendar.timeInMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        calendar.timeInMillis,
                        pendingIntent
                    )
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    calendar.timeInMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setExact(
                    AlarmManager.RTC_WAKEUP,
                    calendar.timeInMillis,
                    pendingIntent
                )
            }
        } catch (_: Exception) {}
    }

    private fun copyFileAtomically(source: File, destination: File) {
        val parentDir = destination.parentFile ?: return
        if (!parentDir.exists()) parentDir.mkdirs()
        val tmpFile = File(parentDir, "${destination.name}.tmp")
        FileInputStream(source).use { input ->
            FileOutputStream(tmpFile).use { output ->
                input.copyTo(output)
            }
        }
        if (destination.exists()) {
            destination.delete()
        }
        tmpFile.renameTo(destination)
    }

    private fun getPrefsAsJson(context: Context, prefName: String): JSONObject {
        val prefs = context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
        val json = JSONObject()
        prefs.all.forEach { (k, v) ->
            if (v is Set<*>) {
                val array = org.json.JSONArray()
                v.forEach { array.put(it) }
                json.put(k, array)
            } else {
                json.put(k, v)
            }
        }
        return json
    }

    private fun restorePrefsFromJson(context: Context, jsonString: String) {
        try {
            val root = JSONObject(jsonString)
            listOf(
                "auto_sms" to "ibm_auto_sms_prefs",
                "app_theme" to "ibm_theme_prefs",
                "language" to "ibm_language_prefs",
                "network_tools" to "network_tools_prefs",
                "auto_billing" to "auto_billing_preferences",
                "receipt_customization" to "ibm_receipt_customization_prefs"
            ).forEach { (jsonKey, prefName) ->
                if (root.has(jsonKey)) {
                    val subObj = root.getJSONObject(jsonKey)
                    val p = context.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit()
                    val keys = subObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = subObj.get(k)
                        when (v) {
                            is Boolean -> p.putBoolean(k, v)
                            is Int -> p.putInt(k, v)
                            is Long -> p.putLong(k, v)
                            is Double -> p.putFloat(k, v.toFloat())
                            is String -> p.putString(k, v)
                            is org.json.JSONArray -> {
                                val set = mutableSetOf<String>()
                                for (i in 0 until v.length()) {
                                    set.add(v.optString(i))
                                }
                                p.putStringSet(k, set)
                            }
                        }
                    }
                    p.apply()
                }
            }
            // Re-initialize live app states so changes take effect immediately
            internet.billing.manager.ui.theme.ThemeManager.initialize(context)
            internet.billing.manager.ui.localization.LanguageManager.initialize(context)
            AutoSmsManager.initialize(context)
        } catch (_: Exception) {}
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val kb = bytes.toDouble() / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }

    fun showBackupCompletedNotification(
        context: Context,
        localSuccessCount: Int,
        totalCompanies: Int,
        driveSuccessCount: Int = 0
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            val channelId = "ibm_auto_backup_channel"
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Auto Backup Notifications",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Daily 11:30 PM local and cloud backup notifications"
                }
                nm.createNotificationChannel(channel)
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val contentIntent = PendingIntent.getActivity(context, 4411, launchIntent, flags)

            val isBangla = try {
                internet.billing.manager.ui.localization.LanguageManager.isBengali()
            } catch (_: Exception) {
                true
            }

            val title = if (isBangla) {
                "✅ অটো-ব্যাকআপ সম্পন্ন হয়েছে"
            } else {
                "✅ Auto-Backup Completed"
            }

            val drivePart = if (driveSuccessCount > 0) {
                if (isBangla) " • Google Drive-এ $driveSuccessCount টি আপলোড" else " • $driveSuccessCount uploaded to Drive"
            } else {
                ""
            }

            val body = if (isBangla) {
                "$localSuccessCount/$totalCompanies কোম্পানির ডাটা Download/IBM_BACKUP-এ সেভ হয়েছে$drivePart"
            } else {
                "$localSuccessCount/$totalCompanies company backups saved to Download/IBM_BACKUP$drivePart"
            }

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .build()

            nm.notify(4411, notification)
        } catch (_: Exception) {}
    }
}
