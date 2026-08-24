package com.kranos.sshproxyvpn.vpn

import android.content.Context
import android.os.ParcelFileDescriptor
import com.LondonX.tun2socks.Tun2Socks
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class Tun2SocksBridge(
    private val context: Context,
    private val tunFd: ParcelFileDescriptor,
    private val mtu: Int,
    private val vpnIpAddress: String,
    private val vpnNetMask: String,
    private val socksHost: String,
    private val socksPort: Int,
    private val udpGatewayHost: String? = null,
    private val udpGatewayPort: Int = 0,
    private val log: (String) -> Unit = {}
) {
    private val stopRequested = AtomicBoolean(false)
    private val startedLatch = CountDownLatch(1)

    @Volatile
    private var thread: Thread? = null

    fun start() {
        Tun2Socks.initialize(context.applicationContext)
        stopRequested.set(false)
        runCatching {
            Tun2Socks.stopTun2Socks()
            Thread.sleep(150L)
        }.onFailure {
            log("Pre-start tun2socks reset failed: ${it.message}")
        }

        thread = Thread {
            log("Starting LondonX tun2socks -> SOCKS $socksHost:$socksPort")

            try {
                startedLatch.countDown()

                val udpGatewayArgs = if (!udpGatewayHost.isNullOrBlank() && udpGatewayPort > 0) {
                    val address = "${udpGatewayHost.trim()}:$udpGatewayPort"
                    log("BadVPN UDP gateway enabled: $address")
                    listOf("--udpgw-remote-server-addr", address)
                } else {
                    emptyList()
                }

                val ok = Tun2Socks.startTun2Socks(
                    Tun2Socks.LogLevel.ERROR,
                    tunFd,
                    mtu,
                    socksHost,
                    socksPort,
                    vpnIpAddress,
                    null,
                    vpnNetMask,
                    false,
                    udpGatewayArgs
                )

                log("tun2socks stopped, success=$ok")
            } catch (t: Throwable) {
                log("tun2socks crashed/stopped with error: ${t.message}")
            } finally {
                stopRequested.set(true)
            }
        }.apply {
            name = "LondonX-tun2socks"
            start()
        }
    }

    fun stop() {
        if (!stopRequested.compareAndSet(false, true)) {
            return
        }

        log("Stopping LondonX tun2socks")

        runCatching {
            startedLatch.await(700, TimeUnit.MILLISECONDS)
        }

        repeat(3) { index ->
            runCatching {
                Tun2Socks.stopTun2Socks()
            }.onFailure {
                log("tun2socks stop attempt ${index + 1} failed: ${it.message}")
            }

            try {
                Thread.sleep(300L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }

        val worker = thread

        if (worker != null && worker != Thread.currentThread()) {
            try {
                worker.join(5_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }

            if (worker.isAlive) {
                log("tun2socks thread is still alive after stop timeout; continuing cleanup")
            } else {
                log("tun2socks thread stopped")
            }
        }

        thread = null
    }
}
