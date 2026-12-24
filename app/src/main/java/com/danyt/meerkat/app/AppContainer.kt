package com.danyt.meerkat.app

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.danyt.meerkat.core.device.DeviceInfoReader
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.nearby.BluetoothScanner
import com.danyt.meerkat.core.nearby.CellReader
import com.danyt.meerkat.core.nearby.NfcReader
import com.danyt.meerkat.core.nearby.WifiScanner
import com.danyt.meerkat.core.net.DnsLookup
import com.danyt.meerkat.core.net.LanScanSession
import com.danyt.meerkat.core.net.LanScanner
import com.danyt.meerkat.core.net.LocalHotspot
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.NetworkNameResolver
import com.danyt.meerkat.core.net.Pinger
import com.danyt.meerkat.core.net.PortScanSession
import com.danyt.meerkat.core.net.PortScanner
import com.danyt.meerkat.core.net.SocketProber
import com.danyt.meerkat.core.net.Tracer
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.net.Whois
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.hasScreenLock
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.settings.SettingsRepository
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
import com.danyt.meerkat.core.storage.SecretStore
import com.danyt.meerkat.core.storage.keystoreKey
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container. Creates app-wide singletons lazily, on first use. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile("settings") })
    }

    /** Runs work that must outlive a single screen, such as a scan in progress. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val intros: Intros by lazy { Intros(settingsRepository, appScope) }

    val localNetwork: LocalNetwork by lazy { LocalNetwork(appContext) }

    /** The app's own local-only hotspot. Kept here so it stays up while the user moves between screens. */
    val localHotspot: LocalHotspot by lazy { LocalHotspot(appContext) }

    val lanScanSession: LanScanSession by lazy {
        LanScanSession(LanScanner(SocketProber(localNetwork), NetworkNameResolver(localNetwork)), appScope)
    }

    val portScanSession: PortScanSession by lazy {
        PortScanSession(PortScanner(SocketProber(localNetwork)), appScope)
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
