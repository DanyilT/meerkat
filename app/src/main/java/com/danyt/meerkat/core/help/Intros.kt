package com.danyt.meerkat.core.help

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.BuildConfig
import com.danyt.meerkat.core.design.InfoDialog
import com.danyt.meerkat.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Whether introductions are switched on, and which screens have already shown theirs.
 *
 * @property enabled the Settings switch for introductions and their info buttons.
 * @property seen keys of the screens whose introduction the user has acknowledged.
 */
data class IntroState(val enabled: Boolean, val seen: Set<String>)

/**
 * Keeps track of the one-time introductions that explain each screen to a new user.
 *
 * It lives for the whole app, so every screen reads the same state.
 */
class Intros(private val repository: SettingsRepository, private val scope: CoroutineScope) {
    /** The current state. */
    val state: StateFlow<IntroState> = repository.state(scope) { IntroState(it.introsEnabled, it.seenIntros) }

    /** Records that the introductions with these [keys] need not open by themselves any more. */
    fun markSeen(keys: Set<String>) {
        scope.launch { repository.markIntrosSeen(keys) }
    }
}

/**
 * One screen's introduction.
 *
 * @property enabled whether to show the info button that reopens the introduction.
 * @property visible whether the introduction is on screen now.
 * @property firstTime true when it opened by itself for a new user.
 * @property notice counts it as seen, but leaves it open.
 */
@Stable
class IntroHandle(
    val enabled: Boolean,
    val visible: Boolean,
    val firstTime: Boolean,
    val open: () -> Unit,
    val close: () -> Unit,
    val notice: () -> Unit,
)

/**
 * Connects a screen to its introduction, stored under [key].
 *
 * @param after the introduction that comes before this one, or null. Until the user has seen that, this one does not
 *   open by itself.
 * @param instead another one that nobody needs after this one.
 */
@Composable
fun rememberIntro(intros: Intros, key: String, after: String? = null, instead: String? = null): IntroHandle {
    val state by intros.state.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf(false) }
    // Set on close, so the dialog goes away at once instead of waiting for the "seen" mark to be saved.
    var dismissed by rememberSaveable { mutableStateOf(false) }
    // Saved, and it can be taken back in Settings.
    LaunchedEffect(key in state.seen) { if (key in state.seen) dismissed = false }
    val firstTime = !dismissed && state.run { enabled && key !in seen && (after == null || after in seen) }
    fun leave(open: Boolean) {
        opened = open
        if (firstTime) {
            dismissed = true
            intros.markSeen(setOfNotNull(key, instead))
        }
    }
    return IntroHandle(
        enabled = state.enabled,
        visible = firstTime || opened,
        firstTime = firstTime,
        open = { opened = true },
        close = { leave(open = false) },
        notice = { leave(open = true) },
    )
}

/**
 * Shows a screen's introduction while its [handle] says so. However it is closed, the first showing counts as
 * seen and does not open by itself again.
 */
@Composable
fun IntroDialog(handle: IntroHandle, title: String, content: @Composable ColumnScope.() -> Unit) {
    if (handle.visible) InfoDialog(title, onDismiss = handle.close, content = content)
}

/** Keys under which each screen's introduction is remembered. They are stored, so they must not change. */
object IntroKeys {
    const val HOME = "home"

    /** What this version has brought. Only for those who had an earlier one: the welcome window counts for both. */
    const val NEWS = "news.${BuildConfig.VERSION_CODE}"

    /** Where the button to edit the dashboard is. */
    const val EDIT_DASHBOARD = "home.edit"
    const val LAN = "lan"
    const val PORTS = "ports"
    const val REPORTS = "reports"
    const val HOTSPOT = "hotspot"
    const val NEARBY = "nearby"
    const val SSH = "ssh"
    const val TERMINAL = "terminal"
    const val TOOLS = "tools"
    const val DEVICE = "tools.device"
    const val SPEED = "tools.speed"
    const val PING = "tools.ping"
    const val TRACEROUTE = "tools.traceroute"
    const val DNS = "tools.dns"
    const val WAKE = "tools.wol"
    const val WHOIS = "tools.whois"
    const val TELNET = "tools.telnet"
    const val NETCAT = "tools.netcat"
}
