package com.danyt.meerkat.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Runs [block] against a store backed by [file], then shuts the store down so the file can be reopened. */
    private fun withStore(file: File, block: suspend (DataStore<Preferences>) -> Unit) = runBlocking {
        val job = Job()
        val store = openSettings(CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            block(store)
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun newFile() = File(folder.root, "settings.preferences_pb")

    @Test
    fun `emits defaults when nothing is stored`() = withStore(newFile()) { store ->
        assertEquals(AppSettings(), SettingsRepository(store).settings.first())
    }

    @Test
    fun `a damaged file means the defaults, and can be written again`() {
        val file = newFile().apply { writeBytes(byteArrayOf(12, 34, 56, 78, 90)) }
        withStore(file) { store ->
            val repository = SettingsRepository(store)
            assertEquals(AppSettings(), repository.settings.first())
            repository.setThemeMode(ThemeMode.Dark)
        }
        withStore(file) { assertEquals(ThemeMode.Dark, SettingsRepository(it).settings.first().themeMode) }
    }

    @Test
    fun `a change that cannot be stored is only lost`() {
        // A folder in the place of the file cannot be written.
        val file = newFile().apply { mkdirs() }
        withStore(file) { SettingsRepository(it).setThemeMode(ThemeMode.Dark) }
    }

    @Test
    fun `tile sizes are changed together, and others stay`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        repository.setTileSizes(mapOf("lan" to "Small", "nearby?tab=wifi" to "Wide", "ports" to null))
        repository.setTileSizes(mapOf("lan" to null, "ssh" to "Small"))
        assertEquals(mapOf("nearby?tab=wifi" to "Wide", "ssh" to "Small"), repository.settings.first().tileSizes)
    }

    @Test
    fun `stores every setting`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)

        repository.setThemeMode(ThemeMode.Dark)
        repository.setAccent(0xFF34C759.toInt(), monochrome = true)
        repository.setAnimationsEnabled(false)
        repository.setBlurEnabled(false)

        val expected = AppSettings(
            themeMode = ThemeMode.Dark,
            accentColor = 0xFF34C759.toInt(),
            monochrome = true,
            animationsEnabled = false,
            blurEnabled = false,
        )
        assertEquals(expected, repository.settings.first())
    }

    @Test
    fun `settings survive reopening the store`() {
        val file = newFile()
        withStore(file) { store ->
            SettingsRepository(store).setThemeMode(ThemeMode.Light)
            SettingsRepository(store).setAccent(0xFFFF9500.toInt(), monochrome = false)
        }
        withStore(file) { store ->
            val settings = SettingsRepository(store).settings.first()
            assertEquals(ThemeMode.Light, settings.themeMode)
            assertEquals(0xFFFF9500.toInt(), settings.accentColor)
        }
    }

    @Test
    fun `what is known already is there from the start`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        repository.setThemeMode(ThemeMode.Dark)
        assertEquals("nothing has been read yet", ThemeMode.System, repository.latest.themeMode)
        repository.settings.first()
        assertEquals(ThemeMode.Dark, repository.latest.themeMode)
        // As a view model has it, whose screen opens later.
        val job = Job()
        val theme = repository.state(CoroutineScope(Dispatchers.Default + job)) { it.themeMode }
        assertEquals("not the default first", ThemeMode.Dark, theme.value)
        repository.setThemeMode(ThemeMode.Light)
        assertEquals("and it follows", ThemeMode.Light, withTimeout(5_000) { theme.first { it == ThemeMode.Light } })
        job.cancelAndJoin()
    }

    @Test
    fun `accent color is always stored opaque`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        repository.setAccent(0x00123456, monochrome = false)
        assertEquals(0xFF123456.toInt(), repository.settings.first().accentColor)
    }

    @Test
    fun `unknown theme value falls back to system`() = withStore(newFile()) { store ->
        store.edit { it[stringPreferencesKey("theme_mode")] = "Sepia" }
        assertEquals(ThemeMode.System, SettingsRepository(store).settings.first().themeMode)
    }

    @Test
    fun `dashboard tiles are null until chosen, then keep their order`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        assertEquals(null, repository.settings.first().dashboardTiles)

        repository.setDashboardTiles(listOf("ssh", "lan", "tools"))
        assertEquals(listOf("ssh", "lan", "tools"), repository.settings.first().dashboardTiles)

        repository.setDashboardTiles(emptyList())
        assertEquals(emptyList<String>(), repository.settings.first().dashboardTiles)
    }

    @Test
    fun `authorized ranges are cleaned and keep their order`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        assertEquals(emptyList<String>(), repository.settings.first().authorizedRanges)

        repository.setAuthorizedRanges(listOf(" 10.0.0.0/8 ", "", "192.168.1.1-50", "10.0.0.0/8"))
        assertEquals(listOf("10.0.0.0/8", "192.168.1.1-50"), repository.settings.first().authorizedRanges)

        repository.setAuthorizedRanges(emptyList())
        assertEquals(emptyList<String>(), repository.settings.first().authorizedRanges)
    }

    @Test
    fun `the MAC tip choice and the custom scan profile survive a restart`() {
        val file = newFile()
        val custom = SavedScanOptions(ping = false, tcpPorts = "22, 8000-8010", udpPorts = "53", timeout = "abc")
        withStore(file) { store ->
            val repository = SettingsRepository(store)
            assertEquals(false, repository.settings.first().macTipDismissed)
            assertEquals(SavedScanOptions(), repository.settings.first().customScan)
            repository.setMacTipDismissed(true)
            repository.setCustomScan(custom)
        }
        withStore(file) { store ->
            val settings = SettingsRepository(store).settings.first()
            assertEquals(true, settings.macTipDismissed)
            assertEquals(custom, settings.customScan)
        }
    }

    @Test
    fun `stores start tabs, last tabs, and the Bluetooth filter`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)

        repository.setStartTab("nearby", AppSettings.LAST_TAB)
        repository.setLastTab("nearby", "cell")
        repository.setLastTab("nearby", "nfc")
        repository.setStartTab("other", "b")
        repository.setHideUnnamedBluetooth(true)

        val settings = repository.settings.first()
        assertEquals(mapOf("nearby" to AppSettings.LAST_TAB, "other" to "b"), settings.startTabs)
        assertEquals(mapOf("nearby" to "nfc"), settings.lastTabs)
        assertEquals(true, settings.hideUnnamedBluetooth)

        repository.setStartTab("nearby", null)
        assertEquals(mapOf("other" to "b"), repository.settings.first().startTabs)
    }

    @Test
    fun `start tab follows the choice`() {
        val last = AppSettings(
            startTabs = mapOf("nearby" to AppSettings.LAST_TAB),
            lastTabs = mapOf("nearby" to "cell"),
        )
        assertEquals("cell", last.startTabOf("nearby"))
        assertEquals("bluetooth", AppSettings(startTabs = mapOf("nearby" to "bluetooth")).startTabOf("nearby"))
        assertEquals(null, AppSettings().startTabOf("nearby"))
        // "Last used" with nothing used yet: the first tab.
        assertEquals(null, AppSettings(startTabs = mapOf("nearby" to AppSettings.LAST_TAB)).startTabOf("nearby"))
    }

    @Test
    fun `the scanners remember what they were used with`() {
        val file = newFile()
        withStore(file) { store ->
            val repository = SettingsRepository(store)
            assertEquals(null, repository.settings.first().scanProfile)
            assertEquals(SavedPortScan(), repository.settings.first().portScan)
            repository.setScanProfile("Full")
            repository.setPortScan(SavedPortScan("Udp", "Custom", "22, 80-90"))
        }
        withStore(file) { store ->
            val repository = SettingsRepository(store)
            assertEquals("Full", repository.settings.first().scanProfile)
            assertEquals(SavedPortScan("Udp", "Custom", "22, 80-90"), repository.settings.first().portScan)
            repository.setPortScan(SavedPortScan("Tcp", "Common"))
            assertEquals("Without a list", SavedPortScan("Tcp", "Common"), repository.settings.first().portScan)
        }
    }

    @Test
    fun `DNS servers keep their order and their names`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        val servers = listOf(DnsServer("192.168.1.5", "Pi-hole at home"), DnsServer("2620:fe::fe"))
        repository.changeDnsServers { servers }
        assertEquals(servers, repository.settings.first().dnsServers)
        repository.changeDnsServers { it.drop(1) }
        assertEquals(servers.drop(1), repository.settings.first().dnsServers)
        repository.changeDnsServers { emptyList() }
        assertEquals(emptyList<DnsServer>(), repository.settings.first().dnsServers)
    }

    @Test
    fun `the search bar has a place, and one on the dashboard if wanted`() = withStore(newFile()) { store ->
        val repository = SettingsRepository(store)
        assertEquals(SearchBarPlace.Top, repository.settings.first().searchBar)
        assertEquals(false, repository.settings.first().searchOnDashboard)
        repository.setSearchBar(SearchBarPlace.Bottom)
        repository.setSearchOnDashboard(true)
        assertEquals(SearchBarPlace.Bottom, repository.settings.first().searchBar)
        assertEquals(true, repository.settings.first().searchOnDashboard)
    }
}
