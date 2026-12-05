package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.AppThemeMode
import com.example.data.FileCategory
import com.example.data.StorIQViewModel
import com.example.ui.components.Screen
import com.example.ui.components.StorIQBottomNav
import com.example.ui.screens.*
import com.example.ui.theme.StorIQTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val viewModel: StorIQViewModel = viewModel()
      val summary by viewModel.storageSummary.collectAsState()
      val files by viewModel.files.collectAsState()
      val isScanning by viewModel.isScanning.collectAsState()
      val cleanupHistory by viewModel.cleanupHistory.collectAsState()
      val themeMode by viewModel.themeMode.collectAsState()
      val colorTheme by viewModel.colorTheme.collectAsState()
      val currentLanguage by viewModel.language.collectAsState()
      val isPremium by viewModel.isPremium.collectAsState()

      var currentScreen by remember { mutableStateOf("home") }
      var initialPhotoCategory by remember { mutableStateOf(FileCategory.DUPLICATE) }
      var showScanModal by remember { mutableStateOf(false) }
      var showCleanupModal by remember { mutableStateOf(false) }
      var showHistoryScreen by remember { mutableStateOf(false) }
      var showPremiumScreen by remember { mutableStateOf(false) }
      var showCloudScreen by remember { mutableStateOf(false) }
      var aiPromptQuery by remember { mutableStateOf<String?>(null) }

      val darkTheme = when (themeMode) {
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
        AppThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
      }

      StorIQTheme(darkTheme = darkTheme, colorTheme = colorTheme) {
        if (showHistoryScreen) {
          CleanupHistoryScreen(
            history = cleanupHistory,
            onBack = { showHistoryScreen = false }
          )
        } else if (showPremiumScreen) {
          PremiumScreen(
            isPremium = isPremium,
            onUpgrade = { viewModel.upgradeToPremium() },
            onBack = { showPremiumScreen = false }
          )
        } else if (showCloudScreen) {
          CloudStorageScreen(
            onBack = { showCloudScreen = false }
          )
        } else {
          Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = {
              StorIQBottomNav(
                currentRoute = currentScreen,
                onNavigate = { screen ->
                  currentScreen = screen.route
                }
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
                  onStartScan = { showScanModal = true },
                  onNavigateToCategory = { cat ->
                    initialPhotoCategory = cat
                    currentScreen = "photos"
                  },
                  onNavigateToCloud = { showCloudScreen = true },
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
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "videos" -> VideosScreen(
                  files = files,
                  onToggleSelection = { fileId -> viewModel.toggleFileSelection(fileId) },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "insights" -> InsightsScreen(summary = summary)
                "ai_curator" -> AiAssistantScreen(
                  initialPrompt = aiPromptQuery,
                  onApply10GbPlan = { viewModel.applyAi10GbPlan() },
                  onNavigateToCleanup = { showCleanupModal = true }
                )
                "settings" -> SettingsScreen(
                  currentTheme = themeMode,
                  currentColorTheme = colorTheme,
                  currentLanguage = currentLanguage,
                  isPremium = isPremium,
                  onThemeChanged = { mode -> viewModel.setThemeMode(mode) },
                  onColorThemeChanged = { ct -> viewModel.setColorTheme(ct) },
                  onLanguageChanged = { lang -> viewModel.setLanguage(lang) },
                  onNavigateToPremium = { showPremiumScreen = true },
                  onNavigateToHistory = { showHistoryScreen = true }
                )
              }
            }
          }
        }

        if (showScanModal) {
          ScanProgressModal(
            onScanFinished = {
              showScanModal = false
              viewModel.finishScan()
            }
          )
        }

        if (showCleanupModal) {
          val selectedFiles = files.filter { it.isSelected }
          val totalBytes = selectedFiles.sumOf { it.fileSizeBytes }
          val spaceStr = if (totalBytes >= 1024 * 1024 * 1024) {
            String.format("%.1f GB", totalBytes.toDouble() / (1024 * 1024 * 1024))
          } else {
            "${totalBytes / (1024 * 1024)} MB"
          }

          CleanupConfirmationModal(
            selectedCount = selectedFiles.size,
            estimatedSpace = spaceStr,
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
