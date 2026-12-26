package com.danyt.meerkat.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.GlassBackdrop
import com.danyt.meerkat.core.design.MatchSystemBars
import com.danyt.meerkat.core.design.MeasuredWindow
import com.danyt.meerkat.core.settings.ThemeMode

/** The app's only activity. Applies the saved theme and hosts the navigation graph. */
class MainActivity : ComponentActivity() {
    // The SSH session whose notification was tapped, until its screen is there.
    private var requestedSession by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestedSession = intent.getStringExtra(EXTRA_SSH_SESSION)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The activity has a function for this too. That one also sets the bars back whenever the device is turned, and
        // by the system's theme instead of the app's.
        WindowCompat.enableEdgeToEdge(window)
        super.onCreate(savedInstanceState)
        // Not again when Android starts the activity anew, as it does when the system's language changes.
        if (savedInstanceState == null) requestedSession = intent.getStringExtra(EXTRA_SSH_SESSION)
        val container = (application as MeerkatApp).container

        setContent {
            val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
            // Draw nothing until settings are read (a few milliseconds), so the wrong theme never flashes.
            val current = settings ?: return@setContent
            val dark = when (current.themeMode) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }

            AppTheme(
                darkTheme = dark,
                accent = Color(current.accentColor),
                monochrome = current.monochrome,
                animationsEnabled = current.animationsEnabled,
                blurEnabled = current.blurEnabled,
                fadeColorChanges = true,
            ) {
                MatchSystemBars()
                MeasuredWindow {
                    GlassBackdrop {
                        AppNavHost(
                            container = container,
                            initialSettings = remember { current },
                            requestedSession = requestedSession,
                            onSessionShown = { requestedSession = null },
                        )
                    }
                }
            }
        }
    }

    companion object {
        /** The id of the SSH session to show. One that is not there leads back to the first screen. */
        const val EXTRA_SSH_SESSION = "ssh_session"
    }
}
