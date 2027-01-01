package com.danyt.meerkat.feature.terminal

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.toArgb
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AccentPresets
import com.danyt.meerkat.core.design.deviceSupportsBlur
import com.danyt.meerkat.core.help.Version
import com.danyt.meerkat.core.links.RecentHosts
import com.danyt.meerkat.core.links.dnsServerError
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.net.MAX_DNS_SERVERS
import com.danyt.meerkat.core.net.addressOf
import com.danyt.meerkat.core.net.dnsServerAt
import com.danyt.meerkat.core.net.hasRoomFor
import com.danyt.meerkat.core.net.holds
import com.danyt.meerkat.core.net.parseScopeRange
import com.danyt.meerkat.core.net.with
import com.danyt.meerkat.core.net.without
import com.danyt.meerkat.core.reports.formatReportDate
import com.danyt.meerkat.core.settings.AppFont
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.MAX_AUTHORIZED_RANGES
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.SearchBarPlace
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.ThemeMode
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.misused
import com.danyt.meerkat.core.storage.CacheManager
import com.danyt.meerkat.core.storage.formatBytes
import kotlinx.coroutines.flow.first

/**
 * "settings": everything that can be set in the app, on one page.
 *
 * @param nearbyRoute the route of the Nearby tool, and [nearbyTabs] the names of its tabs.
 */
class SettingsCommand(
    private val settings: SettingsRepository,
    private val makers: MakerList,
    private val cache: CacheManager,
    private val recentHosts: RecentHosts,
    private val nearbyRoute: String,
    private val nearbyTabs: List<String>,
) : ShellCommand(
    name = "settings",
    group = CommandGroup.Device,
    summary = R.string.shell_settings,
    usage = listOf("settings", "settings theme", "settings theme dark"),
    about = R.string.shell_settings_about,
) {
    override val isRepeated: Boolean get() = false

    /**
     * Something that can be set.
     *
     * @property choices what it can be set to. Such as "add 10.0.0.0/8" is an example.
     * @property show what it is set to now, in a word or two.
     * @property change sets it to the words after its name.
     */
    private class Setting(
        val name: String,
        @param:StringRes val about: Int,
        val choices: List<String>,
        val show: suspend ShellCall.(AppSettings) -> String,
        val change: suspend ShellCall.(List<String>) -> Unit,
    )

    /** A setting that is on or off. */
    private fun toggle(
        name: String,
        @StringRes about: Int,
        isOn: (AppSettings) -> Boolean,
        turn: suspend ShellCall.(on: Boolean) -> Unit,
    ) = Setting(
        name = name,
        about = about,
        choices = OnOff,
        show = { if (isOn(it)) ON else OFF },
        change = { words -> turn(choice(words, OnOff) == ON) },
    )

    private val all = listOf(
        Setting(
            name = "main",
            about = R.string.settings_main_screen_about,
            choices = MainScreen.entries.map { it.word },
            show = { it.mainScreen.word },
            change = { words ->
                val wanted = choice(words, MainScreen.entries.map { it.word })
                settings.setMainScreen(MainScreen.entries.first { it.word == wanted })
            },
        ),
        Setting(
            name = "theme",
            about = R.string.shell_settings_theme,
            choices = ThemeMode.entries.map { it.word },
            show = { it.themeMode.word },
            change = { words ->
                val wanted = choice(words, ThemeMode.entries.map { it.word })
                settings.setThemeMode(ThemeMode.entries.first { it.word == wanted })
            },
        ),
        Setting(
            name = "font",
            about = R.string.settings_font_footer,
            choices = AppFont.entries.map { it.word },
            show = { it.font.word },
            change = { words ->
                val wanted = choice(words, AppFont.entries.map { it.word })
                settings.setFont(AppFont.entries.first { it.word == wanted })
            },
        ),
        Setting(
            name = "accent",
            about = R.string.shell_settings_accent,
            choices = AccentPresets.map { hex(it.toArgb()) } + MONO,
            show = { if (it.monochrome) MONO else hex(it.accentColor) },
            change = { words -> setAccent(words) },
        ),
        toggle("animations", R.string.settings_animations_about, { it.animationsEnabled }) {
            settings.setAnimationsEnabled(it)
        },
        toggle("blur", R.string.settings_blur_about, { it.blurEnabled && deviceSupportsBlur }) { on ->
            if (on && !deviceSupportsBlur) throw ShellException(R.string.shell_settings_no_blur)
            settings.setBlurEnabled(on)
        },
        Setting(
            name = "search",
            about = R.string.shell_settings_search,
            choices = SearchBarPlace.entries.map { it.word },
            show = { it.searchBar.word },
            change = { words ->
                val wanted = choice(words, SearchBarPlace.entries.map { it.word })
                settings.setSearchBar(SearchBarPlace.entries.first { it.word == wanted })
            },
        ),
        toggle("homesearch", R.string.shell_settings_homesearch, { it.searchOnDashboard }) {
            settings.setSearchOnDashboard(it)
        },
        Setting(
            name = "nearby",
            about = R.string.shell_settings_nearby,
            choices = nearbyTabs + AppSettings.LAST_TAB,
            show = { it.startTabs[nearbyRoute] ?: nearbyTabs.first() },
            change = { words -> settings.setStartTab(nearbyRoute, choice(words, nearbyTabs + AppSettings.LAST_TAB)) },
        ),
        Setting(
            name = "ranges",
            about = R.string.scope_footer,
            choices = listOf("add 10.0.0.0/8", "remove 10.0.0.0/8"),
            show = { it.authorizedRanges.joinToString("\n").ifEmpty { text(R.string.shell_settings_none) } },
            change = { words -> changeRanges(words) },
        ),
        Setting(
            name = "dns",
            about = R.string.shell_settings_dns,
            choices = listOf("add 192.168.1.5 pi-hole", "remove 192.168.1.5"),
            show = { now ->
                now.dnsServers.joinToString("\n") { listOf(it.address, it.name).joinToString("  ").trim() }
                    .ifEmpty { text(R.string.shell_settings_none) }
            },
            change = { words -> changeDnsServers(words) },
        ),
        Setting(
            name = "makers",
            about = R.string.maker_list_footer,
            choices = listOf(DOWNLOAD, DELETE),
            show = { makerStatus() },
            change = { words -> changeMakers(words) },
        ),
        toggle("history", R.string.settings_history_footer, { it.keepsCommandHistory }) { on ->
            if (!on && settings.latest.keepsCommandHistory) {
                say(text(R.string.settings_history_off_message))
                if (!agrees(text(R.string.settings_history_off_title))) return@toggle
            }
            settings.setKeepsCommandHistory(on)
            if (!on) desk.history.forgetStored()
        },
        toggle("hosts", R.string.settings_recent_footer, { it.keepsRecentHosts }) { on ->
            settings.setKeepsRecentHosts(on)
            if (!on) recentHosts.clear()
        },
        toggle("cloudflare", R.string.shell_settings_cloudflare, { it.speedTestConsent }) { on ->
            if (!on || agreesToSpeedTest()) settings.setSpeedTestConsent(on)
        },
        toggle("cards", R.string.settings_card_details_footer, { it.showCardDetails }) { on ->
            if (on) {
                say(text(R.string.settings_card_details_footer))
                if (!agrees(text(R.string.shell_agree))) return@toggle
                say(text(R.string.shell_nfc_card))
            }
            settings.setShowCardDetails(on)
        },
        Setting(
            name = "intros",
            about = R.string.shell_settings_intros,
            choices = OnOff + AGAIN,
            show = { if (it.introsEnabled) ON else OFF },
            change = { words ->
                when (choice(words, OnOff + AGAIN)) {
                    AGAIN -> settings.resetIntros()
                    else -> settings.setIntrosEnabled(words.single().lowercase() == ON)
                }
            },
        ),
        Setting(
            name = "cache",
            about = R.string.settings_storage_footer,
            choices = listOf(CLEAR),
            show = { formatBytes(cache.sizeBytes()) },
            change = { words ->
                choice(words, listOf(CLEAR))
                say(text(R.string.cache_cleared_message, formatBytes(cache.clear())))
            },
        ),
    )

    override suspend fun run(call: ShellCall): Int {
        val words = call.arguments().rest
        val name = words.firstOrNull()?.lowercase()
        if (name == null) {
            call.list()
            return ShellStatus.OK
        }
        val setting = all.firstOrNull { it.name == name }
            ?: throw misused(R.string.shell_settings_unknown, name, all.joinToString(", ") { it.name })
        if (words.size == 1) {
            call.explain(setting)
        } else {
            setting.change(call, words.drop(1))
            call.facts(listOf(setting.name to setting.show(call, settings.settings.first())))
        }
        return ShellStatus.OK
    }

    private suspend fun ShellCall.list() {
        val now = settings.settings.first()
        facts(all.map { it.name to it.show(this, now) })
        line()
        say(text(R.string.shell_settings_hint), ::dim)
    }

    private suspend fun ShellCall.explain(setting: Setting) {
        facts(listOf(setting.name to setting.show(this, settings.settings.first())))
        line()
        say(text(setting.about))
        line()
        setting.choices.forEach { line("  " + bold("$name ${setting.name} $it")) }
    }

    /** The one of [words] that has to be there, if it is among [choices]. Ends the command when it is not. */
    private fun choice(words: List<String>, choices: List<String>): String {
        words.getOrNull(1)?.let { throw misused(R.string.shell_too_many, it) }
        val word = words.first()
        return choices.firstOrNull { it.equals(word, ignoreCase = true) }
            ?: throw misused(R.string.shell_settings_bad, word, choices.joinToString(", "))
    }

    private suspend fun setAccent(words: List<String>) {
        val color = words.singleOrNull()?.removePrefix("#")?.takeIf(HexColor::matches)?.toInt(16)
        if (color != null) {
            settings.setAccent(color, monochrome = false)
        } else {
            val word = words.first()
            if (!word.equals(MONO, ignoreCase = true)) throw misused(R.string.shell_settings_no_color, word)
            choice(words, listOf(MONO))
            settings.setAccent(settings.settings.first().accentColor, monochrome = true)
        }
    }

    private suspend fun changeRanges(words: List<String>) {
        val ranges = settings.settings.first().authorizedRanges
        val range = words.drop(1).joinToString("")
        when (choice(words.take(1), listOf(ADD, REMOVE))) {
            ADD -> {
                if (parseScopeRange(range) == null) throw ShellException(R.string.scope_add_error)
                if (ranges.size >= MAX_AUTHORIZED_RANGES && range !in ranges) {
                    throw ShellException(R.string.scope_full, MAX_AUTHORIZED_RANGES)
                }
                settings.setAuthorizedRanges(ranges + range)
            }
            else -> {
                if (range !in ranges) throw ShellException(R.string.shell_settings_no_range, range)
                settings.setAuthorizedRanges(ranges - range)
            }
        }
    }

    private suspend fun changeDnsServers(words: List<String>) {
        val address = words.getOrNull(1).orEmpty()
        when (choice(words.take(1), listOf(ADD, REMOVE))) {
            ADD -> {
                val server = dnsServerAt(address, words.drop(2).joinToString(" "))
                    ?: throw ShellException(dnsServerError(address))
                if (!settings.settings.first().dnsServers.hasRoomFor(server)) {
                    throw ShellException(R.string.dns_servers_full, MAX_DNS_SERVERS)
                }
                settings.changeDnsServers { it.with(server) }
            }
            else -> {
                val known = settings.settings.first().dnsServers
                val saved = known.addressOf(words.drop(1).joinToString(" "))
                if (!known.holds(saved)) throw ShellException(R.string.shell_settings_no_range, saved)
                settings.changeDnsServers { it.without(saved) }
            }
        }
    }

    private suspend fun ShellCall.changeMakers(words: List<String>) {
        if (choice(words, listOf(DOWNLOAD, DELETE)) == DELETE) {
            makers.delete()
            return
        }
        progress(text(R.string.maker_list_downloading))
        val worked = stoppable { makers.download() }
        progress(null)
        if (!worked) throw ShellException(R.string.maker_list_failed)
    }

    private suspend fun ShellCall.makerStatus(): String {
        makers.load()
        val status = makers.status.value
        val count = status.count ?: return text(R.string.shell_settings_none)
        return text(
            R.string.maker_list_info,
            resources.getQuantityString(R.plurals.maker_list_count, count, count),
            formatReportDate(status.downloadedAt ?: 0),
            formatBytes(status.sizeBytes ?: 0),
        )
    }

    override fun suggest(words: List<String>, known: KnownNames): List<String> = when (words.size) {
        1 -> all.map { it.name }
        // Of "add 10.0.0.0/8" only the first word: the rest is an example.
        2 -> all.firstOrNull { it.name == words[1] }?.choices.orEmpty().map { it.substringBefore(' ') }
        else -> emptyList()
    }

    private companion object {
        const val ON = "on"
        const val OFF = "off"
        val OnOff = listOf(ON, OFF)
        const val AGAIN = "again"
        const val MONO = "mono"
        const val ADD = "add"
        const val REMOVE = "remove"
        const val DOWNLOAD = "download"
        const val DELETE = "delete"
        const val CLEAR = "clear"
        val HexColor = Regex("[0-9a-fA-F]{6}")
        val Enum<*>.word: String get() = name.lowercase()

        /** A color without a "#", which would begin a comment on the command line. */
        fun hex(argb: Int): String = "%06X".format(argb and 0xFFFFFF)
    }
}

/**
 * "about": what this app is.
 *
 * @param facts its version, its license, and the like, as labels and values.
 * @param links pages about it on the web, as labels and addresses.
 */
class AboutCommand(
    private val facts: List<Pair<Int, String>>,
    private val links: List<Pair<Int, String>>,
    private val versions: List<Version>,
) : ShellCommand(
    name = "about",
    group = CommandGroup.Device,
    summary = R.string.shell_about,
    usage = listOf("about", "about news"),
    about = R.string.shell_about_news,
) {
    override val isRepeated: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        val what = call.arguments().apply { atMost(1) }.rest.firstOrNull()
        when (what?.lowercase()) {
            null -> facts(call)
            NEWS -> news(call)
            else -> throw misused(R.string.shell_about_unknown, what)
        }
        return ShellStatus.OK
    }

    override fun suggest(words: List<String>, known: KnownNames): List<String> =
        if (words.size == 1) listOf(NEWS) else emptyList()

    private suspend fun news(call: ShellCall) = versions.forEachIndexed { index, version ->
        if (index > 0) call.line()
        call.line(call.bold(version.name) + "  " + call.dim(call.text(version.about)))
        version.news.forEach { call.line("- ${call.text(it.title)}: ${call.text(it.text)}") }
    }

    private suspend fun facts(call: ShellCall) {
        call.line(call.bold(call.text(R.string.app_title)))
        call.facts(facts.map { (label, value) -> call.text(label) to value })
        links.forEach { (label, address) ->
            call.line()
            call.line(call.dim(call.text(label)))
            // On a line of its own, where it can be selected in one piece.
            call.line(address)
        }
    }

    private companion object {
        const val NEWS = "news"
    }
}
