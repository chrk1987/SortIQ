package com.storiq.app.security

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * App lock backed by the device's own screen lock (fingerprint / face / PIN / pattern / password).
 * StorIQ never sees or stores the credential; Android verifies it.
 */
object AppLock {
  private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

  /** Re-lock if the app was in the background longer than this. */
  const val RELOCK_AFTER_MS = 30_000L

  fun isDeviceSecure(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

  fun canAuthenticate(context: Context): Boolean =
    isDeviceSecure(context) &&
      BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

  fun authenticate(
    activity: FragmentActivity,
    title: String = "Unlock StorIQ",
    subtitle: String = "Use your screen lock to continue",
    onSuccess: () -> Unit,
    onError: (String) -> Unit = {}
  ) {
    val prompt = BiometricPrompt(
      activity,
      ContextCompat.getMainExecutor(activity),
      object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onError(errString.toString())
      }
    )
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle(title)
      .setSubtitle(subtitle)
      .setAllowedAuthenticators(AUTHENTICATORS)
      .build()
    prompt.authenticate(info)
  }
}
