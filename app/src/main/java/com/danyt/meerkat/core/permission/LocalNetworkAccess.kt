package com.danyt.meerkat.core.permission

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.ConfirmDialog

/** Android 17 (API 37) put access to devices on the local network behind this runtime permission. */
private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private const val FIRST_API_WITH_PERMISSION = 37

/** True when the app may talk to devices on the local network. Always true before Android 17. */
fun hasLocalNetworkAccess(context: Context): Boolean =
    Build.VERSION.SDK_INT < FIRST_API_WITH_PERMISSION ||
        context.checkSelfPermission(ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/**
 * Returns a function to call right before a scan of the local network.
 *
 * When access is already there (or the Android version does not need it), [onResult] gets true at once.
 * Otherwise the system prompt is shown and [onResult] gets the user's answer. Android stops showing the prompt
 * after repeated refusals; the answer is then false straight away, and the caller should point the user to
 * [openAppSettings].
 */
@Composable
fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        currentOnResult(granted)
    }
    return {
        if (hasLocalNetworkAccess(context)) currentOnResult(true) else launcher.launch(ACCESS_LOCAL_NETWORK)
    }
}

/**
 * Returns a function that asks for local network access, which Android 17 wants for hosts on the local network, and
 * then calls [onGranted]. When the user says no, or Android no longer asks, a dialog explains it and leads to the
 * settings.
 */
@Composable
fun rememberLocalAccess(onGranted: () -> Unit): () -> Unit {
    val request = rememberLocalAccessRequest(onGranted)
    request.Refusal()
    return request.ask
}

/**
 * The same for something that is started on a sheet, which has to have the [LocalAccessRequest.Refusal] among its
 * content. Next to the sheet it would lie behind that once the device was turned, as the sheet is another one then.
 */
@Composable
fun rememberLocalAccessRequest(onGranted: () -> Unit): LocalAccessRequest {
    val refused = rememberSaveable { mutableStateOf(false) }
    val ask = rememberLocalNetworkRequest { granted -> if (granted) onGranted() else refused.value = true }
    return LocalAccessRequest(ask, refused)
}

/** @property ask asks for the access, and goes on when it is there. */
class LocalAccessRequest internal constructor(val ask: () -> Unit, private val refused: MutableState<Boolean>) {
    /** Explains what is missing, after the user has said no. */
    @Composable
    fun Refusal() {
        if (!refused.value) return
        val context = LocalContext.current
        ConfirmDialog(
            title = stringResource(R.string.lan_access_title),
            message = stringResource(R.string.tool_access_message),
            confirmLabel = stringResource(R.string.lan_access_open_settings),
            onConfirm = {
                refused.value = false
                openAppSettings(context)
            },
            onDismiss = { refused.value = false },
        )
    }
}
