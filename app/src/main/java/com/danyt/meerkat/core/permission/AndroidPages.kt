package com.danyt.meerkat.core.permission

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** A page of Android's own settings that something in this app leads to. [actions] open it, the best one first. */
enum class AndroidPage(internal vararg val actions: String) {
    Wifi(Settings.ACTION_WIFI_SETTINGS),

    /** The switch for the normal hotspot. Android has no public way to it, so the common one is tried first. */
    Hotspot("android.settings.TETHER_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS),
    Bluetooth(Settings.ACTION_BLUETOOTH_SETTINGS),
    Nfc(Settings.ACTION_NFC_SETTINGS),
    Location(Settings.ACTION_LOCATION_SOURCE_SETTINGS),

    /** Where the screen lock is set. */
    Security(Settings.ACTION_SECURITY_SETTINGS),

    /** What Android says about this app, with its permissions. */
    App,
}

/** Opens [page], or Android's main settings on the rare device that does not have it. */
fun openAndroidPage(context: Context, page: AndroidPage) =
    if (page == AndroidPage.App) openAppSettings(context) else openSystemSettings(context, *page.actions)

/** Opens this app's page in system Settings, where the user can change its permissions. */
fun openAppSettings(context: Context) {
    val app = Uri.fromParts("package", context.packageName, null)
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

/**
 * Opens a system settings screen, such as [Settings.ACTION_BLUETOOTH_SETTINGS]: the first of [actions] that the device
 * has. Falls back to the main settings screen when it has none of them.
 */
fun openSystemSettings(context: Context, vararg actions: String) {
    for (action in actions.asList() + Settings.ACTION_SETTINGS) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next one.
        }
    }
}
