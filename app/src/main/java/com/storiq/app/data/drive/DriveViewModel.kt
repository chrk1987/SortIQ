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
  val error: String? = null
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
  private var pendingAction: (suspend (String) -> Unit)? = null

  init {
    viewModelScope.launch {
      settings.settings.collect { s ->
        _state.update { it.copy(linked = s.driveLinked) }
      }
    }
  }

  private val request: AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
    .build()

  /** Runs [action] with a valid access token, asking the user to authorise if needed. */
  private fun withToken(action: suspend (String) -> Unit) {
    viewModelScope.launch {
      try {
        val result = authorize()
        if (result.hasResolution()) {
          pendingAction = action
          result.pendingIntent?.intentSender?.let { events.send(DriveEvent.Authorize(it)) }
        } else {
          onToken(result.accessToken, action)
        }
      } catch (e: ApiException) {
        Log.w(TAG, "Authorization failed", e)
        val msg = if (e.statusCode == 10 || e.statusCode == 17) {
          "Google Drive isn't configured for this build yet (OAuth client missing). See setup notes."
        } else "Google sign-in failed (${e.statusCode})."
        _state.update { it.copy(busy = false, error = msg) }
        events.send(DriveEvent.Message(msg))
      } catch (e: Exception) {
        Log.w(TAG, "Authorization failed", e)
        _state.update { it.copy(busy = false, error = e.localizedMessage) }
      }
    }
  }

  fun onAuthorizationResult(data: Intent?) {
    val action = pendingAction ?: return
    pendingAction = null
    viewModelScope.launch {
      try {
        val result = Identity.getAuthorizationClient(getApplication<Application>()).getAuthorizationResultFromIntent(data)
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

  private suspend fun onToken(accessToken: String?, action: suspend (String) -> Unit) {
    if (accessToken == null) {
      events.send(DriveEvent.Message("Couldn't get Google Drive access."))
      return
    }
    token = accessToken
    settings.setDriveLinked(true)
    try {
      action(accessToken)
    } catch (e: DriveAuthException) {
      // Token expired mid-session: drop it and retry once with a fresh one.
      token = null
      _state.update { it.copy(busy = false, error = e.message) }
      events.send(DriveEvent.Message("${e.message}. Tap again to retry."))
    }
  }

  private suspend fun authorize(): AuthorizationResult = suspendCancellableCoroutine { cont ->
    Identity.getAuthorizationClient(getApplication<Application>())
      .authorize(request)
      .addOnSuccessListener { cont.resume(it) }
      .addOnFailureListener { cont.resumeWithException(it) }
  }

  // ---------------------------------------------------------------- actions

  fun link() = scan()

  fun scan() {
    _state.update { it.copy(busy = true, error = null, progress = "Connecting to Google Drive…") }
    withToken { t ->
      val result = repo.scan(t) { p -> _state.update { it.copy(progress = p) } }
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
          progress = ""
        )
      }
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
      token?.let { repo.revoke(it) }
      token = null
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
