package com.storiq.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.fragment.app.FragmentActivity
import android.os.SystemClock
import com.storiq.app.security.AppLock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.storiq.app.data.AppThemeMode
import com.storiq.app.data.FileCategory
import com.storiq.app.data.Formatters
import com.storiq.app.data.MediaAccess
import com.storiq.app.data.StorIQViewModel
import com.storiq.app.data.UiEvent
import com.storiq.app.ui.components.StorIQBottomNav
import com.storiq.app.ui.screens.*
import com.storiq.app.ui.theme.StorIQTheme

class MainActivity : FragmentActivity() {

  // App-lock state lives on the Activity so it survives recomposition and tracks background time.
  private var locked by mutableStateOf(false)
  private var lockError by mutableStateOf<String?>(null)
  private var appLockEnabled = false
  private var backgroundedAt = 0L

  override fun onStart() {
    super.onStart()
    if (appLockEnabled && backgroundedAt > 0 &&
      SystemClock.elapsedRealtime() - backgroundedAt > AppLock.RELOCK_AFTER_MS
    ) locked = true
  }

  override fun onStop() {
    super.onStop()
    backgroundedAt = SystemClock.elapsedRealtime()
  }

  private fun unlock() {
    if (!AppLock.canAuthenticate(this)) { locked = false; return } // screen lock removed: don't trap the user
    AppLock.authenticate(this, onSuccess = { locked = false; lockError = null }, onError = { lockError = it })
  }


  private val mediaPermissions: Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
      Manifest.permission.READ_MEDIA_IMAGES,
      Manifest.permission.READ_MEDIA_VIDEO,
      Manifest.permission.READ_MEDIA_AUDIO,
      Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
      Manifest.permission.READ_MEDIA_IMAGES,
      Manifest.permission.READ_MEDIA_VIDEO,
      Manifest.permission.READ_MEDIA_AUDIO
    )
    Build.VERSION.SDK_INT >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    appLockEnabled = runBlocking { (application as StorIQApp).settings.settings.first().appLock }
    if (savedInstanceState == null && appLockEnabled) locked = true
    setContent {
      val viewModel: StorIQViewModel = viewModel()
      val summary by viewModel.storageSummary.collectAsStateWithLifecycle()
      val files by viewModel.files.collectAsStateWithLifecycle()
      val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
      val scanProgress by viewModel.scanProgress.collectAsStateWithLifecycle()
      val isDeleting by viewModel.isDeleting.collectAsStateWithLifecycle()
      val cleanupHistory by viewModel.cleanupHistory.collectAsStateWithLifecycle()
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      val mediaAccess by viewModel.mediaAccess.collectAsStateWithLifecycle()
      val allFilesAccess by viewModel.allFilesAccess.collectAsStateWithLifecycle()
      val volumes by viewModel.volumes.collectAsStateWithLifecycle()
      val optimizable by viewModel.optimizable.collectAsStateWithLifecycle()
      val optimizeProgress by viewModel.optimizeProgress.collectAsStateWithLifecycle()
      var showDriveScreen by rememberSaveable { mutableStateOf(false) }
      var initialVideoCategory by remember { mutableStateOf(FileCategory.LARGE_VIDEO) }
      LaunchedEffect(settings.appLock) { appLockEnabled = settings.appLock }
      val toggleAppLock: (Boolean) -> Unit = { enable ->
        if (AppLock.canAuthenticate(this@MainActivity)) {
          AppLock.authenticate(
            this@MainActivity,
            title = if (enable) "Turn on app lock" else "Turn off app lock",
            subtitle = "Confirm with your screen lock",
            onSuccess = { viewModel.setAppLock(enable) }
          )
        } else if (!enable) viewModel.setAppLock(false)
      }
      var currentScreen by rememberSaveable { mutableStateOf("home") }
      var initialPhotoCategory by remember { mutableStateOf(FileCategory.DUPLICATE) }
      val goToCategory: (FileCategory) -> Unit = { cat ->
        when (cat) {
          FileCategory.LARGE_VIDEO, FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING -> {
            initialVideoCategory = cat; currentScreen = "videos"
          }
          else -> { initialPhotoCategory = cat; currentScreen = "photos" }
        }
      }

      var showScanModal by remember { mutableStateOf(false) }
      var showCleanupModal by remember { mutableStateOf(false) }
      var showHistoryScreen by rememberSaveable { mutableStateOf(false) }
      var showPremiumScreen by rememberSaveable { mutableStateOf(false) }
      var showCloudScreen by rememberSaveable { mutableStateOf(false) }
      var aiPromptQuery by remember { mutableStateOf<String?>(null) }
      var permissionAsked by rememberSaveable { mutableStateOf(false) }
      var permanentlyDenied by remember { mutableStateOf(false) }
      val snackbar = remember { SnackbarHostState() }

      val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionAsked = true
        viewModel.onPermissionsChanged()
        permanentlyDenied = viewModel.mediaAccess.value == MediaAccess.NONE &&
          !shouldShowRequestPermissionRationale(mediaPermissions.first())
      }
      val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onSystemDeleteResult(result.resultCode == Activity.RESULT_OK)
      }

      LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onPermissionsChanged() }

      LaunchedEffect(Unit) {
        viewModel.uiEvents.collect { event ->
          when (event) {
            is UiEvent.ConfirmWithSystem -> deleteLauncher.launch(IntentSenderRequest.Builder(event.sender).build())
            is UiEvent.Message -> snackbar.showSnackbar(event.text)
          }
        }
      }

      // Close the scan dialog once the scan it was opened for finishes.
      LaunchedEffect(isScanning) { if (!isScanning) showScanModal = false }

      val openAllFilesSettings: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
          runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
          }
        } else {
          permissionLauncher.launch(mediaPermissions)
        }
      }
      val openAppSettings: () -> Unit = {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
      }

      val darkTheme = when (settings.themeMode) {
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
        AppThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
      }

      StorIQTheme(darkTheme = darkTheme, colorTheme = settings.colorTheme) {
        if (locked) {
          LockScreen(error = lockError, onUnlock = { unlock() })
          return@StorIQTheme
        }

        BackHandler(enabled = currentScreen != "home" && !showHistoryScreen && !showPremiumScreen && !showCloudScreen && !showDriveScreen) {
          currentScreen = "home"
        }

        if (mediaAccess == MediaAccess.NONE) {
          PermissionScreen(
            permanentlyDenied = permanentlyDenied && permissionAsked,
            onGrant = { permissionLauncher.launch(mediaPermissions) },
            onOpenSettings = openAppSettings
          )
          return@StorIQTheme
        }

        if (showDriveScreen) {
          DriveScreen(moveToTrash = settings.moveToTrash, onBack = { showDriveScreen = false })
        } else if (showHistoryScreen) {
          CleanupHistoryScreen(
            history = cleanupHistory,
            onBack = { showHistoryScreen = false },
            onClear = { viewModel.clearHistory() }
          )
        } else if (showPremiumScreen) {
          PremiumScreen(
            isPremium = settings.isPremium,
            onUpgrade = { viewModel.upgradeToPremium() },
            onBack = { showPremiumScreen = false }
          )
        } else if (showCloudScreen) {
          CloudStorageScreen(
            volumes = volumes,
            summary = summary,
            files = files,
            onOpenCategory = { cat ->
              showCloudScreen = false
              goToCategory(cat)
            },
            onOpenDrive = { showCloudScreen = false; showDriveScreen = true },
            onBack = { showCloudScreen = false }
          )
        } else {
          Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
              StorIQBottomNav(
                currentRoute = currentScreen,
                onNavigate = { screen -> currentScreen = screen.route }
              )
            }
          ) { innerPadding ->
            Box(
              modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
            ) {
              when (currentScreen) {
                "home" -> HomeScreen(
                  summary = summary,
                  files = files,
                  isScanning = isScanning,
                  scanProgress = scanProgress,
                  mediaAccess = mediaAccess,
                  allFilesAccess = allFilesAccess,
                  onStartScan = {
                    showScanModal = true
                    viewModel.startScan()
                  },
                  onRequestFullAccess = { permissionLauncher.launch(mediaPermissions) },
                  onRequestAllFilesAccess = openAllFilesSettings,
                  onNavigateToCategory = goToCategory,
                  onNavigateToCloud = { showCloudScreen = true },
                  onNavigateToOptimize = { currentScreen = "optimize" },
                  onNavigateToDrive = { showDriveScreen = true },
                  optimizableCount = optimizable.size,
                  driveLinked = settings.driveLinked,
                  volumes = volumes,
                  onNavigateToVolume = { showCloudScreen = true },
                  onNavigateToCleanup = { showCleanupModal = true },
                  onNavigateToAi = { query ->
                    aiPromptQuery = query
                    currentScreen = "ai_curator"
                  },
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) }
                )
                "photos" -> PhotosScreen(
                  files = files,
                  initialCategory = initialPhotoCategory,
                  allFilesAccess = allFilesAccess,
                  onRequestAllFilesAccess = openAllFilesSettings,
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onSelectAll = { cat, select -> viewModel.selectAllInCategory(cat, select) },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "videos" -> VideosScreen(
                  files = files,
                  initialCategory = initialVideoCategory,
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onSelectAll = { cat, select -> viewModel.selectAllInCategory(cat, select) },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "insights" -> InsightsScreen(summary = summary, files = files)
                "optimize" -> OptimizeScreen(
                  items = optimizable,
                  settings = settings,
                  progress = optimizeProgress,
                  hasScanned = summary.hasScanned,
                  estimate = { viewModel.estimateSaving(it) },
                  onToggle = { viewModel.toggleOptimize(it) },
                  onSelectAll = { v, sel, png -> viewModel.selectOptimize(v, sel, png) },
                  onPhotoLevel = { viewModel.setPhotoLevel(it) },
                  onVideoLevel = { viewModel.setVideoLevel(it) },
                  onFormat = { viewModel.setImageFormat(it) },
                  onDeleteOriginals = { viewModel.setDeleteOriginals(it) },
                  onStart = { viewModel.startOptimize() },
                  onCancel = { viewModel.cancelOptimize() }
                )
                "ai_curator" -> AiAssistantScreen(
                  initialPrompt = aiPromptQuery,
                  storageContext = viewModel.storageContextForAi(),
                  planBreakdown = viewModel.planBreakdown(),
                  onApplyPlan = { viewModel.applyAiPlan() },
                  summary = summary,
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "settings" -> SettingsScreen(
                  currentTheme = settings.themeMode,
                  currentColorTheme = settings.colorTheme,
                  currentLanguage = settings.language,
                  isPremium = settings.isPremium,
                  moveToTrash = settings.moveToTrash,
                  allFilesAccess = allFilesAccess,
                  appLock = settings.appLock,
                  appLockAvailable = AppLock.isDeviceSecure(this@MainActivity),
                  compressionSummary = "Photos ${settings.photoLevel.displayName} · Videos ${settings.videoLevel.displayName} · ${settings.imageFormat.name}",
                  driveLinked = settings.driveLinked,
                  onAppLockChanged = toggleAppLock,
                  onNavigateToOptimize = { currentScreen = "optimize" },
                  onNavigateToDrive = { showDriveScreen = true },
                  onThemeChanged = { mode -> viewModel.setThemeMode(mode) },
                  onColorThemeChanged = { ct -> viewModel.setColorTheme(ct) },
                  onLanguageChanged = { lang -> viewModel.setLanguage(lang) },
                  onMoveToTrashChanged = { viewModel.setMoveToTrash(it) },
                  onRequestAllFilesAccess = openAllFilesSettings,
                  onOpenAppSettings = openAppSettings,
                  onNavigateToInsights = { currentScreen = "insights" },
                  onNavigateToPremium = { showPremiumScreen = true },
                  onNavigateToHistory = { showHistoryScreen = true }
                )
              }
            }
          }
        }

        if (showScanModal && isScanning) {
          ScanProgressModal(progress = scanProgress, onHide = { showScanModal = false })
        }

        if (showCleanupModal) {
          val selectedFiles = files.filter { it.isSelected }
          CleanupConfirmationModal(
            selectedFiles = selectedFiles,
            estimatedSpace = Formatters.size(selectedFiles.sumOf { it.fileSizeBytes }),
            moveToTrash = settings.moveToTrash,
            trashSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
            isDeleting = isDeleting,
            onMoveToTrashChanged = { viewModel.setMoveToTrash(it) },
            onConfirm = {
              viewModel.executeCleanup(selectedFiles.map { it.id })
              showCleanupModal = false
            },
            onDismiss = { showCleanupModal = false }
          )
        }
      }
    }
  }
}
