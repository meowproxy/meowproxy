package com.even.meowproxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.Notification as LibboxNotification

/**
 * MeowProxy VPN service: hosts the sing-box core through libbox
 * (io.nekohasekai.libbox, pinned to sing-box v1.13.13, built in CI as
 * app/libs/libbox.aar).
 *
 * The service itself is the libbox PlatformInterface (TUN creation,
 * socket protection) and CommandServerHandler (lifecycle callbacks).
 *
 * Loop prevention relies on VpnService.protect() via
 * autoDetectInterfaceControl, NOT on excluding our own package from the
 * tunnel: the app's own traffic intentionally goes through the VPN so
 * the in-app connectivity test measures the real proxied path.
 * Subscription fetching happens before connecting, while no tunnel is
 * up yet (or, when re-importing while connected, through the tunnel,
 * which is also fine).
 *
 * Notification design: a single quiet, low-importance foreground
 * notification (no sound, no heads-up); push channels are routed direct
 * in the sing-box config so other apps' notifications arrive on time.
 */
class MeowVpnService : VpnService(), PlatformInterface, CommandServerHandler {

    private val lock = Any()
    private var commandServer: CommandServer? = null
    // Written from libbox callback threads (openTun) while startCore
    // holds lock on another thread: must stay lock-free to avoid deadlock.
    @Volatile
    private var tunPfd: ParcelFileDescriptor? = null
    private var lastConfig: String? = null
    private val stopping = AtomicBoolean(false)

    // ------------------------------------------------------------ lifecycle

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }
        // startForegroundService() contract: promote to foreground
        // immediately, before any validation or early return.
        startForegroundWithType()
        val config = intent?.getStringExtra(EXTRA_CONFIG).orEmpty()
        if (config.isBlank()) {
            setState(VpnState(VpnStatus.Error, I18n.t(AppSettings.language(this), "noConfig")))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        stopping.set(false)
        setState(VpnState(VpnStatus.Connecting, ""))
        // Core start can block (TUN setup happens through openTun on a
        // libbox thread); keep it off the main thread.
        Thread({ startCore(config) }, "meowproxy-core-start").start()
        return START_STICKY
    }

    override fun onRevoke() {
        stopVpn()
    }

    override fun onDestroy() {
        teardownCore()
        if (state.value.status != VpnStatus.Error) {
            setState(VpnState(VpnStatus.Idle, ""))
        }
        super.onDestroy()
    }

    private fun startCore(config: String) {
        synchronized(lock) {
            try {
                ensureLibboxSetup()
                val server = commandServer ?: run {
                    val created = Libbox.newCommandServer(this, this)
                    created.start()
                    commandServer = created
                    created
                }
                server.startOrReloadService(config, OverrideOptions())
                lastConfig = config
                setState(VpnState(VpnStatus.Connected, ""))
            } catch (e: Exception) {
                Log.e(TAG, "core start failed", e)
                setState(
                    VpnState(
                        VpnStatus.Error,
                        e.message?.takeIf { it.isNotBlank() }
                            ?: e.javaClass.simpleName,
                    )
                )
                teardownCoreLocked()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopVpn() {
        if (!stopping.compareAndSet(false, true)) return
        // Teardown may block briefly; never do it on the main thread or
        // inside a libbox callback thread that closeService waits for.
        Thread({
            teardownCore()
            setState(VpnState(VpnStatus.Idle, ""))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }, "meowproxy-core-stop").start()
    }

    private fun teardownCore() {
        synchronized(lock) { teardownCoreLocked() }
    }

    /** Caller must hold [lock]. */
    private fun teardownCoreLocked() {
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
                .onFailure { Log.w(TAG, "closeService failed", it) }
            runCatching { server.close() }
                .onFailure { Log.w(TAG, "command server close failed", it) }
        }
        // The fd handed to libbox was a dup() of this descriptor, so the
        // core closing its copy cannot double-close ours.
        runCatching { tunPfd?.close() }
        tunPfd = null
        lastConfig = null
    }

    private fun ensureLibboxSetup() {
        synchronized(setupLock) {
            if (libboxReady) return
            val baseDir = filesDir
            val workingDir = File(filesDir, "working").apply { mkdirs() }
            val tempDir = File(cacheDir, "temp").apply { mkdirs() }
            val options = SetupOptions().apply {
                basePath = baseDir.absolutePath
                workingPath = workingDir.absolutePath
                tempPath = tempDir.absolutePath
                fixAndroidStack = true
                logMaxLines = 3000
                debug = false
            }
            Libbox.setup(options)
            libboxReady = true
        }
    }

    // ------------------------------------------------- CommandServerHandler

    override fun serviceStop() {
        stopVpn()
    }

    override fun serviceReload() {
        val config = lastConfig ?: return
        Thread({ startCore(config) }, "meowproxy-core-reload").start()
    }

    override fun getSystemProxyStatus(): SystemProxyStatus =
        SystemProxyStatus().apply {
            available = false
            enabled = false
        }

    override fun setSystemProxyEnabled(enabled: Boolean) {
        // Android has no system-wide proxy toggle for VPN apps; the TUN
        // itself is the system proxy. Nothing to do.
    }

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

    // ---------------------------------------------------- PlatformInterface

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        // Keep core sockets out of our own tunnel.
        protect(fd)
    }

    override fun openTun(options: TunOptions): Int {
        val builder = Builder()
            .setSession("MeowProxy")
            .setBlocking(false)
        val mtu = options.getMTU()
        builder.setMtu(if (mtu > 0) mtu else 9000)

        val inet4Count = addAddresses(builder, options.getInet4Address())
        val inet6Count = addAddresses(builder, options.getInet6Address())
        if (inet4Count + inet6Count == 0) {
            builder.addAddress("172.19.0.1", 30)
        }

        if (options.getAutoRoute()) {
            var routeCount = 0
            routeCount += addRoutes(builder, options.getInet4RouteRange())
            routeCount += addRoutes(builder, options.getInet6RouteRange())
            if (routeCount == 0) {
                builder.addRoute("0.0.0.0", 0)
                // Only claim the IPv6 default route when the core gave
                // us an IPv6 tunnel address; otherwise v6 stays direct
                // rather than black-holing into a v4-only TUN.
                if (inet6Count > 0) {
                    builder.addRoute("::", 0)
                }
            }
        }

        val dnsServer = options.getDNSServerAddress()?.value
        if (!dnsServer.isNullOrBlank()) {
            runCatching { builder.addDnsServer(dnsServer) }
                .onFailure { Log.w(TAG, "addDnsServer failed", it) }
        }

        applyPackageList(options.getIncludePackage()) { pkg ->
            builder.addAllowedApplication(pkg)
        }
        applyPackageList(options.getExcludePackage()) { pkg ->
            builder.addDisallowedApplication(pkg)
        }
        // Deliberately no addDisallowedApplication(packageName): see the
        // class doc. protect() prevents loops for core sockets.

        val pfd = builder.establish()
            ?: throw IllegalStateException(I18n.t(AppSettings.language(this), "tunnelFail"))
        val previous = tunPfd
        tunPfd = pfd
        runCatching { previous?.close() }
        // Hand libbox a duplicate fd: it owns and closes that copy, we
        // keep the original ParcelFileDescriptor and close it on stop.
        return pfd.dup().detachFd()
    }

    private fun addAddresses(
        builder: Builder,
        iterator: RoutePrefixIterator?,
    ): Int {
        if (iterator == null) return 0
        var count = 0
        while (iterator.hasNext()) {
            val prefix = iterator.next()
            builder.addAddress(prefix.address(), prefix.prefix())
            count++
        }
        return count
    }

    private fun addRoutes(
        builder: Builder,
        iterator: RoutePrefixIterator?,
    ): Int {
        if (iterator == null) return 0
        var count = 0
        while (iterator.hasNext()) {
            val prefix = iterator.next()
            builder.addRoute(prefix.address(), prefix.prefix())
            count++
        }
        return count
    }

    private fun applyPackageList(
        iterator: StringIterator?,
        apply: (String) -> Unit,
    ) {
        if (iterator == null) return
        while (iterator.hasNext()) {
            val pkg = iterator.next()
            if (pkg.isBlank()) continue
            try {
                apply(pkg)
            } catch (e: PackageManager.NameNotFoundException) {
                Log.w(TAG, "package not found for TUN filter: $pkg")
            }
        }
    }

    override fun useProcFS(): Boolean = false

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        // Per-process routing rules are not used; an empty owner makes
        // process-based matching simply not match instead of failing
        // the connection.
        return ConnectionOwner()
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        // Socket binding is handled by protect() (see
        // usePlatformAutoDetectInterfaceControl), so the core does not
        // need default-interface updates from us.
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        // Nothing registered in startDefaultInterfaceMonitor.
    }

    override fun getInterfaces(): NetworkInterfaceIterator =
        object : NetworkInterfaceIterator {
            override fun hasNext(): Boolean = false
            override fun next(): LibboxNetworkInterface =
                throw NoSuchElementException("no interfaces")
        }

    override fun underNetworkExtension(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun readWIFIState(): WIFIState? = null

    override fun systemCertificates(): StringIterator =
        object : StringIterator {
            override fun len(): Int = 0
            override fun hasNext(): Boolean = false
            override fun next(): String =
                throw NoSuchElementException("no certificates")
        }

    override fun clearDNSCache() {
        // Android exposes no API to clear the system DNS cache.
    }

    override fun sendNotification(notification: LibboxNotification) {
        // Core-originated notifications are not surfaced; the quiet
        // foreground notification is the only one we show.
        Log.d(TAG, "core notification suppressed")
    }

    // ------------------------------------------------------------ foreground

    private fun startForegroundWithType() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                I18n.t(AppSettings.language(this), "notifChannel"),
                NotificationManager.IMPORTANCE_LOW, // quiet: no sound/heads-up
            )
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(I18n.t(AppSettings.language(this), "notifTitle"))
            .setContentText(I18n.t(AppSettings.language(this), "notifText"))
            .setSmallIcon(R.drawable.logo)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    // ----------------------------------------------------------------- state

    enum class VpnStatus { Idle, Connecting, Connected, Error }

    data class VpnState(val status: VpnStatus, val message: String)

    companion object {
        const val ACTION_STOP = "com.even.meowproxy.STOP"
        const val EXTRA_CONFIG = "config"

        private const val TAG = "MeowProxy"
        private const val CHANNEL_ID = "meowproxy_status"
        private const val NOTIFICATION_ID = 1

        private val setupLock = Any()

        @Volatile
        private var libboxReady = false

        private val _state = MutableStateFlow(VpnState(VpnStatus.Idle, ""))
        val state: StateFlow<VpnState> = _state.asStateFlow()

        internal fun setState(newState: VpnState) {
            _state.value = newState
        }

        /** Surface a failure that happened before the service started. */
        fun reportError(message: String) {
            setState(VpnState(VpnStatus.Error, message))
        }

        fun reportConnecting() {
            setState(VpnState(VpnStatus.Connecting, ""))
        }
    }
}
