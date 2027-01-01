package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.help.News
import com.danyt.meerkat.core.help.Version
import com.danyt.meerkat.core.links.RecentHosts
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.permission.AndroidPage
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportKind
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.SavedReport
import com.danyt.meerkat.core.reports.toJson
import com.danyt.meerkat.core.results.ScanSummary
import com.danyt.meerkat.core.results.devicesReport
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.DnsServer
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.ThemeMode
import com.danyt.meerkat.core.settings.WakeDevice
import com.danyt.meerkat.core.settings.openSettings
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.shell.KeptText
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.TestResources
import com.danyt.meerkat.core.storage.CacheManager
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.storage.SealedText
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Commands that change what the app keeps: its settings, reports, and computers. */
class AppCommandsTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val job = Job()
    private val repository = SettingsRepository(
        openSettings(CoroutineScope(Dispatchers.IO + job)) { File(folder.root, "settings.preferences_pb") },
    )
    private val desk by lazy { TestDesk(folder.root) }

    private fun now(): AppSettings = runBlocking { repository.settings.first() }

    private fun run(command: ShellCommand, vararg args: String, input: String? = null): List<String> =
        runBlocking { desk.run(command, *args, input = input) }

    @After
    fun close() = runBlocking { job.cancelAndJoin() }

    // ---- settings ----

    private val cache by lazy { folder.newFolder("cache") }
    private val recent by lazy {
        RecentHosts(
            stored = SealedText(File(folder.root, "hosts"), NoSealer()),
            scope = CoroutineScope(Dispatchers.IO + job),
            keeps = repository.settings.map { it.keepsRecentHosts }.distinctUntilChanged(),
        )
    }
    private val settings by lazy {
        SettingsCommand(
            settings = repository,
            makers = MakerList(folder.newFolder("makers"), source = "none"),
            cache = CacheManager(listOf(cache)),
            recentHosts = recent,
            nearbyRoute = "nearby",
            nearbyTabs = listOf("wifi", "bluetooth"),
        )
    }

    @Test
    fun `settings lists everything, and explains one`() {
        val list = run(settings)
        assertTrue(list.toString(), "main        dashboard" in list && "accent      7C5CFC" in list)
        assertEquals("theme  system", run(settings, "theme").first())
        assertEquals("  settings theme dark", run(settings, "theme").last())
        val unknown = run(settings, "nothing").single()
        assertTrue(unknown, unknown.startsWith("There is no setting “nothing”. There are: main, theme"))
    }

    @Test
    fun `hosts are forgotten when they are not to be remembered any more`() {
        runBlocking { recent.add("example.com") }
        assertEquals(listOf("hosts  off"), run(settings, "hosts", "off"))
        runBlocking { withTimeout(5_000) { recent.hosts.first { it.isEmpty() } } }
        runBlocking { recent.add("example.org") }
        assertEquals(emptyList<String>(), recent.hosts.value)
        run(settings, "hosts", "on")
        runBlocking { recent.add("example.org") }
        assertEquals(listOf("example.org"), recent.hosts.value)
    }

    @Test
    fun `settings changes each of them`() {
        assertEquals(listOf("theme  dark"), run(settings, "theme", "Dark"))
        assertEquals(ThemeMode.Dark, now().themeMode)
        assertEquals(listOf("main  terminal"), run(settings, "main", "terminal"))
        assertEquals(MainScreen.Terminal, now().mainScreen)
        assertEquals(listOf("animations  off"), run(settings, "animations", "off"))
        assertEquals(false, now().animationsEnabled)
        assertEquals(listOf("nearby  bluetooth"), run(settings, "nearby", "bluetooth"))
        assertEquals("bluetooth", now().startTabOf("nearby"))
        run(settings, "intros", "off")
        assertEquals(false, now().introsEnabled)
        val choices = "“up” does not fit here. It can be: system, light, dark."
        assertEquals(listOf(choices), run(settings, "theme", "up"))
        assertEquals(listOf("“now” does not belong here."), run(settings, "theme", "dark", "now"))
        assertEquals(ThemeMode.Dark, now().themeMode)
    }

    @Test
    fun `the accent is a color or none`() {
        assertEquals(listOf("accent  2FB36A"), run(settings, "accent", "2fb36a"))
        assertEquals(0xFF2FB36A.toInt(), now().accentColor)
        assertEquals(listOf("accent  mono"), run(settings, "accent", "mono"))
        assertTrue(now().monochrome)
        assertEquals("the color is still there", 0xFF2FB36A.toInt(), now().accentColor)
        assertEquals(listOf("accent  E5484D"), run(settings, "accent", "#E5484D"))
        assertEquals(false, now().monochrome)
        assertTrue(run(settings, "accent", "+12345").single().startsWith("“+12345” is no color. Give six"))
    }

    @Test
    fun `ranges are added and removed`() {
        assertEquals(listOf("ranges  10.0.0.0/8"), run(settings, "ranges", "add", "10.0.0.0/8"))
        assertEquals(listOf("ranges  10.0.0.0/8", "        10.1.2.3-9"), run(settings, "ranges", "add", "10.1.2.3-9"))
        assertEquals(listOf("ranges  10.1.2.3-9"), run(settings, "ranges", "remove", "10.0.0.0/8"))
        assertEquals(listOf("“10.0.0.0/8” is not among them."), run(settings, "ranges", "remove", "10.0.0.0/8"))
        assertTrue(run(settings, "ranges", "add", "nas").single().startsWith("Enter an address, a range"))
        assertEquals(listOf("10.1.2.3-9"), now().authorizedRanges)
    }

    @Test
    fun `DNS servers are added, changed, and removed`() {
        assertEquals(listOf("dns  192.168.1.5  Pi hole"), run(settings, "dns", "add", "192.168.1.5", "Pi", "hole"))
        run(settings, "dns", "add", "2620:fe::fe")
        assertEquals(
            listOf("dns  192.168.1.5  home", "     2620:fe::fe"),
            run(settings, "dns", "add", "192.168.1.5", "home"),
        )
        assertEquals(listOf("“10.0.0.1” is not among them."), run(settings, "dns", "remove", "10.0.0.1"))
        assertTrue(run(settings, "dns", "add", "dns.example.com").single().startsWith("Enter the server as an address"))
        // By its name, too.
        assertEquals(listOf("dns  2620:fe::fe"), run(settings, "dns", "remove", "Home"))
        assertEquals(listOf(DnsServer("2620:fe::fe")), now().dnsServers)
    }

    @Test
    fun `bank card numbers need a yes`() {
        desk.answers += listOf("n", "y")
        assertEquals("cards  off", run(settings, "cards", "on").last())
        assertEquals(false, now().showCardDetails)
        val on = run(settings, "cards", "on")
        assertEquals("cards  on", on.last())
        assertTrue("it says where they are shown", "open nfc" in on[on.lastIndex - 1])
        assertTrue(now().showCardDetails)
        assertEquals(listOf("cards  off"), run(settings, "cards", "off"))
    }

    @Test
    fun `the speed test needs a yes too, and it can be taken back`() {
        desk.answers += listOf("n", "y")
        run(settings, "cloudflare", "on")
        assertEquals(false, now().speedTestConsent)
        run(settings, "cloudflare", "on")
        assertTrue(now().speedTestConsent)
        run(settings, "cloudflare", "off")
        assertEquals(false, now().speedTestConsent)
    }

    @Test
    fun `the cache is cleared`() {
        File(cache, "a").writeBytes(ByteArray(3_000))
        assertTrue(run(settings, "cache").first().startsWith("cache  "))
        assertTrue(run(settings, "cache", "clear").first().endsWith("freed."))
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test
    fun `what a setting can be is suggested`() {
        val known = object : KnownNames {
            override val hosts = emptyList<String>()
            override val servers = emptyList<String>()
            override val sleepers = emptyList<String>()
        }
        assertTrue("ranges" in settings.suggest(listOf("settings"), known))
        assertEquals(listOf("add", "remove"), settings.suggest(listOf("settings", "ranges"), known))
        assertEquals(listOf("on", "off"), settings.suggest(listOf("settings", "blur"), known))
    }

    // ---- report ----

    private val store by lazy { ReportStore(File(folder.root, "reports"), NoSealer()) }
    private val report by lazy { ReportCommand(store) }

    private fun reports(): List<SavedReport> = store.reports.value.orEmpty()

    private fun SavedReport.read(): Report = runBlocking { store.read(id)!! }

    @Test
    fun `the last output becomes a report, which can be named, noted, and deleted`() {
        assertEquals(listOf("There is no output to save."), run(report, "save"))
        desk.lastOutput = KeptText("one\ntwo")
        assertEquals(listOf("Saved as “ip”."), run(report, "save"))
        assertEquals(listOf(listOf("one"), listOf("two")), reports().single().read().rows)
        assertEquals(listOf("Saved as “My network”."), run(report, "rename", "1", "My", "network"))
        run(report, "note", "1", "At", "home")
        assertEquals("My network" to "At home", reports().single().run { name to description })
        assertEquals("only shown", listOf("My network"), run(report, "rename", "1"))
        assertEquals(listOf("At home"), run(report, "note", "1"))
        assertEquals("the title of its own again", listOf("Saved as “ip”."), run(report, "rename", "1", ""))
        run(report, "note", "1", "")
        assertEquals(listOf("none"), run(report, "note", "1"))
        assertEquals(listOf("There is no report number 2."), run(report, "delete", "2"))
        desk.answers += listOf("", "y")
        run(report, "delete", "1")
        assertEquals(1, reports().size)
        run(report, "delete", "1")
        assertEquals(listOf("Delete “ip”? (y/N)", "Delete “ip”? (y/N)"), desk.asked)
        assertEquals(0, reports().size)
        assertTrue(run(report, "rename", "1").single().startsWith("There is no report"))
        desk.keepsLast = false
        assertTrue(run(report, "save", "x".repeat(81)).single().startsWith("Too long: 81 of 80"))
        assertTrue("the next try still finds what there was to save", desk.keepsLast)
    }

    @Test
    fun `what a command has found is saved as the table of its tool`() {
        val scan = TestResources().devicesReport(
            target = "10.0.0.0/30",
            mode = "Quick",
            scan = ScanSummary(startedAt = 7, isCancelled = false, checked = 2, total = 2),
            devices = listOf(Device(Ipv4.parse("10.0.0.1")!!, latencyMillis = 3, hostname = "nas")),
        )
        desk.lastOutput = KeptText("10.0.0.1  nas\n")
        desk.lastReport = scan
        desk.lastLine = "scan 10.0.0.0/30"
        assertEquals(listOf("Saved as “10.0.0.0/30”."), run(report, "save"))
        val saved = reports().single()
        assertEquals(ReportKind.Lan, saved.kind)
        assertEquals(scan.rows, saved.read().rows)
        assertEquals("Command" to "scan 10.0.0.0/30", saved.read().details.last())
        run(report, "export", "csv")
        assertEquals("Address,Name,MAC address,Response (ms),Open ports", desk.saved!!.third.lines().first())
        // The same once more is a copy.
        desk.answers += listOf("n", "y")
        run(report, "save", "Again")
        assertEquals(1, reports().size)
        assertEquals("Saved as “Again”.", run(report, "save", "Again").last())
        assertEquals(setOf("", "Again"), reports().map { it.name }.toSet())
    }

    @Test
    fun `all of them are deleted after a yes`() {
        repeat(2) {
            desk.lastOutput = KeptText("number $it")
            run(report, "save", "Number", "$it")
        }
        desk.answers += listOf("no", "yes")
        run(report, "delete", "all")
        assertEquals(2, reports().size)
        run(report, "delete", "all")
        assertEquals(0, reports().size)
        assertEquals(listOf("No reports are saved."), run(report, "delete", "all"))
    }

    @Test
    fun `a report goes to a file, saved or not`() {
        desk.lastOutput = KeptText("one")
        assertEquals(listOf("Exported files are not encrypted."), run(report, "export"))
        val (name, type, text) = desk.saved!!
        assertTrue(name, name.startsWith("meerkat-terminal-") && name.endsWith("Z.txt"))
        assertEquals("text/plain", type)
        assertTrue(text, "one" in text)
        assertEquals("nothing was saved in the app", 0, reports().size)
        // With the same text it would be the same report, if the clock has not gone on since.
        desk.lastOutput = KeptText("two")
        run(report, "save", "Kept")
        run(report, "export", "csv", "1")
        assertEquals("text/csv", desk.saved!!.second)
        assertTrue(store.hashes.value.exported.size == 2)
        assertTrue(run(report, "export", "csv", "1").single().startsWith("You exported this report before."))
        run(report, "export", "json", input = "piped")
        assertTrue("piped" in desk.saved!!.third)
        assertEquals(listOf("There is no report number 7."), run(report, "export", "1", "7"))
    }

    @Test
    fun `several reports go into one file, come back from there, and are deleted together`() {
        listOf("One", "Two", "Three").forEach {
            desk.lastOutput = KeptText("output of $it")
            run(report, "save", it)
        }
        val names = reports().map { it.name }
        run(report, "export", "1", "3", "1", "json")
        assertTrue(desk.saved!!.first.endsWith(".zip"))
        desk.chosen = ChosenFile("reports.zip", desk.savedBytes)
        assertEquals(
            listOf("0 reports were imported.", "2 were saved already."),
            run(report, "import"),
        )
        desk.answers += "y"
        assertEquals(listOf(names[0], names[2]), run(report, "delete", "1", "3").map { it.trim() })
        assertEquals("Delete 2 Reports? (y/N)", desk.asked.last())
        assertEquals(listOf(names[1]), reports().map { it.name })
        assertEquals(listOf("2 reports were imported."), run(report, "import"))
        assertEquals(names.toSet(), reports().map { it.name }.toSet())
        run(report, "export", "all")
        assertEquals("application/zip", desk.saved!!.second)
    }

    @Test
    fun `an exported report comes back, and a copy only after a yes`() {
        val other = Report(
            kind = ReportKind.Lan,
            title = "192.168.1.0/24",
            createdAt = 5,
            details = emptyList(),
            columns = listOf("IP"),
            rows = listOf(listOf("192.168.1.1")),
        )
        assertEquals(listOf("Not imported."), run(report, "import"))
        desk.chosen = ChosenFile("a.json", other.toJson().encodeToByteArray())
        assertEquals(listOf("Saved as “192.168.1.0/24”."), run(report, "import"))
        desk.answers += listOf("n", "y")
        run(report, "import")
        assertEquals(1, reports().size)
        run(report, "import", input = other.toJson())
        assertEquals(2, reports().size)
        assertTrue(run(report, "import", input = "{}").single().startsWith("This is not a report"))
        desk.chosen = ChosenFile("large.json", null)
        assertTrue(run(report, "import").single().startsWith("The file could not be read"))
    }

    // ---- wol ----

    private val wake by lazy { WakeCommand(WakeOnLan(), repository) { "192.168.1.255" } }

    @Test
    fun `computers are saved and removed`() {
        assertEquals(listOf("Saved as “My PC”."), run(wake, "add", "My", "PC", "00-11-22-33-44-5a"))
        val pc = WakeDevice("My PC", "00:11:22:33:44:5A", "192.168.1.255", 9)
        assertEquals(listOf(pc), now().wakeDevices)
        run(wake, "add", "Server", "-i", "10.0.0.255", "-p", "7", "00:11:22:33:44:5b")
        run(wake, "add", "my pc", "00:11:22:33:44:5c")
        assertEquals("by its name", listOf("Server", "my pc"), now().wakeDevices.map { it.name })
        run(wake, "add", "Other", "00:11:22:33:44:5c")
        assertEquals("by its address", listOf("Server", "Other"), now().wakeDevices.map { it.name })
        assertEquals(WakeDevice("Server", "00:11:22:33:44:5B", "10.0.0.255", 7), now().wakeDevices.first())
        desk.answers += listOf("n", "y")
        assertEquals(listOf("00:11:22:33:44:5C  192.168.1.255"), run(wake, "remove", "00:11:22:33:44:5C"))
        assertEquals(2, now().wakeDevices.size)
        run(wake, "remove", "other")
        assertEquals("Delete “Other”? (y/N)", desk.asked.last())
        assertEquals(listOf("Server"), now().wakeDevices.map { it.name })
        assertEquals(listOf("“Other” is no saved computer, and no MAC address."), run(wake, "remove", "Other"))
        run(wake, "add", "00:11:22:33:44:5d")
        val none = listOf("“” is no saved computer, and no MAC address.")
        assertEquals("no name means none", none, run(wake, "remove", ""))
        assertTrue(run(wake, "add", "Name").single().startsWith("“Name” is not a MAC address"))
    }

    // ---- open, about ----

    @Test
    fun `open leads to a page, a tool with a host, or Android's settings`() {
        val open = OpenCommand(mapOf("lan" to "lan", "ssh" to "ssh"))
        run(open, "lan")
        assertEquals(AppPlace.Page("lan"), desk.opened)
        run(open, "lan", "10.0.0.0/24")
        assertEquals(AppPlace.Link(ToolLink.Lan("10.0.0.0/24")), desk.opened)
        run(open, "telnet", "10.0.0.1")
        assertEquals(AppPlace.Link(ToolLink.Telnet("10.0.0.1", 23)), desk.opened)
        run(open, "ssh", "nas.lan", "2222")
        assertEquals(AppPlace.Link(ToolLink.Ssh("nas.lan", 2222)), desk.opened)
        run(open, "android", "hotspot")
        assertEquals(AppPlace.Android(AndroidPage.Hotspot), desk.opened)
        run(open, "android")
        assertEquals(AppPlace.Android(AndroidPage.App), desk.opened)
        desk.opened = null
        assertEquals(listOf("Which port?"), run(open, "netcat", "nas.lan"))
        assertEquals(listOf("“80” does not belong here."), run(open, "ping", "nas.lan", "80"))
        assertTrue(run(open, "nowhere").single().startsWith("“nowhere” is no part of the app."))
        assertTrue(run(open, "android", "nowhere").single().startsWith("“nowhere” is no part of the app."))
        assertNull(desk.opened)
    }

    @Test
    fun `about says what the app is, and what its versions have brought`() {
        val news = News(AppIcons.Eye, R.string.news_fonts, R.string.news_fonts_text)
        val about = AboutCommand(
            facts = listOf(R.string.settings_version to "1.1"),
            links = listOf(R.string.license_source to "https://example.com"),
            versions = listOf(
                Version("1.1", code = 2, about = R.string.news_012, news = listOf(news)),
                Version("1.0", code = 1, about = R.string.news_010, news = listOf(news, news)),
            ),
        )
        assertEquals(listOf("Meerkat Toolbox", "Version  1.1", "Source Code", "https://example.com"), run(about))
        val fonts = "- Fonts for Easier Reading: OpenDyslexic and Lexend, next to the font of your device."
        val expected = listOf("1.1  The terminal", fonts, "1.0  The first version", fonts, fonts)
        assertEquals(expected, run(about, "News"))
        assertTrue(run(about, "nothing").first().startsWith("There is no “nothing” here."))
    }
}
