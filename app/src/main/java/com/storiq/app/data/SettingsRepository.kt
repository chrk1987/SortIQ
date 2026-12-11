package com.storiq.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
  val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
  val colorTheme: AppColorTheme = AppColorTheme.SUNSET,
  val language: AppLanguage = AppLanguage.ENGLISH,
  val isPremium: Boolean = false,
  val moveToTrash: Boolean = false,
  val appLock: Boolean = false,
  val photoLevel: CompressionLevel = CompressionLevel.MEDIUM,
  val videoLevel: CompressionLevel = CompressionLevel.MEDIUM,
  val imageFormat: OutputImageFormat = OutputImageFormat.JPEG,
  val deleteOriginalsAfterCompress: Boolean = false,
  val driveLinked: Boolean = false,
  /** Google account the user picked for Drive cleanup (null = not chosen yet). */
  val driveAccount: String? = null
)

class SettingsRepository(private val context: Context) {
  private object Keys {
    val THEME = stringPreferencesKey("theme_mode")
    val COLOR = stringPreferencesKey("color_theme")
    val LANGUAGE = stringPreferencesKey("language")
    val PREMIUM = booleanPreferencesKey("is_premium")
    val TRASH = booleanPreferencesKey("move_to_trash")
    val LOCK = booleanPreferencesKey("app_lock")
    val PHOTO_LEVEL = stringPreferencesKey("photo_level")
    val VIDEO_LEVEL = stringPreferencesKey("video_level")
    val IMAGE_FORMAT = stringPreferencesKey("image_format")
    val DELETE_ORIGINALS = booleanPreferencesKey("delete_originals")
    val DRIVE = booleanPreferencesKey("drive_linked")
    val DRIVE_ACCOUNT = stringPreferencesKey("drive_account")
  }

  val settings: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

  private fun Preferences.toSettings() = AppSettings(
    themeMode = enumOr(this[Keys.THEME], AppThemeMode.SYSTEM),
    colorTheme = enumOr(this[Keys.COLOR], AppColorTheme.SUNSET),
    language = enumOr(this[Keys.LANGUAGE], AppLanguage.ENGLISH),
    isPremium = this[Keys.PREMIUM] ?: false,
    moveToTrash = this[Keys.TRASH] ?: false,
    appLock = this[Keys.LOCK] ?: false,
    photoLevel = enumOr(this[Keys.PHOTO_LEVEL], CompressionLevel.MEDIUM),
    videoLevel = enumOr(this[Keys.VIDEO_LEVEL], CompressionLevel.MEDIUM),
    imageFormat = enumOr(this[Keys.IMAGE_FORMAT], OutputImageFormat.JPEG),
    deleteOriginalsAfterCompress = this[Keys.DELETE_ORIGINALS] ?: false,
    driveLinked = this[Keys.DRIVE] ?: false,
    driveAccount = this[Keys.DRIVE_ACCOUNT]
  )

  suspend fun setThemeMode(v: AppThemeMode) = context.dataStore.edit { it[Keys.THEME] = v.name }
  suspend fun setColorTheme(v: AppColorTheme) = context.dataStore.edit { it[Keys.COLOR] = v.name }
  suspend fun setLanguage(v: AppLanguage) = context.dataStore.edit { it[Keys.LANGUAGE] = v.name }
  suspend fun setPremium(v: Boolean) = context.dataStore.edit { it[Keys.PREMIUM] = v }
  suspend fun setMoveToTrash(v: Boolean) = context.dataStore.edit { it[Keys.TRASH] = v }
  suspend fun setAppLock(v: Boolean) = context.dataStore.edit { it[Keys.LOCK] = v }
  suspend fun setPhotoLevel(v: CompressionLevel) = context.dataStore.edit { it[Keys.PHOTO_LEVEL] = v.name }
  suspend fun setVideoLevel(v: CompressionLevel) = context.dataStore.edit { it[Keys.VIDEO_LEVEL] = v.name }
  suspend fun setImageFormat(v: OutputImageFormat) = context.dataStore.edit { it[Keys.IMAGE_FORMAT] = v.name }
  suspend fun setDeleteOriginals(v: Boolean) = context.dataStore.edit { it[Keys.DELETE_ORIGINALS] = v }
  suspend fun setDriveLinked(v: Boolean) = context.dataStore.edit { it[Keys.DRIVE] = v }
  suspend fun setDriveAccount(v: String?) = context.dataStore.edit {
    if (v == null) it.remove(Keys.DRIVE_ACCOUNT) else it[Keys.DRIVE_ACCOUNT] = v
  }

  private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    name?.let { n -> enumValues<T>().firstOrNull { it.name == n } } ?: default
}
