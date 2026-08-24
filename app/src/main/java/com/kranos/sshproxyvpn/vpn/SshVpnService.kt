package com.kranos.sshproxyvpn.vpn

import android.app.Service
import android.os.Process
import android.app.PendingIntent
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import com.kranos.sshproxyvpn.data.VpnConfig
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger


class SshVpnService : VpnService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val commandGeneration = AtomicInteger(0)

    @Volatile
    private var runningJob: Future<*>? = null

    private val resourceLock = Any()
    private var tunFd: ParcelFileDescriptor? = null
    private var sshTunnelManager: SshTunnelManager? = null
    private var tun2SocksBridge: Tun2SocksBridge? = null

    @Volatile
    private var disconnectRequested: Boolean = false

    @Volatile
    private var reconnectingFromNetwork: Boolean = false

    @Volatile
    private var currentConfig: VpnConfig? = null

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var ignoreNetworkCallbacksUntil: Long = 0L

    @Volatile
    private var lastPhysicalNetworkSignature: String? = null

    @Volatile
    private var networkWasMissing: Boolean = false

    @Volatile
    private var lastNetworkReconnectAtMs: Long = 0L

    @Volatile
    private var processRestartRequested: Boolean = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> scheduleConnect(configFromIntent(intent))
            ACTION_DISCONNECT -> scheduleDisconnect()
        }

        return Service.START_STICKY
    }

    private fun scheduleConnect(config: VpnConfig) {
        val generation = commandGeneration.incrementAndGet()

        currentConfig = config
        disconnectRequested = false
        reconnectingFromNetwork = false
        networkWasMissing = false

        updateState(VpnConnectionStatus.CONNECTING, "Preparing tunnel...")

        runningJob = executor.submit {
            unregisterPhysicalNetworkWatcher()
            disconnectInternal()
            quietSleep(1_000L)

            connectWithRetries(
                generation = generation,
                config = config,
                firstState = VpnConnectionStatus.CONNECTING,
                firstMessage = "Preparing tunnel..."
            )
        }
    }

    private fun scheduleDisconnect() {
        val generation = commandGeneration.incrementAndGet()

        disconnectRequested = true
        reconnectingFromNetwork = false
        processRestartRequested = false

        updateState(VpnConnectionStatus.DISCONNECTING, "Stopping VPN...")

        unregisterPhysicalNetworkWatcher()

        runCatching { runningJob?.cancel(true) }

        runningJob = executor.submit {
            disconnectInternal()
            currentConfig = null

            if (commandGeneration.get() == generation) {
                updateState(VpnConnectionStatus.DISCONNECTED, "Not connected")
                runCatching {
                    ServiceCompat.stopForeground(
                        this@SshVpnService,
                        ServiceCompat.STOP_FOREGROUND_REMOVE
                    )
                }
                stopSelf()
                killVpnProcess()
            } else {
                log("Disconnect finished, but a newer command already exists")
            }
        }
    }

    private fun connectWithRetries(
        generation: Int,
        config: VpnConfig,
        firstState: VpnConnectionStatus,
        firstMessage: String
    ) {
        val reconnects = config.reconnectAttempts.coerceIn(0, 100)
        val totalAttempts = reconnects + 1

        for (attempt in 1..totalAttempts) {
            if (!isCurrentCommand(generation)) {
                log("Connect command is stale before attempt $attempt")
                return
            }

            try {
                disconnectInternal()

                if (attempt == 1) {
                    updateState(firstState, firstMessage)
                } else {
                    updateState(
                        VpnConnectionStatus.RECONNECTING,
                        "Reconnect attempt $attempt/$totalAttempts"
                    )
                }

                log("Connect attempt $attempt/$totalAttempts for ${config.sshHost}:${config.sshPort}")

                startConnectionOnce(config)

                if (!isCurrentCommand(generation)) {
                    log("Connect command became stale after tunnel start; cleaning up")
                    disconnectInternal()
                    return
                }

                registerPhysicalNetworkWatcher(config)

                updateState(
                    VpnConnectionStatus.CONNECTED,
                    "SSH VPN is routing selected traffic"
                )

                return
            } catch (t: Throwable) {
                disconnectInternal()

                if (!isCurrentCommand(generation)) {
                    log("Connect command is stale after failed attempt $attempt")
                    return
                }

                val message = t.message ?: "Unknown error"

                if (attempt >= totalAttempts) {
                    log("Connection failed after $totalAttempts attempt(s): $message")
                    updateState(VpnConnectionStatus.FAILED, message)
                    return
                }

                log("Connection attempt $attempt failed: $message")
                updateState(
                    VpnConnectionStatus.RECONNECTING,
                    "Attempt ${attempt + 1}/$totalAttempts after failure"
                )

                if (!quietSleep(2_000L)) return
            }
        }
    }

    private fun startConnectionOnce(config: VpnConfig) {
        log("Validated config for ${config.sshHost}:${config.sshPort}")
        val tunnel = try {
            bindProcessToCurrentPhysicalNetwork()

            SshTunnelManager(
                service = this@SshVpnService,
                config = config,
                log = ::log
            ).also {
                it.start()
            }
        } finally {
            clearProcessNetworkBinding()
        }

        synchronized(resourceLock) {
            sshTunnelManager = tunnel
        }

        val establishedTun = createTun(config)

        synchronized(resourceLock) {
            tunFd = establishedTun
        }

        val actualSocksHost = tunnel.localSocksHost
        val actualSocksPort = tunnel.localSocksPort

        log("Starting tun2socks with SOCKS $actualSocksHost:$actualSocksPort")

        val bridge = Tun2SocksBridge(
            context = this@SshVpnService,
            tunFd = establishedTun,
            mtu = config.mtu.toInt(),
            vpnIpAddress = config.vpnAddress,
            vpnNetMask = config.vpnNetmask,
            socksHost = actualSocksHost,
            socksPort = actualSocksPort,
            udpGatewayHost = config.sshHost,
            udpGatewayPort = BADVPN_UDPGW_PORT,
            log = ::log
        ).also {
            it.start()
        }

        synchronized(resourceLock) {
            tun2SocksBridge = bridge
        }
    }

    private fun createTun(config: VpnConfig): ParcelFileDescriptor {
        log("Creating Android TUN interface")

        val dnsServers = buildList {
            add(config.dnsServer.ifBlank { "1.1.1.1" })
            add("1.1.1.1")
            add("1.0.0.1")
            add("8.8.8.8")
            add("9.9.9.9")
        }.filter { it.isNotBlank() }.distinct()

        val builder = Builder()
            .setSession("SSH Proxy VPN")
            .setMtu(config.mtu.toInt())
            .addAddress(config.vpnAddress, 32)
            .addRoute("0.0.0.0", 0)

        dnsServers.forEach { dns ->
            runCatching {
                builder.addDnsServer(dns)
                log("VPN DNS added: $dns")
            }.onFailure {
                log("Could not add VPN DNS $dns: ${it.message}")
            }
        }

        val allowedApps = config.selectedApps - packageName

        if (allowedApps.isEmpty()) {
            runCatching {
                builder.addDisallowedApplication(packageName)
                log("Own package excluded from VPN routing: $packageName")
            }.onFailure {
                log("Could not exclude own package: ${it.message}")
            }
        } else {
            allowedApps.forEach { pkg ->
                try {
                    builder.addAllowedApplication(pkg)
                } catch (e: PackageManager.NameNotFoundException) {
                    log("Selected app not found: $pkg")
                }
            }

            if (packageName in config.selectedApps) {
                log("Own package was selected but skipped to prevent VPN loop: $packageName")
            }
        }

        val underlyingNetwork = currentUnderlyingPhysicalNetwork()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && underlyingNetwork != null) {
            runCatching {
                builder.setUnderlyingNetworks(arrayOf(underlyingNetwork))
                log("VPN underlying network set: $underlyingNetwork")
            }.onFailure {
                log("Could not set VPN underlying network: ${it.message}")
            }
        }

        return builder.establish()
            ?: error("Android refused to establish VPN interface")
    }

    private fun disconnectInternal() {
        val resources = synchronized(resourceLock) {
            val currentBridge = tun2SocksBridge
            val currentTunnel = sshTunnelManager
            val currentTun = tunFd

            tun2SocksBridge = null
            sshTunnelManager = null
            tunFd = null

            Triple(currentBridge, currentTunnel, currentTun)
        }

        val bridge = resources.first
        val tunnel = resources.second
        val tun = resources.third

        if (bridge == null && tunnel == null && tun == null) {
            return
        }

        runCatching {
            bridge?.stop()
        }.onFailure {
            log("tun2socks cleanup failed: ${it.message}")
        }

        quietSleep(250L)

        runCatching {
            tunnel?.stop()
        }.onFailure {
            log("SSH cleanup failed: ${it.message}")
        }

        quietSleep(250L)

        runCatching {
            tun?.close()
        }.onFailure {
            log("TUN cleanup failed: ${it.message}")
        }

        log("VPN service cleaned up")
    }

    override fun onDestroy() {
        commandGeneration.incrementAndGet()
        disconnectRequested = true
        reconnectingFromNetwork = false

        unregisterPhysicalNetworkWatcher()
        disconnectInternal()

        if (!processRestartRequested) {
            VpnStateStore.saveAndBroadcast(
                this,
                VpnConnectionStatus.DISCONNECTED,
                "Not connected"
            )
        }

        executor.shutdownNow()

        super.onDestroy()
    }

    private fun updateState(
        status: VpnConnectionStatus,
        message: String = VpnStateStore.defaultMessage(status)
    ) {
        VpnStateStore.saveAndBroadcast(this, status, message)
        startAsForeground(notificationTitle(status), message)
    }

    private fun notificationTitle(status: VpnConnectionStatus): String {
        return when (status) {
            VpnConnectionStatus.DISCONNECTED -> "Disconnected"
            VpnConnectionStatus.CONNECTING -> "Connecting"
            VpnConnectionStatus.CONNECTED -> "Connected"
            VpnConnectionStatus.RECONNECTING -> "Reconnecting"
            VpnConnectionStatus.DISCONNECTING -> "Disconnecting"
            VpnConnectionStatus.FAILED -> "Connection failed"
        }
    }

    private fun startAsForeground(title: String, message: String) {
        val notification = VpnNotification.create(this, title, message)

        val type = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

        ServiceCompat.startForeground(
            this,
            VpnNotification.NOTIFICATION_ID,
            notification,
            type
        )
    }

    private fun registerPhysicalNetworkWatcher(config: VpnConfig) {
        unregisterPhysicalNetworkWatcher()

        val manager = getSystemService(ConnectivityManager::class.java) ?: return

        connectivityManager = manager
        currentConfig = config

        lastPhysicalNetworkSignature = currentPhysicalNetworkSignature(manager)
        networkWasMissing = lastPhysicalNetworkSignature == null
        ignoreNetworkCallbacksUntil = SystemClock.elapsedRealtime() + 5_000L

        log("Initial physical network signature: ${lastPhysicalNetworkSignature ?: "none"}")

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                log("Physical network callback: onAvailable $network")
                maybeReconnectFromPhysicalNetwork("Network available")
            }

            override fun onLost(network: Network) {
                log("Physical network callback: onLost $network")
                maybeReconnectFromPhysicalNetwork("Network lost")
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                if (!networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
                if (!networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return

                log("Physical network callback: onCapabilitiesChanged $network")
                maybeReconnectFromPhysicalNetwork("Network changed")
            }
        }

        networkCallback = callback

        runCatching {
            manager.registerNetworkCallback(request, callback)
            log("Physical network watcher registered")
        }.onFailure {
            log("Physical network watcher failed: ${it.message}")
        }
    }

    private fun unregisterPhysicalNetworkWatcher() {
        val callback = networkCallback
        val manager = connectivityManager ?: getSystemService(ConnectivityManager::class.java)

        if (callback != null) {
            runCatching {
                manager?.unregisterNetworkCallback(callback)
            }.onFailure {
                log("Could not unregister physical network watcher: ${it.message}")
            }
        }

        networkCallback = null
        connectivityManager = null
        lastPhysicalNetworkSignature = null
        networkWasMissing = false

        log("Physical network watcher unregistered")
    }

    private fun currentUnderlyingPhysicalNetwork(): Network? {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return null

        return manager.allNetworks.firstOrNull { network ->
            isUsablePhysicalNetwork(manager, network)
        }
    }

    private fun isUsablePhysicalNetwork(
        manager: ConnectivityManager,
        network: Network
    ): Boolean {
        val caps = manager.getNetworkCapabilities(network) ?: return false

        val isPhysicalInternet =
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)

        if (!isPhysicalInternet) {
            return false
        }

        val interfaceName = runCatching {
            manager.getLinkProperties(network)?.interfaceName.orEmpty()
        }.getOrDefault("")
        if (interfaceName.isBlank()) {
            return false
        }

        return true
    }

    private fun bindProcessToCurrentPhysicalNetwork(): Network? {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return null
        val network = currentUnderlyingPhysicalNetwork()

        if (network == null) {
            log("No stable physical network available for process binding")
            return null
        }

        val bound = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            manager.bindProcessToNetwork(network)
        } else {
            @Suppress("DEPRECATION")
            ConnectivityManager.setProcessDefaultNetwork(network)
        }

        if (bound) {
            log("VPN service process bound to physical network: $network")
        } else {
            log("Could not bind VPN service process to physical network: $network")
        }

        return network
    }

    private fun clearProcessNetworkBinding() {
        val manager = getSystemService(ConnectivityManager::class.java)

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                manager?.bindProcessToNetwork(null)
            } else {
                @Suppress("DEPRECATION")
                ConnectivityManager.setProcessDefaultNetwork(null)
            }
            log("VPN service process network binding cleared")
        }.onFailure {
            log("Could not clear process network binding: ${it.message}")
        }
    }

    private fun waitForStablePhysicalNetwork(
        timeoutMs: Long = 20_000L,
        stableMs: Long = 2_500L
    ): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return false
        val deadline = SystemClock.elapsedRealtime() + timeoutMs

        var lastSignature: String? = null
        var stableSince = 0L

        while (!disconnectRequested && !Thread.currentThread().isInterrupted) {
            val now = SystemClock.elapsedRealtime()

            if (now >= deadline) {
                log("Timed out waiting for stable physical network")
                return false
            }

            val signature = currentPhysicalNetworkSignature(manager)

            if (signature == null) {
                if (lastSignature != null) {
                    log("Physical network became unstable while waiting")
                }
                lastSignature = null
                stableSince = 0L
            } else if (signature == lastSignature) {
                if (stableSince == 0L) {
                    stableSince = now
                }

                if (now - stableSince >= stableMs) {
                    log("Stable physical network ready: $signature")
                    return true
                }
            } else {
                log("Waiting for physical network to stabilize: $signature")
                lastSignature = signature
                stableSince = now
            }

            if (!quietSleep(500L)) {
                return false
            }
        }

        return false
    }

    private fun maybeReconnectFromPhysicalNetwork(reason: String) {
        if (disconnectRequested || reconnectingFromNetwork) return

        val config = currentConfig ?: return
        val manager = connectivityManager ?: getSystemService(ConnectivityManager::class.java) ?: return
        val now = SystemClock.elapsedRealtime()

        if (now < ignoreNetworkCallbacksUntil) {
            log("Ignoring physical network callback during startup grace period")
            return
        }

        val oldSignature = lastPhysicalNetworkSignature
        val newSignature = currentPhysicalNetworkSignature(manager)

        if (newSignature == null) {
            if (!networkWasMissing) {
                networkWasMissing = true
                lastPhysicalNetworkSignature = null
                log("Physical internet is not stable yet. Waiting...")
                updateState(
                    VpnConnectionStatus.RECONNECTING,
                    "Network changed. Waiting for stable internet..."
                )
            }

            return
        }

        if (oldSignature == null) {
            lastPhysicalNetworkSignature = newSignature

            if (networkWasMissing) {
                networkWasMissing = false

                if (now - lastNetworkReconnectAtMs < 8_000L) {
                    log("Physical internet returned, but reconnect is throttled")
                    return
                }

                lastNetworkReconnectAtMs = now
                log("Stable physical internet returned. Reconnecting VPN.")
                log("New physical network: $newSignature")
                reconnectFromNetworkChange(config, "Network returned")
            }

            return
        }

        if (oldSignature == newSignature) {
            return
        }

        lastPhysicalNetworkSignature = newSignature
        networkWasMissing = false

        if (now - lastNetworkReconnectAtMs < 8_000L) {
            log("Physical network changed, but reconnect is throttled")
            return
        }

        lastNetworkReconnectAtMs = now

        log("Physical network changed")
        log("Old physical network: $oldSignature")
        log("New physical network: $newSignature")

        reconnectFromNetworkChange(config, reason)
    }

    private fun currentPhysicalNetworkSignature(manager: ConnectivityManager): String? {
        val signatures = manager.allNetworks.mapNotNull { network ->
            if (!isUsablePhysicalNetwork(manager, network)) {
                return@mapNotNull null
            }

            val caps = manager.getNetworkCapabilities(network) ?: return@mapNotNull null

            val transports = buildList {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("wifi")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("cellular")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) add("bluetooth")
            }.joinToString(",")

            val interfaceName = runCatching {
                manager.getLinkProperties(network)?.interfaceName.orEmpty()
            }.getOrDefault("")

            listOf(
                network.toString(),
                transports,
                interfaceName
            ).joinToString("|")
        }.sorted()

        return signatures.takeIf { it.isNotEmpty() }?.joinToString(";")
    }


    private fun scheduleFreshVpnProcessStart(config: VpnConfig, delayMs: Long = 3_500L) {
        val restartIntent = connectIntent(applicationContext, config).apply {
            setPackage(packageName)
        }

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PendingIntent.FLAG_IMMUTABLE
                } else {
                    0
                }

        val pendingIntent = PendingIntent.getForegroundService(
            this,
            7301001,
            restartIntent,
            flags
        )

        val alarmManager = getSystemService(AlarmManager::class.java)
            ?: error("AlarmManager is not available")

        val triggerAt = SystemClock.elapsedRealtime() + delayMs

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                pendingIntent
            )
        } else {
            alarmManager.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt,
                pendingIntent
            )
        }

        log("Fresh VPN process start scheduled in ${delayMs}ms")
    }

    private fun killVpnProcess(delayMs: Long = 600L) {
        Thread {
            try {
                Thread.sleep(delayMs)
            } catch (_: InterruptedException) {
                return@Thread
            }

            log("Killing VPN process to reset native tun2socks state")
            Process.killProcess(Process.myPid())
        }.apply {
            name = "KillVpnProcess"
            start()
        }
    }

    private fun restartViaFreshVpnProcess(config: VpnConfig, reason: String) {
        processRestartRequested = true

        updateState(
            VpnConnectionStatus.RECONNECTING,
            "$reason. Restarting VPN engine..."
        )

        runCatching {
            scheduleFreshVpnProcessStart(config)
        }.onFailure {
            log("Could not schedule fresh VPN process start: ${it.message}")
            processRestartRequested = false
            updateState(
                VpnConnectionStatus.FAILED,
                it.message ?: "Could not schedule VPN restart"
            )
            return
        }

        runCatching {
            unregisterPhysicalNetworkWatcher()
        }

        runCatching {
            disconnectInternal()
        }

        runCatching {
            ServiceCompat.stopForeground(
                this@SshVpnService,
                ServiceCompat.STOP_FOREGROUND_REMOVE
            )
        }

        runCatching {
            stopSelf()
        }

        killVpnProcess()
    }

    private fun reconnectFromNetworkChange(config: VpnConfig, reason: String) {
        if (disconnectRequested || reconnectingFromNetwork) return

        reconnectingFromNetwork = true
        commandGeneration.incrementAndGet()
        runningJob = executor.submit {
            try {
                updateState(
                    VpnConnectionStatus.RECONNECTING,
                    "$reason. Waiting for stable network..."
                )

                unregisterPhysicalNetworkWatcher()
                disconnectInternal()

                if (!waitForStablePhysicalNetwork()) {
                    updateState(
                        VpnConnectionStatus.FAILED,
                        "No stable internet network was available for reconnect"
                    )
                    return@submit
                }

                restartViaFreshVpnProcess(config, reason)
            } finally {
                reconnectingFromNetwork = false
            }
        }
    }

    private fun isCurrentCommand(generation: Int): Boolean {
        return commandGeneration.get() == generation &&
                !disconnectRequested &&
                !Thread.currentThread().isInterrupted
    }

    private fun quietSleep(ms: Long): Boolean {
        return try {
            Thread.sleep(ms)
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun log(message: String) {
        Log.i(TAG, message)
    }

    companion object {
        private const val TAG = "SshVpnService"
        private const val BADVPN_UDPGW_PORT = 7300

        const val ACTION_CONNECT = "com.kranos.sshproxyvpn.CONNECT"
        const val ACTION_DISCONNECT = "com.kranos.sshproxyvpn.DISCONNECT"

        private const val EXTRA_SSH_HOST = "sshHost"
        private const val EXTRA_SSH_PORT = "sshPort"
        private const val EXTRA_SSH_USERNAME = "sshUsername"
        private const val EXTRA_SSH_PASSWORD = "sshPassword"
        private const val EXTRA_SOCKS_HOST = "socksHost"
        private const val EXTRA_SOCKS_PORT = "socksPort"
        private const val EXTRA_MTU = "mtu"
        private const val EXTRA_VPN_ADDRESS = "vpnAddress"
        private const val EXTRA_VPN_NETMASK = "vpnNetmask"
        private const val EXTRA_DNS_SERVER = "dnsServer"
        private const val EXTRA_RECONNECT_ATTEMPTS = "reconnectAttempts"
        private const val EXTRA_SELECTED_APPS = "selectedApps"

        fun connectIntent(context: Context, config: VpnConfig): Intent =
            Intent(context, SshVpnService::class.java).apply {
                action = ACTION_CONNECT
                putExtra(EXTRA_SSH_HOST, config.sshHost)
                putExtra(EXTRA_SSH_PORT, config.sshPort)
                putExtra(EXTRA_SSH_USERNAME, config.sshUsername)
                putExtra(EXTRA_SSH_PASSWORD, config.sshPassword)
                putExtra(EXTRA_SOCKS_HOST, config.socksHost)
                putExtra(EXTRA_SOCKS_PORT, config.socksPort)
                putExtra(EXTRA_MTU, config.mtu)
                putExtra(EXTRA_VPN_ADDRESS, config.vpnAddress)
                putExtra(EXTRA_VPN_NETMASK, config.vpnNetmask)
                putExtra(EXTRA_DNS_SERVER, config.dnsServer)
                putExtra(EXTRA_RECONNECT_ATTEMPTS, config.reconnectAttempts)
                putStringArrayListExtra(
                    EXTRA_SELECTED_APPS,
                    ArrayList(config.selectedApps)
                )
            }

        fun disconnectIntent(context: Context): Intent =
            Intent(context, SshVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }

        private fun configFromIntent(intent: Intent): VpnConfig =
            VpnConfig(
                sshHost = intent.getStringExtra(EXTRA_SSH_HOST).orEmpty(),
                sshPort = intent.getIntExtra(EXTRA_SSH_PORT, 22),
                sshUsername = intent.getStringExtra(EXTRA_SSH_USERNAME).orEmpty(),
                sshPassword = intent.getStringExtra(EXTRA_SSH_PASSWORD).orEmpty(),
                socksHost = intent.getStringExtra(EXTRA_SOCKS_HOST) ?: "127.0.0.1",
                socksPort = intent.getIntExtra(EXTRA_SOCKS_PORT, 1080),
                mtu = intent.getStringExtra(EXTRA_MTU) ?: "1500",
                vpnAddress = intent.getStringExtra(EXTRA_VPN_ADDRESS) ?: "10.10.0.2",
                vpnNetmask = intent.getStringExtra(EXTRA_VPN_NETMASK) ?: "255.255.255.0",
                dnsServer = intent.getStringExtra(EXTRA_DNS_SERVER) ?: "1.1.1.1",
                reconnectAttempts = intent.getIntExtra(EXTRA_RECONNECT_ATTEMPTS, 10),
                selectedApps = intent.getStringArrayListExtra(EXTRA_SELECTED_APPS)?.toSet()
                    ?: emptySet()
            ).requireValid()
    }
}
