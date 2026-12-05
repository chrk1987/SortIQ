package com.storiq.app.ui.theme

import android.os.Build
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
