package com.danyt.meerkat.core.permission

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Whether the device has a screen lock, so that there is something to tell its owner by. */
fun hasScreenLock(context: Context): Boolean =
    context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/**
 * Returns a function that has Android find out whether the device's owner is there: by fingerprint, by face, or with
 * the screen lock. It takes a title and a line that says what for. [onResult] then gets whether they confirmed.
 *
 * After that the keys that Android only lets the owner use can be used for some seconds. When the screen goes away
 * while Android asks, as when the device is turned, there is no result; the next one has to ask again.
 */
@Composable
fun rememberOwnerCheck(onResult: (confirmed: Boolean) -> Unit): (title: String, message: String) -> Unit {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    // Before Android 11 it is a screen of the system's own, which stays when the device is turned.
    var screenOpen by rememberSaveable { mutableStateOf(false) }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        screenOpen = false
        currentOnResult(result.resultCode == Activity.RESULT_OK)
    }
    val prompt = remember { OwnerPrompt() }
    DisposableEffect(prompt) { onDispose(prompt::cancel) }
    return { title, message ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            prompt.show(context, title, message) { currentOnResult(it) }
        } else if (!screenOpen) {
            @Suppress("DEPRECATION") // Its successor takes a fingerprint or the screen lock only from Android 11 on.
            val intent = context.getSystemService(KeyguardManager::class.java)
                ?.createConfirmDeviceCredentialIntent(title, message)
            if (intent == null) {
                currentOnResult(false)
            } else {
                screenOpen = true
                screen.launch(intent)
            }
        }
    }
}

/** Android's own dialog for fingerprint, face, and screen lock. */
private class OwnerPrompt {
    private var showing: CancellationSignal? = null

    @RequiresApi(Build.VERSION_CODES.R)
    fun show(context: Context, title: String, message: String, onResult: (Boolean) -> Unit) {
        cancel()
        val signal = CancellationSignal()
        showing = signal
        fun finish(confirmed: Boolean) {
            // One that was cancelled here has nothing to say any more.
            if (showing !== signal) return
            showing = null
            onResult(confirmed)
        }
        BiometricPrompt.Builder(context)
            .setTitle(title)
            .setSubtitle(message)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .setConfirmationRequired(false)
            .build()
            .authenticate(
                signal,
                context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = finish(true)
                    override fun onAuthenticationError(code: Int, text: CharSequence?) = finish(false)
                },
            )
    }

    fun cancel() {
        val signal = showing
        showing = null
        signal?.cancel()
    }
}
