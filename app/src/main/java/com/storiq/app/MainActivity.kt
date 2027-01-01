package com.storiq.app

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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

  companion object {
    /** Set by the music notification: open the full player. */
    const val EXTRA_OPEN_PLAYER = "storiq.open_player"
    /** Set by the weekly reminder: open the cleanup review with the safe files selected. */
    const val EXTRA_OPEN_CLEANUP = "storiq.open_cleanup"
    /** From the weekly reminder: swipe through this week's new junk. */
    const val EXTRA_OPEN_SWIPE_WEEK = "storiq.open_swipe_week"
    /** From the big new file alert: open All files. */
    const val EXTRA_OPEN_ALL_FILES = "storiq.open_all_files"
  }

  private var openAllFiles by mutableStateOf(false)

  private var openCleanup by mutableStateOf(false)
  private var openSwipeWeek by mutableStateOf(false)

  /** The full music player is showing (survives notification taps via onNewIntent). */
  private var showPlayer by mutableStateOf(false)

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    // Turning the phone sideways recreates the screen: keep the player (and its lyrics) open.
    outState.putBoolean("show_player", showPlayer)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) showPlayer = true
    if (intent.getBooleanExtra(EXTRA_OPEN_CLEANUP, false)) openCleanup = true
    if (intent.getBooleanExtra(EXTRA_OPEN_SWIPE_WEEK, false)) openSwipeWeek = true
    if (intent.getBooleanExtra(EXTRA_OPEN_ALL_FILES, false)) openAllFiles = true
  }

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
    com.storiq.app.ui.screens.UiLayout.init(this)
    if (savedInstanceState?.getBoolean("show_player") == true) showPlayer = true
    if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true) showPlayer = true
    if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_OPEN_CLEANUP, false) == true) openCleanup = true
    if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_OPEN_SWIPE_WEEK, false) == true) openSwipeWeek = true
    if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_OPEN_ALL_FILES, false) == true) openAllFiles = true
    enableEdgeToEdge()
    com.storiq.app.data.CleanupReminder.init(this)
    runCatching { com.storiq.app.data.BigFileWatch.init(this) }
    com.storiq.app.data.audio.MusicLibrary.init(this)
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
      val waSorting by viewModel.waSorting.collectAsStateWithLifecycle()
      val keptTopics by viewModel.keptTopics.collectAsStateWithLifecycle()
      val clearedTopics by viewModel.clearedTopics.collectAsStateWithLifecycle()
      val smartModels by viewModel.smartModels.collectAsStateWithLifecycle()
      val smartIndexing by viewModel.smartIndexing.collectAsStateWithLifecycle()
      var showPhotoSearch by rememberSaveable { mutableStateOf(false) }
      val optimizeProgress by viewModel.optimizeProgress.collectAsStateWithLifecycle()
      val audioRefreshing by viewModel.audioRefreshing.collectAsStateWithLifecycle()
      var showDriveScreen by rememberSaveable { mutableStateOf(false) }
      var showAppCacheScreen by rememberSaveable { mutableStateOf(false) }
      var showVaultScreen by rememberSaveable { mutableStateOf(false) }
      var showAllFiles by rememberSaveable { mutableStateOf(false) }
      var showEverything by rememberSaveable { mutableStateOf(false) }
      LaunchedEffect(openAllFiles) { if (openAllFiles) { showAllFiles = true; openAllFiles = false } }
      val wideScreen = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= com.storiq.app.ui.components.SIDE_NAV_MIN_WIDTH_DP
      // The vault opens after the screen lock when one is set.
      val openVault: () -> Unit = {
        if (AppLock.canAuthenticate(this@MainActivity)) AppLock.authenticate(
          this@MainActivity, title = "Open private vault", subtitle = "Confirm with your screen lock",
          onSuccess = { showVaultScreen = true }
        ) else showVaultScreen = true
      }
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
          FileCategory.LARGE_VIDEO, FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING, FileCategory.DARK_VIDEO,
          FileCategory.VIDEO_COPY, FileCategory.TRIM_VIDEO, FileCategory.BLURRY_VIDEO -> {
            initialVideoCategory = cat; currentScreen = "videos"
          }
          FileCategory.AUDIO -> currentScreen = "audio"
          else -> { initialPhotoCategory = cat; currentScreen = "photos" }
        }
      }

      var showScanModal by remember { mutableStateOf(false) }
      var showCleanupModal by remember { mutableStateOf(false) }
      // Weekly reminder tapped: once files are loaded, select the safe ones and open the review.
      LaunchedEffect(openCleanup, files.isNotEmpty(), isScanning) {
        if (openCleanup && files.isNotEmpty() && !isScanning) {
          viewModel.applyAiPlan()
          showCleanupModal = true
          openCleanup = false
        }
      }
      // Swipe review (Photos, Videos, Home "this week", the weekly reminder): title + files.
      var swipe by remember { mutableStateOf<Pair<String, List<com.storiq.app.data.FileItem>>?>(null) }
      LaunchedEffect(openSwipeWeek, files.isNotEmpty(), isScanning) {
        if (openSwipeWeek && files.isNotEmpty() && !isScanning) {
          val week = com.storiq.app.data.CleanupReminder.weekItems(files)
          if (week.isNotEmpty()) swipe = "This week's new junk" to week
          openSwipeWeek = false
        }
      }
      // Ask once (Android 13+) for notifications, after the first scan, so the reminder can be shown.
      val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
      LaunchedEffect(summary.lastScanMillis) {
        if (summary.lastScanMillis > 0 && Build.VERSION.SDK_INT >= 33 &&
          com.storiq.app.data.CleanupReminder.shouldAskPermission(this@MainActivity)
        ) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
      var showHistoryScreen by rememberSaveable { mutableStateOf(false) }
      var showCrashScreen by rememberSaveable { mutableStateOf(false) }
      var showPremiumScreen by rememberSaveable { mutableStateOf(false) }
      var showCloudScreen by rememberSaveable { mutableStateOf(false) }
      var aiPromptQuery by remember { mutableStateOf<String?>(null) }
      var aiFromSettings by rememberSaveable { mutableStateOf(false) }
      var permissionAsked by rememberSaveable { mutableStateOf(false) }
      var permanentlyDenied by remember { mutableStateOf(false) }
      val snackbar = remember { SnackbarHostState() }
      val songDeleter: (com.storiq.app.data.FileItem) -> Unit = remember { { f -> viewModel.deleteSong(f) } }
      val classicUi by com.storiq.app.ui.screens.UiLayout.classic.collectAsStateWithLifecycle()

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
      // App cache: official system dialog (Android 11+, needs All files access); report what was freed.
      val uiScope = rememberCoroutineScope()
      var freeBeforeCacheClear by remember { mutableStateOf(0L) }
      var cacheClearLaunchedAt by remember { mutableStateOf(0L) }
      // Some phones (e.g. ColorOS) close the system clear-cache dialog instantly; then use Storage settings.
      var systemCacheDialogBlocked by rememberSaveable { mutableStateOf(false) }
      val openStorageSettingsForCache: () -> Unit = {
        uiScope.launch {
          snackbar.showSnackbar("This phone doesn't allow clearing every app's cache at once. Clear the biggest ones from the list.")
        }
      }
      val cacheLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        uiScope.launch {
          if (result.resultCode != Activity.RESULT_OK) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - cacheClearLaunchedAt
            android.util.Log.i("StorIQCache", "Clear-cache dialog result=${result.resultCode} after ${elapsed}ms")
            // Closed before anyone could read it: the system dialog is blocked on this phone.
            if (elapsed < 1_000) {
              systemCacheDialogBlocked = true
              openStorageSettingsForCache()
            }
            return@launch
          }
          kotlinx.coroutines.delay(1_500) // let the system finish deleting before measuring
          val freeAfter = withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.freeBytesNow() }
          val freed = freeAfter - freeBeforeCacheClear
          viewModel.refreshDeviceStorage()
          snackbar.showSnackbar(
            if (freed > 1_048_576) "App cache cleared. Freed ${com.storiq.app.data.Formatters.size(freed)}."
            else "App cache cleared."
          )
        }
      }
      val clearAppCache: () -> Unit = {
        when {
          !com.storiq.app.data.PhoneHealth.systemCacheClearSupported || systemCacheDialogBlocked -> openStorageSettingsForCache()
          !viewModel.allFilesAccess.value -> {
            uiScope.launch { snackbar.showSnackbar("Allow \"All files access\" for StorIQ, then tap Clear again.") }
            openAllFilesSettings()
          }
          else -> uiScope.launch {
            freeBeforeCacheClear = withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.freeBytesNow() }
            cacheClearLaunchedAt = android.os.SystemClock.elapsedRealtime()
            runCatching { cacheLauncher.launch(com.storiq.app.data.PhoneHealth.clearCacheIntent()) }
              .onFailure { openStorageSettingsForCache() }
          }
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

      StorIQTheme(darkTheme = darkTheme, colorTheme = settings.colorTheme) { CompositionLocalProvider(
        com.storiq.app.ui.screens.LocalCleanUi provides !classicUi,
        // Screens in the chosen language (Telugu, Hindi; English otherwise).
        com.storiq.app.ui.i18n.LocalTr provides com.storiq.app.ui.i18n.Tr.table(settings.language.code)
      ) {
        if (locked) {
          LockScreen(error = lockError, onUnlock = { unlock() })
          return@CompositionLocalProvider
        }

        BackHandler(enabled = currentScreen != "home" && !showHistoryScreen && !showCrashScreen && !showPremiumScreen && !showCloudScreen && !showDriveScreen && !showAppCacheScreen && !showVaultScreen && !showAllFiles) {
          // AI is opened from Settings (or Home); back returns there.
          currentScreen = if (currentScreen == "ai_curator" && aiFromSettings) "settings" else "home"
        }

        if (mediaAccess == MediaAccess.NONE) {
          PermissionScreen(
            permanentlyDenied = permanentlyDenied && permissionAsked,
            onGrant = { permissionLauncher.launch(mediaPermissions) },
            onOpenSettings = openAppSettings
          )
          return@CompositionLocalProvider
        }

        if (showAllFiles) {
          AllFilesScreen(
            allFilesAccess = allFilesAccess,
            reloadKey = files,
            onRequestAllFilesAccess = openAllFilesSettings,
            onDelete = { viewModel.deleteFiles(it) },
            onHide = { items -> if (allFilesAccess) viewModel.hideInVault(items) else openAllFilesSettings() },
            onBack = { showAllFiles = false }
          )
        } else if (showVaultScreen) {
          VaultScreen(
            allFilesAccess = allFilesAccess,
            onRequestAllFilesAccess = openAllFilesSettings,
            onRestored = { n -> if (n > 0) viewModel.startScan() },
            onBack = { showVaultScreen = false }
          )
        } else if (showAppCacheScreen) {
          AppCacheScreen(
            snackbar = snackbar,
            onClearAll = if (com.storiq.app.data.PhoneHealth.systemCacheClearSupported && !systemCacheDialogBlocked) clearAppCache else null,
            onBack = { showAppCacheScreen = false }
          )
        } else if (showDriveScreen) {
          DriveScreen(
            moveToTrash = settings.moveToTrash,
            onBack = { showDriveScreen = false },
            phoneVideos = files.filter { it.category == FileCategory.LARGE_VIDEO && it.source == com.storiq.app.data.FileSource.MEDIA_STORE },
            onFreePhoneFiles = { ids -> viewModel.deleteBackedUp(ids) },
            onFreePhoneCopies = { items -> viewModel.deletePhoneCopies(items) }
          )
        } else if (showCrashScreen) {
          com.storiq.app.ui.screens.CrashHistoryScreen(onBack = { showCrashScreen = false })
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
        } else CompositionLocalProvider(
          com.storiq.app.ui.screens.LocalSongDeleter provides songDeleter
        ) {
          Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
              Column {
                MiniPlayer(onOpen = { showPlayer = true })
                if (wideScreen) Spacer(Modifier.navigationBarsPadding())
                else StorIQBottomNav(
                  currentRoute = if (currentScreen == "ai_curator") "settings" else currentScreen,
                  onNavigate = { screen -> currentScreen = screen.route }
                )
              }
            }
          ) { innerPadding ->
            Row(Modifier.fillMaxSize().padding(innerPadding)) {
            if (wideScreen) com.storiq.app.ui.components.StorIQSideNav(
              currentRoute = if (currentScreen == "ai_curator") "settings" else currentScreen,
              onNavigate = { screen -> currentScreen = screen.route }
            )
            Box(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
            ) {
              if (showPlayer) AudioPlayerScreen(onDismiss = { showPlayer = false })
              // Wide screens: tab content keeps a readable width, centred.
              Box(Modifier.fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 900.dp)) {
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
                  onOpenAllFiles = { showAllFiles = true },
                  optimizableCount = optimizable.size,
                  driveLinked = settings.driveLinked,
                  volumes = volumes,
                  onNavigateToVolume = { showCloudScreen = true },
                  onNavigateToCleanup = { showCleanupModal = true },
                  onSpaceGoal = { goal -> viewModel.selectForGoal(goal); showCleanupModal = true },
                  onNavigateToAi = { query ->
                    aiPromptQuery = query
                    aiFromSettings = false
                    currentScreen = "ai_curator"
                  },
                  onNavigateToInsights = { currentScreen = "insights" },
                  onClearCache = { showAppCacheScreen = true },
                  waSorting = waSorting,
                  onOpenSearch = { showEverything = true },
                  onSwipe = { t, list -> swipe = t to list },
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) }
                )
                "photos" -> PhotosScreen(
                  files = files,
                  initialCategory = initialPhotoCategory,
                  allFilesAccess = allFilesAccess,
                  onRequestAllFilesAccess = openAllFilesSettings,
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onSelectAll = { cat, select -> viewModel.selectAllInCategory(cat, select) },
                  onSelectWhatsAppBucket = { b, select -> viewModel.selectAllInBucket(b, select) },
                  waSorting = waSorting,
                  keptTopics = keptTopics,
                  clearedTopics = clearedTopics,
                  onKeepTopic = { t, keep -> viewModel.setTopicKept(t, keep) },
                  onOpenSearch = { showPhotoSearch = true },
                  onMakePdf = { viewModel.makePdf(it) },
                  onMakePdfByMonth = { viewModel.makePdfByMonth(it) },
                  onStraighten = { viewModel.straighten(it) },
                  onHide = { items -> if (allFilesAccess) viewModel.hideInVault(items) else openAllFilesSettings() },
                  onFine = { viewModel.markFine(it) },
                  onOpenVault = openVault,
                  onSwipe = { t, list -> swipe = t to list },
                  onSaveWords = { viewModel.saveWordsAndDelete(it) },
                  onCollage = { viewModel.makeCollage(it) },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "videos" -> VideosScreen(
                  files = files,
                  initialCategory = initialVideoCategory,
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onSelectAll = { cat, select -> viewModel.selectAllInCategory(cat, select) },
                  optimizable = optimizable,
                  estimateSaving = { viewModel.estimateSaving(it) },
                  onCompress = { ids ->
                    viewModel.selectOnlyOptimize(ids)
                    currentScreen = "optimize"
                  },
                  onTrim = { viewModel.trimVideos(it) },
                  onSwipe = { t, list -> swipe = t to list },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "audio" -> AudioScreen(
                  files = files,
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onPlayAudio = { list, start ->
                    com.storiq.app.data.audio.AudioHub.playQueue(this@MainActivity, list, start)
                    showPlayer = true
                  },
                  onRenameAudio = { viewModel.applyRenames(it) },
                  onNavigateToCleanup = { showCleanupModal = true },
                  refreshing = audioRefreshing,
                  scanning = isScanning,
                  onRefresh = { announce -> viewModel.refreshAudio(announce) }
                )
                "insights" -> InsightsScreen(
                  summary = summary, files = files, allFilesAccess = allFilesAccess,
                  onRequestAllFilesAccess = openAllFilesSettings,
                  onMoveToSd = { viewModel.moveToSd(it) }
                )
                "optimize" -> OptimizeScreen(
                  items = optimizable,
                  settings = settings,
                  progress = optimizeProgress,
                  hasScanned = summary.hasScanned,
                  estimate = { viewModel.estimateSaving(it) },
                  onToggle = { viewModel.toggleOptimize(it) },
                  onSelectAll = { v, sel, mime -> viewModel.selectOptimize(v, sel, mime) },
                  onPhotoLevel = { viewModel.setPhotoLevel(it) },
                  onVideoLevel = { viewModel.setVideoLevel(it) },
                  onFormat = { viewModel.setImageFormat(it) },
                  onDeleteOriginals = { viewModel.setDeleteOriginals(it) },
                  onStart = { viewModel.startOptimize() },
                  onShrinkWhatsApp = { viewModel.shrinkWhatsAppVideos() },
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
                  onOpenVault = openVault,
                  onThemeChanged = { mode -> viewModel.setThemeMode(mode) },
                  onColorThemeChanged = { ct -> viewModel.setColorTheme(ct) },
                  onLanguageChanged = { lang -> viewModel.setLanguage(lang) },
                  onMoveToTrashChanged = { viewModel.setMoveToTrash(it) },
                  onRequestAllFilesAccess = openAllFilesSettings,
                  onOpenAppSettings = openAppSettings,
                  onNavigateToInsights = { currentScreen = "insights" },
                  onNavigateToPremium = { showPremiumScreen = true },
                  onNavigateToAi = {
                    aiPromptQuery = null
                    aiFromSettings = true
                    currentScreen = "ai_curator"
                  },
                  onNavigateToHistory = { showHistoryScreen = true },
                  onNavigateToCrashes = { showCrashScreen = true },
                  smartCard = {
                    com.storiq.app.ui.screens.SmartRecognitionCard(
                      state = smartModels,
                      indexing = smartIndexing,
                      onDownload = { viewModel.downloadSmart(it) },
                      onCancel = { viewModel.cancelSmart(it) },
                      onRemove = { viewModel.removeSmart(it) }
                    )
                  }
                )
              }
              }
            }
            }
          }
        }

        if (showScanModal && isScanning) {
          ScanProgressModal(progress = scanProgress, onHide = { showScanModal = false })
        }

        swipe?.let { (t, list) ->
          com.storiq.app.ui.screens.SwipeReviewScreen(
            title = t,
            items = list,
            onDelete = { viewModel.deleteFiles(it) },
            onDismiss = { swipe = null }
          )
        }
        if (showEverything) {
          com.storiq.app.ui.screens.EverythingSearchScreen(
            files = files,
            allFilesAccess = allFilesAccess,
            onPlace = { route ->
              when (route) {
                "all_files" -> showAllFiles = true
                "cleanup" -> showCleanupModal = true
                else -> currentScreen = route
              }
            },
            onPlaySong = { list, start ->
              com.storiq.app.data.audio.AudioHub.playQueue(this@MainActivity, list, start)
              showPlayer = true
            },
            onDismiss = { showEverything = false }
          )
        }
        if (showPhotoSearch) {
          val rec = smartModels[com.storiq.app.data.smart.SmartRecognition.Feature.RECOGNITION] ?: com.storiq.app.data.smart.SmartRecognition.FeatureState()
          val search = smartModels[com.storiq.app.data.smart.SmartRecognition.Feature.SEARCH] ?: com.storiq.app.data.smart.SmartRecognition.FeatureState()
          com.storiq.app.ui.screens.PhotoSearchDialog(
            ready = rec.ready && search.ready,
            rec = rec,
            search = search,
            indexing = smartIndexing,
            onDownload = { viewModel.downloadSmart(it) },
            onSearch = { q -> viewModel.searchPhotos(q) },
            onDelete = { viewModel.deleteFiles(it) },
            onDismiss = { showPhotoSearch = false }
          )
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
}
