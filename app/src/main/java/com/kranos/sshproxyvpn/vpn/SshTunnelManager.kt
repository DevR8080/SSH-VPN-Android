package com.kranos.sshproxyvpn.vpn

import android.net.VpnService
import com.kranos.sshproxyvpn.data.VpnConfig
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.client.session.forward.DynamicPortForwardingTracker
import org.apache.sshd.common.util.io.PathUtils
import org.apache.sshd.common.util.net.SshdSocketAddress
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

class SshTunnelManager(
    private val service: VpnService,
    private val config: VpnConfig,
    private val log: (String) -> Unit = {}
) {
    private var client: SshClient? = null
    private var session: ClientSession? = null
    private var tracker: DynamicPortForwardingTracker? = null

    @Volatile
    private var boundSocksPort: Int = -1

    val localSocksHost: String
        get() = config.socksHost.ifBlank { "127.0.0.1" }

    val localSocksPort: Int
        get() = boundSocksPort.takeIf { it > 0 }
            ?: error("SOCKS port is not bound yet")

    fun start() {
        configureMinaSshdForAndroid()

        val sshClient = SshClient.setUpDefaultClient().apply {
            start()
        }

        client = sshClient

        val sshSession = sshClient
            .connect(config.sshUsername, config.sshHost, config.sshPort)
            .verify(15_000)
            .session

        session = sshSession

        sshSession.addPasswordIdentity(config.sshPassword)
        sshSession.auth().verify(15_000)

        val localAddress = SshdSocketAddress(localSocksHost, 0)
        val forwardingTracker = sshSession.createDynamicPortForwardingTracker(localAddress)
        tracker = forwardingTracker

        val boundAddress = forwardingTracker.boundAddress
        boundSocksPort = boundAddress.port

        if (boundSocksPort <= 0) {
            error("SSH dynamic SOCKS did not return a valid local port")
        }

        waitForLocalSocksReady()

        log("SSH dynamic SOCKS started on $localSocksHost:$boundSocksPort")
    }

    private fun waitForLocalSocksReady(timeoutMs: Long = 5_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastError: Throwable? = null

        while (System.currentTimeMillis() < deadline) {
            try {
                Socket().use { socket ->
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(localSocksHost, boundSocksPort), 500)
                }

                log("Local SOCKS listener is ready on $localSocksHost:$boundSocksPort")
                return
            } catch (t: Throwable) {
                lastError = t

                try {
                    Thread.sleep(150L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    error("Interrupted while waiting for local SOCKS listener")
                }
            }
        }

        error("Local SOCKS listener did not become ready on $localSocksHost:$boundSocksPort: ${lastError?.message ?: "unknown error"}")
    }

    private fun configureMinaSshdForAndroid() {
        val homeDir = File(service.filesDir, "mina-sshd-home").apply {
            mkdirs()
        }

        File(homeDir, ".ssh").mkdirs()

        PathUtils.setUserHomeFolderResolver {
            homeDir.toPath()
        }
    }

    fun stop() {
        val currentTracker = tracker
        val currentSession = session
        val currentClient = client

        tracker = null
        session = null
        client = null
        boundSocksPort = -1

        try {
            currentTracker?.close()
            log("SOCKS tracker closed")
        } catch (e: Exception) {
            log("SOCKS tracker close failed: ${e.message}")
        }

        try {
            currentSession?.close()
            log("SSH session closed")
        } catch (e: Exception) {
            log("SSH session close failed: ${e.message}")
        }

        try {
            currentClient?.stop()
            log("SSH client stopped")
        } catch (e: Exception) {
            log("SSH client stop failed: ${e.message}")
        }

        try {
            currentClient?.close()
            log("SSH client closed")
        } catch (e: Exception) {
            log("SSH client close failed: ${e.message}")
        }

        log("SSH tunnel stopped")
    }
}
