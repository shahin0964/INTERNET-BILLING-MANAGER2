package internet.billing.manager

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import internet.billing.manager.ui.components.AppUpdateDialog
import internet.billing.manager.ui.localization.LanguageManager
import internet.billing.manager.ui.screens.AnimatedSplashScreen
import internet.billing.manager.ui.screens.MainScreen
import internet.billing.manager.ui.theme.AccentCyan
import internet.billing.manager.ui.theme.BgCard
import internet.billing.manager.ui.theme.BgDark
import internet.billing.manager.ui.theme.InternetBillingTheme
import internet.billing.manager.ui.theme.TextMuted
import internet.billing.manager.ui.theme.TextPrimary
import internet.billing.manager.ui.theme.TextSecondary
import internet.billing.manager.ui.theme.ThemeManager
import internet.billing.manager.ui.viewmodel.BillingViewModel
import internet.billing.manager.ui.viewmodel.BillingViewModelFactory
import internet.billing.manager.util.AppUpdateManager
import internet.billing.manager.util.AutoBackupManager
import internet.billing.manager.util.UpdateCheckState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val billingViewModel: BillingViewModel by viewModels {
        BillingViewModelFactory((application as InternetBillingApp).repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.initialize(this)
        enableEdgeToEdge()
        val skipSplash = intent.getBooleanExtra("skip_splash", false)
        setContent {
            InternetBillingTheme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val isBangla = LanguageManager.isBengali()
                val prefs = remember {
                    context.getSharedPreferences("ibm_startup_prefs", Context.MODE_PRIVATE)
                }

                var showSplash by remember { mutableStateOf(!skipSplash) }
                var showStoragePopup by remember {
                    mutableStateOf(
                        !AutoBackupManager.hasFullStoragePermission(context) &&
                            !prefs.getBoolean("storage_prompt_dismissed", false)
                    )
                }

                val legacyStorageLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    if (AutoBackupManager.hasFullStoragePermission(context)) {
                        showStoragePopup = false
                        CoroutineScope(Dispatchers.IO).launch {
                            AutoBackupManager.ensurePublicBackupFolderExists()
                            AutoBackupManager.performBackup(context.applicationContext)
                        }
                    }
                }

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { }

                var showAutoUpdatePopup by remember { mutableStateOf(false) }
                var lastPromptedVersionTag by remember { mutableStateOf("") }
                var lastUpdateCheckMillis by remember { mutableLongStateOf(0L) }

                LaunchedEffect(showSplash, showStoragePopup) {
                    if (!showSplash && !showStoragePopup && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted && !prefs.getBoolean("notif_prompt_asked", false)) {
                            prefs.edit().putBoolean("notif_prompt_asked", true).apply()
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                // Auto-check for GitHub updates on every app launch
                LaunchedEffect(showSplash) {
                    if (!showSplash) {
                        lastUpdateCheckMillis = System.currentTimeMillis()
                        AppUpdateManager.checkForUpdates(context)
                    }
                }

                val currentUpdateState = AppUpdateManager.checkState
                LaunchedEffect(currentUpdateState, showSplash, showStoragePopup) {
                    if (!showSplash && !showStoragePopup &&
                        currentUpdateState is UpdateCheckState.Success &&
                        currentUpdateState.release.isUpdateAvailable &&
                        currentUpdateState.release.tagName != lastPromptedVersionTag
                    ) {
                        lastPromptedVersionTag = currentUpdateState.release.tagName
                        showAutoUpdatePopup = true
                    }
                }

                // Re-check permission & updates when returning from background or Settings
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            if (AutoBackupManager.hasFullStoragePermission(context)) {
                                val wasShowingPopup = showStoragePopup
                                showStoragePopup = false
                                CoroutineScope(Dispatchers.IO).launch {
                                    AutoBackupManager.ensurePublicBackupFolderExists()
                                    if (wasShowingPopup) {
                                        AutoBackupManager.performBackup(context.applicationContext)
                                    }
                                }
                            }
                            val now = System.currentTimeMillis()
                            if (!showSplash &&
                                !AppUpdateManager.isDownloading &&
                                AppUpdateManager.checkState !is UpdateCheckState.Checking &&
                                (now - lastUpdateCheckMillis) > 15_000L
                            ) {
                                lastUpdateCheckMillis = now
                                CoroutineScope(Dispatchers.Main).launch {
                                    AppUpdateManager.checkForUpdates(context)
                                }
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                Crossfade(
                    targetState = showSplash,
                    animationSpec = tween(durationMillis = 400),
                    label = "SplashCrossfade"
                ) { isSplash ->
                    if (isSplash) {
                        AnimatedSplashScreen(
                            onAnimationFinished = { showSplash = false }
                        )
                    } else {
                        MainScreen(viewModel = billingViewModel)

                        if (showStoragePopup) {
                            AlertDialog(
                                onDismissRequest = {
                                    prefs.edit().putBoolean("storage_prompt_dismissed", true).apply()
                                    showStoragePopup = false
                                },
                                title = {
                                    Text(
                                        text = if (isBangla) "অটো-ব্যাকআপ ফাইল অ্যাক্সেস" else "Auto-Backup File Access",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 17.sp
                                    )
                                },
                                text = {
                                    Text(
                                        text = if (isBangla) {
                                            "আপনার ডাটা নিরাপদে রাখতে ফোনের Download/IBM_BACKUP ফোল্ডারে অটো-ব্যাকআপ সেভ হবে। এজন্য অনুগ্রহ করে ফাইল অ্যাক্সেসের অনুমতি দিন।"
                                        } else {
                                            "To keep your data safe, automatic daily backups are saved to Download/IBM_BACKUP. Please grant file access permission."
                                        },
                                        color = TextSecondary,
                                        fontSize = 13.5.sp
                                    )
                                },
                                confirmButton = {
                                    Button(
                                        onClick = {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                try {
                                                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                                        data = Uri.parse("package:${context.packageName}")
                                                    }
                                                    context.startActivity(intent)
                                                } catch (_: Exception) {
                                                    val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                                    context.startActivity(intent)
                                                }
                                            } else {
                                                legacyStorageLauncher.launch(
                                                    arrayOf(
                                                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                                        Manifest.permission.READ_EXTERNAL_STORAGE
                                                    )
                                                )
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                                    ) {
                                        Text(
                                            text = if (isBangla) "অনুমতি দিন" else "Allow Access",
                                            color = BgDark,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = {
                                            prefs.edit().putBoolean("storage_prompt_dismissed", true).apply()
                                            showStoragePopup = false
                                        }
                                    ) {
                                        Text(
                                            text = if (isBangla) "পরে" else "Later",
                                            color = TextMuted
                                        )
                                    }
                                },
                                containerColor = BgCard
                            )
                        }

                        if (showAutoUpdatePopup && !showStoragePopup) {
                            AppUpdateDialog(
                                onDismiss = { showAutoUpdatePopup = false }
                            )
                        }
                    }
                }
            }
        }
    }
}
