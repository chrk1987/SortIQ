package com.storiq.app.data.drive

import android.app.Application
import android.content.Intent
import android.content.IntentSender
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.storiq.app.StorIQApp
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.db.CleanupHistoryEntity
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface DriveEvent {
  /** Show Android's account picker so the user decides which Google account to clean. */
  data object ChooseAccount : DriveEvent
  data class Authorize(val sender: IntentSender) : DriveEvent
  data class Message(val text: String) : DriveEvent
}

data class DriveUiState(
  val linked: Boolean = false,
  val busy: Boolean = false,
  val progress: String = "",
  val quota: DriveQuota? = null,
  val items: List<FileItem> = emptyList(),
  val photoCount: Int = 0,
  val videoCount: Int = 0,
  val mediaBytes: Long = 0L,
  val scanned: Boolean = false,
  val error: String? = null,
  /** Fingerprints of Drive's photos and videos, by size (from the last scan). */
  val fingerprints: Map<Long, Set<String>> = emptyMap(),
  /** Phone photos and videos with an exact copy on Drive; null until checked. */
  val onDrive: List<FileItem>? = null,
  val checkingPhone: Boolean = false
)

class DriveViewModel(app: Application) : AndroidViewModel(app) {
  private val deps = app as StorIQApp
  private val repo = DriveRepository()
  private val settings = deps.settings

  private val _state = MutableStateFlow(DriveUiState())
  val state: StateFlow<DriveUiState> = _state.asStateFlow()

  private val events = Channel<DriveEvent>(Channel.BUFFERED)
  val uiEvents = events.receiveAsFlow()

  private var token: String? = null
  /** Account chosen in the picker; every authorization is pinned to it. */
  private var account: String? = null
  private var pendingAction: (suspend (String) -> Unit)? = null

  init {
    viewModelScope.launch {
      settings.settings.collect { s ->
        account = s.driveAccount
        _state.update { it.copy(linked = s.driveLinked) }
      }
    }
  }

  /** Pinned to the chosen account, so Google never silently switches to a different one. */
  private fun request(): AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
    .apply { account?.let { setAccount(android.accounts.Account(it, "com.google")) } }
    .build()

  /** Runs [action] with a valid access token, asking the user to authorise if needed. */
  private fun withToken(isRetry: Boolean = false, action: suspend (String) -> Unit) {
    viewModelScope.launch {
      try {
        val result = authorize()
        Log.i(TAG, "authorize: needsConsent=${result.hasResolution()} hasToken=${result.accessToken != null} scopes=${result.grantedScopes}")
        if (result.hasResolution()) {
          pendingAction = action
          result.pendingIntent?.intentSender?.let { events.send(DriveEvent.Authorize(it)) }
        } else {
          onToken(result.accessToken, action, isRetry)
        }
      } catch (e: ApiException) {
        Log.w(TAG, "Authorization failed", e)
        val msg = if (e.statusCode == 10 || e.statusCode == 17) {
          "Google Drive isn't configured for this build yet (OAuth client missing). See setup notes."
        } else "Google sign-in failed (${e.statusCode})."
        _state.update { it.copy(busy = false, error = msg) }
        events.send(DriveEvent.Message(msg))
      } catch (e: Exception) {
        Log.w(TAG, "Drive flow failed", e)
        _state.update { it.copy(busy = false, progress = "", error = e.localizedMessage ?: e.javaClass.simpleName) }
        events.send(DriveEvent.Message("Google Drive error: ${e.localizedMessage ?: e.javaClass.simpleName}"))
      }
    }
  }

  fun onAuthorizationResult(resultCode: Int, data: Intent?) {
    Log.i(TAG, "consent screen returned: resultCode=$resultCode hasData=${data != null} pendingAction=${pendingAction != null}")
    // Even without a pending action (e.g. the screen was recreated), a granted consent should start a scan.
    val action = pendingAction ?: { t: String -> scanWith(t) }
    pendingAction = null
    viewModelScope.launch {
      try {
        val result = Identity.getAuthorizationClient(getApplication<Application>()).getAuthorizationResultFromIntent(data)
        Log.i(TAG, "consent result: hasToken=${result.accessToken != null} scopes=${result.grantedScopes}")
        if (DRIVE_SCOPE !in result.grantedScopes) {
          val msg = "Drive access wasn't allowed. On Google's screen, tick \"See, edit, create and delete all of your Google Drive files\"."
          _state.update { it.copy(busy = false, progress = "", error = msg) }
          events.send(DriveEvent.Message(msg))
          return@launch
        }
        onToken(result.accessToken, action)
      } catch (e: Exception) {
        Log.w(TAG, "User cancelled or authorization failed", e)
        val msg = when {
          e.message?.contains("UNREGISTERED_ON_API_CONSOLE") == true ->
            "Google Drive isn't registered for this app build yet. Add an Android OAuth client in Google Cloud (see docs/GOOGLE_DRIVE_SETUP.md)."
          e is ApiException && e.statusCode == 16 -> "Sign-in cancelled."
          else -> "Google Drive access was not granted."
        }
        events.send(DriveEvent.Message(msg))
        _state.update { it.copy(busy = false, error = msg.takeIf { m -> m.contains("registered") }) }
      }
    }
  }

  private suspend fun onToken(accessToken: String?, action: suspend (String) -> Unit, isRetry: Boolean = false) {
    if (accessToken == null) {
      events.send(DriveEvent.Message("Couldn't get Google Drive access."))
      return
    }
    token = accessToken
    settings.setDriveLinked(true)
    try {
      action(accessToken)
    } catch (e: DriveAuthException) {
      // Google Play services caches access tokens and can hand back one that expired or was revoked
      // (e.g. after Unlink). Evict it from the cache and retry once with a fresh token.
      token = null
      clearCachedToken(accessToken)
      if (!isRetry && e.message?.contains("expired") == true) {
        Log.i(TAG, "Drive token rejected (401); cleared cache, retrying once")
        withToken(isRetry = true, action = action)
        return
      }
      Log.w(TAG, "Drive request failed after retry: ${e.message}")
      _state.update { it.copy(busy = false, error = e.message) }
      events.send(DriveEvent.Message("${e.message}. Tap Link Drive to sign in again."))
    }
  }

  /** Removes a dead token from Google Play services' cache so the next authorize() mints a new one. */
  private suspend fun clearCachedToken(accessToken: String) {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      runCatching { com.google.android.gms.auth.GoogleAuthUtil.clearToken(getApplication(), accessToken) }
        .onFailure { Log.w(TAG, "clearToken failed", it) }
    }
  }

  private suspend fun authorize(): AuthorizationResult = suspendCancellableCoroutine { cont ->
    Identity.getAuthorizationClient(getApplication<Application>())
      .authorize(request())
      .addOnSuccessListener { cont.resume(it) }
      .addOnFailureListener { cont.resumeWithException(it) }
  }

  // ---------------------------------------------------------------- actions

  /** Always lets the user pick the account (Google would otherwise reuse the last one silently). */
  fun link() {
    viewModelScope.launch { events.send(DriveEvent.ChooseAccount) }
  }

  fun onAccountChosen(name: String?) {
    Log.i(TAG, "account picker returned: chosen=${name != null}")
    if (name.isNullOrBlank()) {
      viewModelScope.launch { events.send(DriveEvent.Message("No Google account selected.")) }
      return
    }
    viewModelScope.launch {
      if (name != account) {
        // Switching accounts: drop everything that belonged to the previous one.
        token?.let { clearCachedToken(it) }
        token = null
        _state.update { DriveUiState(linked = it.linked) }
      }
      account = name
      settings.setDriveAccount(name)
      scan()
    }
  }

  fun scan() {
    _state.update { it.copy(busy = true, error = null, progress = "Connecting to Google Drive…") }
    withToken { t -> scanWith(t) }
  }

  private suspend fun scanWith(t: String) {
    run {
      val result = repo.scan(t) { p -> _state.update { it.copy(progress = p) } }
      Log.i(TAG, "scan done: photos=${result.photoCount} videos=${result.videoCount} cleanupItems=${result.items.size} " +
        "quotaUsed=${result.quota?.usedBytes} inDrive=${result.quota?.driveBytes}")
      val previous = _state.value.items.filter { it.isSelected }.map { it.id }.toSet()
      _state.update {
        it.copy(
          busy = false,
          scanned = true,
          quota = result.quota,
          items = result.items.map { f -> if (f.id in previous) f.copy(isSelected = true) else f },
          photoCount = result.photoCount,
          videoCount = result.videoCount,
          mediaBytes = result.mediaBytes,
          fingerprints = result.fingerprints,
          onDrive = null,
          progress = ""
        )
      }
      findOnDrive()
    }
  }

  fun toggle(id: String) = _state.update { s ->
    s.copy(items = s.items.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it })
  }

  fun selectAll(category: FileCategory, select: Boolean) = _state.update { s ->
    s.copy(items = s.items.map { if (it.category == category && !(select && it.isOriginal)) it.copy(isSelected = select) else it })
  }

  fun removeSelected(permanently: Boolean) {
    val selected = _state.value.items.filter { it.isSelected && it.remoteId != null }
    if (selected.isEmpty()) return
    _state.update { it.copy(busy = true, progress = "Removing ${selected.size} files from Drive…") }
    withToken { t ->
      val done = repo.remove(t, selected.mapNotNull { it.remoteId }, permanently).toSet()
      val removed = selected.filter { it.remoteId in done }
      val bytes = removed.sumOf { it.fileSizeBytes }
      _state.update { s ->
        val left = s.items.filter { it.remoteId !in done }
        val dupCounts = left.filter { it.category == FileCategory.DUPLICATE }.groupingBy { it.groupTag }.eachCount()
        s.copy(
          busy = false,
          progress = "",
          items = left.filter { it.category != FileCategory.DUPLICATE || (dupCounts[it.groupTag] ?: 0) > 1 }
        )
      }
      if (removed.isNotEmpty()) {
        deps.database.historyDao().insert(
          CleanupHistoryEntity(
            timestampMillis = System.currentTimeMillis(),
            itemsCount = removed.size,
            bytesFreed = bytes,
            description = (if (permanently) "Deleted from Google Drive" else "Moved to Google Drive trash")
          )
        )
      }
      val failed = selected.size - removed.size
      events.send(
        DriveEvent.Message(
          (if (permanently) "Freed ${Formatters.size(bytes)} on Google Drive."
          else "Moved ${removed.size} files (${Formatters.size(bytes)}) to Drive trash. Empty the trash to free quota.") +
            if (failed > 0) " $failed failed." else ""
        )
      )
      _state.update { it.copy(quota = repo.quota(t) ?: it.quota) }
    }
  }

  /**
   * Backs up phone files to "StorIQ Backup" on Drive, one by one. [onVerified] gets the ids whose
   * upload Drive confirmed (same size and MD5), so only those are offered for deletion.
   */
  fun backupThenFree(files: List<FileItem>, onVerified: (List<String>) -> Unit) {
    if (files.isEmpty() || _state.value.busy) return
    val total = files.sumOf { it.fileSizeBytes }.coerceAtLeast(1)
    _state.update { it.copy(busy = true, progress = "Preparing backup…") }
    withToken { t ->
      val quota = repo.quota(t)
      if (quota != null && quota.limitBytes > 0 && quota.limitBytes - quota.usedBytes < total) {
        _state.update { it.copy(busy = false, progress = "") }
        events.send(DriveEvent.Message("Not enough Drive space: ${Formatters.size(total)} needed, ${Formatters.size(quota.limitBytes - quota.usedBytes)} free."))
        return@withToken
      }
      val folder = repo.backupFolder(t)
      val resolver = getApplication<Application>().contentResolver
      val ok = mutableListOf<String>()
      var doneBytes = 0L
      files.forEachIndexed { i, f ->
        val verified = repo.upload(t, resolver, f, folder) { sent ->
          val pct = ((doneBytes + sent) * 100 / total).toInt()
          _state.update { it.copy(progress = "Backing up ${i + 1} of ${files.size} · $pct%") }
        }
        doneBytes += f.fileSizeBytes
        if (verified) ok += f.id
      }
      _state.update { it.copy(busy = false, progress = "", quota = repo.quota(t) ?: it.quota) }
      val failed = files.size - ok.size
      events.send(
        DriveEvent.Message(
          "Backed up ${ok.size} file${if (ok.size == 1) "" else "s"} to \"StorIQ Backup\" on Drive." +
            (if (failed > 0) " $failed couldn't be checked, so they stay on the phone." else "") +
            (if (ok.isNotEmpty()) " Confirm to free the space on your phone." else "")
        )
      )
      if (ok.isNotEmpty()) onVerified(ok)
    }
  }

  /**
   * Phone photos and videos whose exact bytes are already on Drive (same size, same MD5 fingerprint),
   * so the phone copy can go. Only files whose size matches a Drive file are read.
   */
  fun findOnDrive() {
    val prints = _state.value.fingerprints
    if (prints.isEmpty() || _state.value.checkingPhone) return
    _state.update { it.copy(checkingPhone = true) }
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
      val found = runCatching { phoneCopiesOnDrive(prints) }.onFailure { Log.w(TAG, "Phone check failed", it) }.getOrDefault(emptyList())
      _state.update { it.copy(onDrive = found, checkingPhone = false) }
    }
  }

  private fun phoneCopiesOnDrive(prints: Map<Long, Set<String>>): List<FileItem> {
    val resolver = getApplication<Application>().contentResolver
    val out = mutableListOf<FileItem>()
    listOf(
      android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false,
      android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true
    ).forEach { (base, video) ->
      val cols = arrayOf(
        android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.SIZE,
        android.provider.MediaStore.MediaColumns.DISPLAY_NAME, android.provider.MediaStore.MediaColumns.MIME_TYPE,
        android.provider.MediaStore.MediaColumns.DATE_MODIFIED
      )
      resolver.query(base, cols, null, null, null)?.use { c ->
        while (c.moveToNext()) {
          val size = c.getLong(1)
          val wanted = prints[size] ?: continue
          val uri = android.content.ContentUris.withAppendedId(base, c.getLong(0))
          val md5 = runCatching {
            resolver.openInputStream(uri)?.use { input ->
              val d = java.security.MessageDigest.getInstance("MD5")
              val buf = ByteArray(1 shl 16)
              while (true) { val n = input.read(buf); if (n < 0) break; d.update(buf, 0, n) }
              d.digest().joinToString("") { "%02x".format(it) }
            }
          }.getOrNull() ?: continue
          if (md5 !in wanted) continue
          val modified = c.getLong(4) * 1000
          out += FileItem(
            id = uri.toString(), title = c.getString(2).orEmpty(),
            category = if (video) FileCategory.LARGE_VIDEO else FileCategory.LARGE_PHOTO,
            fileSize = Formatters.size(size), fileSizeBytes = size, date = Formatters.date(modified),
            groupTag = "Already on Drive", uri = uri, mimeType = c.getString(3).orEmpty(), dateMillis = modified,
            source = com.storiq.app.data.FileSource.MEDIA_STORE
          )
        }
      }
    }
    return out.sortedByDescending { it.fileSizeBytes }
  }

  fun emptyTrash() {
    _state.update { it.copy(busy = true, progress = "Emptying Drive trash…") }
    withToken { t ->
      val ok = repo.emptyTrash(t)
      _state.update { it.copy(busy = false, progress = "", quota = repo.quota(t) ?: it.quota) }
      events.send(DriveEvent.Message(if (ok) "Drive trash emptied." else "Couldn't empty Drive trash."))
    }
  }

  fun unlink() {
    viewModelScope.launch {
      token?.let { repo.revoke(it); clearCachedToken(it) }
      token = null
      // Forget the remembered Google account so the next Link shows the account list again.
      runCatching {
        suspendCancellableCoroutine<Unit> { cont ->
          Identity.getSignInClient(getApplication<Application>()).signOut()
            .addOnCompleteListener { cont.resume(Unit) }
        }
      }
      account = null
      settings.setDriveAccount(null)
      settings.setDriveLinked(false)
      _state.value = DriveUiState()
      events.send(DriveEvent.Message("Google Drive unlinked."))
    }
  }

  fun currentToken(): String? = token

  private companion object {
    const val TAG = "DriveViewModel"
    /** Full Drive scope is required to delete files the app didn't create. */
    const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive"
  }
}
