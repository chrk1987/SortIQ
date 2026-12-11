package com.storiq.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.storiq.app.data.AppColorTheme

fun getLightColorScheme(theme: AppColorTheme) = when (theme) {
  AppColorTheme.INDIGO -> lightColorScheme(
    primary = PrimaryIndigo, secondary = SecondaryIndigo, tertiary = TertiaryIndigo,
    background = BackgroundLight, surface = SurfaceLight, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceLight, onSurface = OnSurfaceLight
  )
  AppColorTheme.OCEAN -> lightColorScheme(
    primary = PrimaryOcean, secondary = SecondaryOcean, tertiary = TertiaryOcean,
    background = BackgroundLight, surface = SurfaceLight, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceLight, onSurface = OnSurfaceLight
  )
  AppColorTheme.EMERALD -> lightColorScheme(
    primary = PrimaryEmerald, secondary = SecondaryEmerald, tertiary = TertiaryEmerald,
    background = BackgroundLight, surface = SurfaceLight, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceLight, onSurface = OnSurfaceLight
  )
  AppColorTheme.SUNSET -> lightColorScheme(
    primary = PrimarySunset, secondary = SecondarySunset, tertiary = TertiarySunset,
    background = BackgroundLight, surface = SurfaceLight, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceLight, onSurface = OnSurfaceLight
  )
  AppColorTheme.AMETHYST -> lightColorScheme(
    primary = PrimaryAmethyst, secondary = SecondaryAmethyst, tertiary = TertiaryAmethyst,
    background = BackgroundLight, surface = SurfaceLight, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceLight, onSurface = OnSurfaceLight
  )
  // Pure greyscale: black accents on white. Category colours elsewhere stay as they are, so charts remain readable.
  AppColorTheme.MONOCHROME -> lightColorScheme(
    primary = Color(0xFF000000), onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E6E6), onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFF3A3A3A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDEDED), onSecondaryContainer = Color(0xFF111111),
    tertiary = Color(0xFF5E5E5E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0E0E0), onTertiaryContainer = Color(0xFF111111),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFF0F0F0), onSurfaceVariant = Color(0xFF4A4A4A),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFF2F2F2), surfaceContainerHigh = Color(0xFFECECEC), surfaceContainerHighest = Color(0xFFE6E6E6),
    outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFFD0D0D0),
    inverseSurface = Color(0xFF1A1A1A), inverseOnSurface = Color.White, inversePrimary = Color(0xFFDADADA)
  )
}

fun getDarkColorScheme(theme: AppColorTheme) = when (theme) {
  AppColorTheme.INDIGO -> darkColorScheme(
    primary = PrimaryIndigo, secondary = SecondaryIndigo, tertiary = TertiaryIndigo,
    background = BackgroundDark, surface = SurfaceDark, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceDark, onSurface = OnSurfaceDark
  )
  AppColorTheme.OCEAN -> darkColorScheme(
    primary = PrimaryOcean, secondary = SecondaryOcean, tertiary = TertiaryOcean,
    background = BackgroundDark, surface = SurfaceDark, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceDark, onSurface = OnSurfaceDark
  )
  AppColorTheme.EMERALD -> darkColorScheme(
    primary = PrimaryEmerald, secondary = SecondaryEmerald, tertiary = TertiaryEmerald,
    background = BackgroundDark, surface = SurfaceDark, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceDark, onSurface = OnSurfaceDark
  )
  AppColorTheme.SUNSET -> darkColorScheme(
    primary = PrimarySunset, secondary = SecondarySunset, tertiary = TertiarySunset,
    background = BackgroundDark, surface = SurfaceDark, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceDark, onSurface = OnSurfaceDark
  )
  AppColorTheme.AMETHYST -> darkColorScheme(
    primary = PrimaryAmethyst, secondary = SecondaryAmethyst, tertiary = TertiaryAmethyst,
    background = BackgroundDark, surface = SurfaceDark, onPrimary = Color.White, onSecondary = Color.White, onBackground = OnSurfaceDark, onSurface = OnSurfaceDark
  )
  // Pure greyscale: white accents on true black (also saves battery on OLED screens).
  AppColorTheme.MONOCHROME -> darkColorScheme(
    primary = Color(0xFFFFFFFF), onPrimary = Color.Black,
    primaryContainer = Color(0xFF2E2E2E), onPrimaryContainer = Color.White,
    secondary = Color(0xFFCFCFCF), onSecondary = Color.Black,
    secondaryContainer = Color(0xFF262626), onSecondaryContainer = Color(0xFFEDEDED),
    tertiary = Color(0xFFAAAAAA), onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF333333), onTertiaryContainer = Color(0xFFEDEDED),
    background = Color(0xFF000000), onBackground = Color.White,
    surface = Color(0xFF000000), onSurface = Color.White,
    surfaceVariant = Color(0xFF1E1E1E), onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceContainerLowest = Color(0xFF000000), surfaceContainerLow = Color(0xFF0D0D0D),
    surfaceContainer = Color(0xFF141414), surfaceContainerHigh = Color(0xFF1C1C1C), surfaceContainerHighest = Color(0xFF262626),
    outline = Color(0xFF7A7A7A), outlineVariant = Color(0xFF3A3A3A),
    inverseSurface = Color(0xFFEDEDED), inverseOnSurface = Color.Black, inversePrimary = Color(0xFF3A3A3A)
  )
}

@Composable
fun StorIQTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  colorTheme: AppColorTheme = AppColorTheme.INDIGO,
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }
      darkTheme -> getDarkColorScheme(colorTheme)
      else -> getLightColorScheme(colorTheme)
    }

  // Status / navigation bar icons follow the app's own light or dark setting (not the system's),
  // so the time and battery stay readable on light screens.
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window ?: return@SideEffect
      WindowCompat.getInsetsController(window, view).apply {
        isAppearanceLightStatusBars = !darkTheme
        isAppearanceLightNavigationBars = !darkTheme
      }
    }
  }
  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  colorTheme: AppColorTheme = AppColorTheme.INDIGO,
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  StorIQTheme(darkTheme = darkTheme, colorTheme = colorTheme, dynamicColor = dynamicColor, content = content)
}
