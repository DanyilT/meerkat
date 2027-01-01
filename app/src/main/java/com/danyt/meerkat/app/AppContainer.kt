package com.danyt.meerkat.app

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.widget.Toast
import androidx.datastore.preferences.preferencesDataStoreFile
import com.danyt.meerkat.BuildConfig
import com.danyt.meerkat.R
import com.danyt.meerkat.core.device.DeviceDetails
import com.danyt.meerkat.core.device.DeviceInfoReader
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.links.RecentHosts
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.nearby.BluetoothScanner
import com.danyt.meerkat.core.nearby.CellReader
import com.danyt.meerkat.core.nearby.NfcReader
import com.danyt.meerkat.core.nearby.WifiScanner
import com.danyt.meerkat.core.net.DnsLookup
import com.danyt.meerkat.core.net.DnsServers
import com.danyt.meerkat.core.net.LanScanSession
import com.danyt.meerkat.core.net.LanScanner
import com.danyt.meerkat.core.net.LocalHotspot
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_DNS_SERVERS
import com.danyt.meerkat.core.net.NetworkNameResolver
import com.danyt.meerkat.core.net.Pinger
import com.danyt.meerkat.core.net.PortScanSession
import com.danyt.meerkat.core.net.PortScanner
import com.danyt.meerkat.core.net.SocketProber
import com.danyt.meerkat.core.net.Tracer
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.net.Whois
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.hasPermission
import com.danyt.meerkat.core.permission.hasScreenLock
import com.danyt.meerkat.core.reports.ReportImport
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.openSettings
import com.danyt.meerkat.core.shell.ShellAccess
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellHistory
import com.danyt.meerkat.core.shell.ShellSession
import com.danyt.meerkat.core.shell.SystemShell
import com.danyt.meerkat.core.speed.InternetSpeedTest
import com.danyt.meerkat.core.speed.LanSpeedClient
import com.danyt.meerkat.core.speed.LanSpeedServer
import com.danyt.meerkat.core.ssh.JschLibrary
import com.danyt.meerkat.core.ssh.SshLibrary
import com.danyt.meerkat.core.ssh.SshSession
import com.danyt.meerkat.core.ssh.SshSessions
import com.danyt.meerkat.core.ssh.SshStore
import com.danyt.meerkat.core.ssh.SshSurroundings
import com.danyt.meerkat.core.storage.AesGcmSealer
import com.danyt.meerkat.core.storage.CacheManager
import com.danyt.meerkat.core.storage.OwnerSealer
import com.danyt.meerkat.core.storage.SealedText
import com.danyt.meerkat.core.storage.SecretStore
import com.danyt.meerkat.core.storage.keystoreKey
import com.danyt.meerkat.core.terminal.SavedCommands
import com.danyt.meerkat.feature.nearby.NearbyTab
import com.danyt.meerkat.feature.settings.LICENSE_NAME
import com.danyt.meerkat.feature.settings.PRIVACY_URL
import com.danyt.meerkat.feature.settings.PROJECT_URL
import com.danyt.meerkat.feature.settings.TERMS_URL
import com.danyt.meerkat.feature.terminal.AboutCommand
import com.danyt.meerkat.feature.terminal.BluetoothCommand
import com.danyt.meerkat.feature.terminal.CellCommand
import com.danyt.meerkat.feature.terminal.ClearCommand
import com.danyt.meerkat.feature.terminal.CopyCommand
import com.danyt.meerkat.feature.terminal.DeviceCommand
import com.danyt.meerkat.feature.terminal.DigCommand
import com.danyt.meerkat.feature.terminal.ExitCommand
import com.danyt.meerkat.feature.terminal.HelpCommand
import com.danyt.meerkat.feature.terminal.HistoryCommand
import com.danyt.meerkat.feature.terminal.HotspotCommand
import com.danyt.meerkat.feature.terminal.IpCommand
import com.danyt.meerkat.feature.terminal.NetcatCommand
import com.danyt.meerkat.feature.terminal.NfcCommand
import com.danyt.meerkat.feature.terminal.NmapCommand
import com.danyt.meerkat.feature.terminal.OpenCommand
import com.danyt.meerkat.feature.terminal.PingCommand
import com.danyt.meerkat.feature.terminal.ReportCommand
import com.danyt.meerkat.feature.terminal.ScanCommand
import com.danyt.meerkat.feature.terminal.SettingsCommand
import com.danyt.meerkat.feature.terminal.SpeedTestCommand
import com.danyt.meerkat.feature.terminal.SshCommand
import com.danyt.meerkat.feature.terminal.SshKeygenCommand
import com.danyt.meerkat.feature.terminal.TelnetCommand
import com.danyt.meerkat.feature.terminal.TerminalNames
import com.danyt.meerkat.feature.terminal.TracerouteCommand
import com.danyt.meerkat.feature.terminal.WakeCommand
import com.danyt.meerkat.feature.terminal.WhoisCommand
import com.danyt.meerkat.feature.terminal.WifiCommand
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Manual dependency container. Creates app-wide singletons lazily, on first use. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(openSettings { appContext.preferencesDataStoreFile("settings") })
    }

    /** Runs work that must outlive a single screen, such as a scan in progress. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val intros: Intros by lazy { Intros(settingsRepository, appScope) }

    val localNetwork: LocalNetwork by lazy { LocalNetwork(appContext) }

    /** The app's own local-only hotspot. Kept here so it stays up while the user moves between screens. */
    val localHotspot: LocalHotspot by lazy { LocalHotspot(appContext) }

    val lanScanSession: LanScanSession by lazy {
        LanScanSession(lanScanner, appScope)
    }

    val portScanSession: PortScanSession by lazy { PortScanSession(portScanner, appScope) }

    private val lanScanner by lazy { LanScanner(SocketProber(localNetwork), NetworkNameResolver(localNetwork)) }
    private val portScanner by lazy { PortScanner(SocketProber(localNetwork)) }

    val dnsServers: DnsServers by lazy {
        DnsServers(settingsRepository, appScope) {
            val text = appContext.getString(R.string.dns_servers_full, MAX_DNS_SERVERS)
            Toast.makeText(appContext, text, Toast.LENGTH_LONG).show()
        }
    }

    // Tools.
    val pinger: Pinger by lazy { Pinger(localNetwork) }
    val tracer: Tracer by lazy { Tracer(localNetwork) }
    val dnsLookup: DnsLookup by lazy { DnsLookup(localNetwork) }
    val whois: Whois by lazy { Whois() }
    val wakeOnLan: WakeOnLan by lazy { WakeOnLan(localNetwork) }
    val internetSpeedTest: InternetSpeedTest by lazy { InternetSpeedTest() }
    val lanSpeedClient: LanSpeedClient by lazy { LanSpeedClient(network = localNetwork) }
    val lanSpeedServer: LanSpeedServer by lazy {
        LanSpeedServer(accepts = { peer, at -> localNetwork.near().admit(peer, at) })
    }
    val deviceInfoReader: DeviceInfoReader by lazy { DeviceInfoReader(appContext) }

    // The Nearby tool's radios. Each reads only while its tab is in front.
    val wifiScanner: WifiScanner by lazy { WifiScanner(appContext) }
    val bluetoothScanner: BluetoothScanner by lazy { BluetoothScanner(appContext) }
    val cellReader: CellReader by lazy { CellReader(appContext) }
    val nfcReader: NfcReader by lazy { NfcReader(appContext) }

    /** The IEEE's list of who registered each MAC address prefix, when the user downloaded it. */
    val makerList: MakerList by lazy { MakerList(File(appContext.filesDir, "makers")) }

    /** Saved reports, encrypted with a key that never leaves the Android Keystore. */
    val reportStore: ReportStore by lazy {
        // Looked up on first use, then kept: reading the Keystore on every save or load would be wasted work.
        val key by lazy { keystoreKey("meerkat_reports") }
        ReportStore(File(appContext.filesDir, "reports"), AesGcmSealer { key })
    }
    val reportImport: ReportImport by lazy { ReportImport(appContext, reportStore, appScope) }

    // SSH.
    val sshLibrary: SshLibrary by lazy { JschLibrary() }

    /** Servers and keys. The secrets among them are only for the device's owner; see [OwnerSealer]. */
    val sshStore: SshStore by lazy {
        val key by lazy { keystoreKey("meerkat_ssh") }
        val owner = OwnerSealer("meerkat_ssh_secrets")
        val folder = File(appContext.filesDir, "ssh")
        val secrets = SecretStore(File(folder, "secrets"), owner, owner::renewKey)
        SshStore(File(folder, "book"), AesGcmSealer { key }, secrets)
    }

    /** The open SSH sessions, which go on when their screen is left. */
    val sshSessions: SshSessions by lazy {
        val surroundings = object : SshSurroundings {
            override val network get() = localNetwork
            override fun hasScreenLock() = hasScreenLock(appContext)
            override suspend fun lookUp(host: String) =
                localNetwork.lookUp(host, localAccess = hasLocalNetworkAccess(appContext))
        }
        SshSessions(
            create = { SshSession(UUID.randomUUID().toString(), it, sshStore, sshLibrary, surroundings, appScope) },
            onConnect = { SshService.start(appContext) },
        )
    }

    /** The hosts that the tools were used with last. */
    val recentHosts: RecentHosts by lazy {
        val key by lazy { keystoreKey("meerkat_recent") }
        RecentHosts(
            stored = SealedText(File(appContext.filesDir, "recent/hosts"), AesGcmSealer { key }),
            scope = appScope,
            keeps = settingsRepository.settings.map { it.keepsRecentHosts }.distinctUntilChanged(),
        )
    }

    // The terminal.
    private val terminalSealer by lazy {
        val key by lazy { keystoreKey("meerkat_terminal") }
        AesGcmSealer { key }
    }
    private val terminalNames by lazy {
        TerminalNames(lanScanSession, sshStore, shellHistory, settingsRepository, appScope)
    }

    /** What the user has saved to type with one tap, in every terminal of the app. */
    val savedCommands: SavedCommands by lazy {
        SavedCommands(SealedText(File(appContext.filesDir, "terminal/commands"), terminalSealer))
    }

    /** The lines entered in the terminal. */
    val shellHistory: ShellHistory by lazy {
        ShellHistory(
            stored = SealedText(File(appContext.filesDir, "terminal/history"), terminalSealer),
            keeps = { settingsRepository.settings.first().keepsCommandHistory },
        )
    }

    /** The app's command line. What runs in it goes on while its screen is not there. */
    val shellSession: ShellSession by lazy {
        val access = object : ShellAccess {
            override fun has(permission: String) = appContext.hasPermission(permission)
            override fun hasLocalNetwork() = hasLocalNetworkAccess(appContext)
        }
        terminalNames.load()
        ShellSession(
            commands = shellCommands(),
            resources = appContext.resources,
            system = SystemShell(notes = File(appContext.noBackupFilesDir, "shell")),
            history = shellHistory,
            known = terminalNames,
            access = access,
            home = File(appContext.filesDir, "home"),
            scope = appScope,
        )
    }

    private fun shellCommands(): List<ShellCommand> {
        val scan = ScanCommand(
            devices = lanScanner,
            ports = portScanner,
            network = localNetwork,
            settings = settingsRepository,
            makers = makerList,
            onFound = terminalNames::found,
        )
        return listOf(
            scan,
            PingCommand(pinger, localNetwork),
            TracerouteCommand(tracer, localNetwork),
            DigCommand(dnsLookup, localNetwork, dnsServers),
            WhoisCommand(whois),
            IpCommand(localNetwork, deviceInfoReader),
            WakeCommand(wakeOnLan, settingsRepository) { localNetwork.currentSubnet()?.broadcast?.toString() },
            SpeedTestCommand(internetSpeedTest, lanSpeedClient, lanSpeedServer, localNetwork, settingsRepository),
            NmapCommand(scan),
            SshCommand(sshStore, sshSessions),
            SshKeygenCommand(sshStore, sshLibrary, hasScreenLock = { hasScreenLock(appContext) }),
            TelnetCommand(localNetwork),
            NetcatCommand(localNetwork, scan),
            WifiCommand(wifiScanner, makerList),
            BluetoothCommand(bluetoothScanner, makerList),
            CellCommand(cellReader),
            NfcCommand(nfcReader),
            HotspotCommand(localHotspot, localNetwork),
            DeviceCommand(deviceInfoReader, DeviceDetails(appContext, appContext.resources)),
            ReportCommand(reportStore),
            OpenCommand(ShellPages),
            CopyCommand(),
            SettingsCommand(
                settings = settingsRepository,
                makers = makerList,
                cache = cacheManager,
                recentHosts = recentHosts,
                nearbyRoute = Routes.NEARBY,
                nearbyTabs = NearbyTab.entries.map { it.key },
            ),
            AboutCommand(
                facts = listOf(
                    R.string.settings_version to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    R.string.license to LICENSE_NAME,
                ),
                links = listOf(
                    R.string.license_source to PROJECT_URL,
                    R.string.settings_privacy_policy to PRIVACY_URL,
                    R.string.settings_terms to TERMS_URL,
                ),
                versions = Versions,
            ),
            HelpCommand(),
            HistoryCommand(),
            ClearCommand(),
            ExitCommand(),
        )
    }

    val cacheManager: CacheManager by lazy {
        // Both storage areas: the normal one, and the device-protected one that also works before the first
        // unlock, where Android keeps the graphics shader cache. Code caches are rebuilt by the system on demand.
        val deviceProtected = appContext.createDeviceProtectedStorageContext()
        val dirs = listOfNotNull(
            appContext.cacheDir,
            appContext.codeCacheDir,
            appContext.externalCacheDir,
            deviceProtected.cacheDir,
            deviceProtected.codeCacheDir,
        ).distinct()
        CacheManager(dirs, systemSize = ::systemCacheBytes)
    }

    /** The app's cache size as Android counts it for the app's page in system settings. Android 8 and newer. */
    private fun systemCacheBytes(): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return try {
            // Asking about the app's own user ID needs no permission.
            appContext.getSystemService(StorageStatsManager::class.java)
                ?.queryStatsForUid(StorageManager.UUID_DEFAULT, Process.myUid())
                ?.cacheBytes
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
