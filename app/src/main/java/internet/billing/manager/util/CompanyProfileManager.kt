package internet.billing.manager.util

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import internet.billing.manager.MainActivity
import internet.billing.manager.data.local.AppDatabase
import org.json.JSONArray
import org.json.JSONObject

data class CompanyProfile(
    val id: String,
    val name: String,
    val dbName: String
)

object CompanyProfileManager {
    private const val PREFS_NAME = "ibm_company_profiles_prefs"
    private const val KEY_PROFILES = "company_profiles_json"
    private const val KEY_ACTIVE_ID = "active_company_id"
    const val DEFAULT_ID = "default"
    const val DEFAULT_DB_NAME = "internet_billing_manager.db"

    var profiles by mutableStateOf<List<CompanyProfile>>(
        listOf(CompanyProfile(DEFAULT_ID, "Company 1", DEFAULT_DB_NAME))
    )
        private set

    var activeCompanyId by mutableStateOf(DEFAULT_ID)
        private set

    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_PROFILES, null)
        val loaded = mutableListOf<CompanyProfile>()
        if (!jsonStr.isNullOrBlank()) {
            try {
                val arr = JSONArray(jsonStr)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id", "").trim()
                    val name = obj.optString("name", "").trim()
                    val dbName = obj.optString("dbName", "").trim()
                    if (id.isNotEmpty() && dbName.isNotEmpty()) {
                        loaded.add(CompanyProfile(id, name.ifBlank { "Company" }, dbName))
                    }
                }
            } catch (_: Exception) {}
        }
        if (loaded.none { it.id == DEFAULT_ID }) {
            loaded.add(0, CompanyProfile(DEFAULT_ID, "Company 1", DEFAULT_DB_NAME))
        }
        profiles = loaded
        val savedActive = prefs.getString(KEY_ACTIVE_ID, DEFAULT_ID) ?: DEFAULT_ID
        activeCompanyId = if (loaded.any { it.id == savedActive }) savedActive else DEFAULT_ID
        saveProfiles(context)
        initialized = true
    }

    private fun saveProfiles(context: Context) {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("dbName", p.dbName)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROFILES, arr.toString())
            .putString(KEY_ACTIVE_ID, activeCompanyId)
            .apply()
    }

    fun getActiveProfile(): CompanyProfile {
        return profiles.firstOrNull { it.id == activeCompanyId }
            ?: profiles.firstOrNull()
            ?: CompanyProfile(DEFAULT_ID, "Company 1", DEFAULT_DB_NAME)
    }

    fun getActiveDbName(): String {
        return getActiveProfile().dbName
    }

    fun getBackupFilenameForProfile(profile: CompanyProfile): String {
        return if (profile.id == DEFAULT_ID) "IBM_AutoBackup.db" else "IBM_AutoBackup_${profile.id}.db"
    }

    fun getBackupPrefsSuffixForProfile(profile: CompanyProfile): String {
        return if (profile.id == DEFAULT_ID) "" else "_${profile.id}"
    }

    fun getActiveBackupFilename(): String {
        return getBackupFilenameForProfile(getActiveProfile())
    }

    fun getBackupPrefsSuffix(): String {
        return getBackupPrefsSuffixForProfile(getActiveProfile())
    }

    fun addCompany(context: Context, name: String): CompanyProfile {
        initialize(context)
        val cleanName = name.trim().ifBlank { "Company ${profiles.size + 1}" }
        var index = profiles.size + 1
        val existingIds = profiles.map { it.id }.toSet()
        while ("c$index" in existingIds) {
            index++
        }
        val newId = "c$index"
        val newProfile = CompanyProfile(
            id = newId,
            name = cleanName,
            dbName = "internet_billing_manager_${newId}.db"
        )
        profiles = profiles + newProfile
        saveProfiles(context)
        return newProfile
    }

    fun renameCompany(context: Context, id: String, newName: String) {
        initialize(context)
        val cleanName = newName.trim()
        if (cleanName.isBlank()) return
        profiles = profiles.map { if (it.id == id) it.copy(name = cleanName) else it }
        saveProfiles(context)
    }

    fun deleteCompany(context: Context, id: String): Boolean {
        initialize(context)
        if (id == DEFAULT_ID) return false
        val target = profiles.firstOrNull { it.id == id } ?: return false
        if (activeCompanyId == id) {
            activeCompanyId = DEFAULT_ID
            AppDatabase.resetDatabase()
        }
        try {
            context.getDatabasePath(target.dbName).delete()
            context.getDatabasePath("${target.dbName}-wal").delete()
            context.getDatabasePath("${target.dbName}-shm").delete()
        } catch (_: Exception) {}
        profiles = profiles.filterNot { it.id == id }
        saveProfiles(context)
        return true
    }

    fun switchCompany(context: Context, id: String, restartApp: Boolean = true) {
        initialize(context)
        if (profiles.none { it.id == id }) return
        if (activeCompanyId == id) return
        activeCompanyId = id
        saveProfiles(context)
        AppDatabase.resetDatabase()
        if (restartApp) {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtra("skip_splash", true)
            }
            context.startActivity(intent)
        }
    }
}
