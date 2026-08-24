package com.kranos.sshproxyvpn.vpn

import android.content.Context
import android.content.Intent

const val VPN_STATE_ACTION = "com.kranos.sshproxyvpn.VPN_STATE_CHANGED"
const val VPN_STATE_EXTRA_STATUS = "status"
const val VPN_STATE_EXTRA_MESSAGE = "message"

enum class VpnConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTING,
    FAILED;

    val isActive: Boolean
        get() = this == CONNECTING || this == CONNECTED || this == RECONNECTING
}

data class VpnUiState(
    val status: VpnConnectionStatus = VpnConnectionStatus.DISCONNECTED,
    val message: String = "Not connected"
)

object VpnStateStore {
    private const val PREFS = "ssh_proxy_vpn_runtime_state"
    private const val KEY_STATUS = "status"
    private const val KEY_MESSAGE = "message"

    fun load(context: Context): VpnUiState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val statusName = prefs.getString(KEY_STATUS, VpnConnectionStatus.DISCONNECTED.name)
            ?: VpnConnectionStatus.DISCONNECTED.name
        val status = runCatching { VpnConnectionStatus.valueOf(statusName) }
            .getOrDefault(VpnConnectionStatus.DISCONNECTED)
        val message = prefs.getString(KEY_MESSAGE, defaultMessage(status)) ?: defaultMessage(status)
        return VpnUiState(status = status, message = message)
    }

    fun saveAndBroadcast(context: Context, status: VpnConnectionStatus, message: String = defaultMessage(status)) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STATUS, status.name)
            .putString(KEY_MESSAGE, message)
            .apply()

        context.sendBroadcast(
            Intent(VPN_STATE_ACTION)
                .setPackage(context.packageName)
                .putExtra(VPN_STATE_EXTRA_STATUS, status.name)
                .putExtra(VPN_STATE_EXTRA_MESSAGE, message)
        )
    }

    fun fromIntent(intent: Intent): VpnUiState {
        val statusName = intent.getStringExtra(VPN_STATE_EXTRA_STATUS)
            ?: VpnConnectionStatus.DISCONNECTED.name
        val status = runCatching { VpnConnectionStatus.valueOf(statusName) }
            .getOrDefault(VpnConnectionStatus.DISCONNECTED)
        val message = intent.getStringExtra(VPN_STATE_EXTRA_MESSAGE) ?: defaultMessage(status)
        return VpnUiState(status = status, message = message)
    }

    fun defaultMessage(status: VpnConnectionStatus): String = when (status) {
        VpnConnectionStatus.DISCONNECTED -> "Not connected"
        VpnConnectionStatus.CONNECTING -> "Preparing tunnel..."
        VpnConnectionStatus.CONNECTED -> "VPN is routing selected traffic"
        VpnConnectionStatus.RECONNECTING -> "Connection changed. Reconnecting..."
        VpnConnectionStatus.DISCONNECTING -> "Stopping VPN..."
        VpnConnectionStatus.FAILED -> "Connection failed"
    }
}
