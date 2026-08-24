package com.kranos.sshproxyvpn.data

import android.content.Context

class ConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("ssh_proxy_vpn_prefs", Context.MODE_PRIVATE)

    fun load(): VpnConfig = VpnConfig(
        sshHost = prefs.getString("sshHost", "") ?: "",
        sshPort = prefs.getInt("sshPort", 22),
        sshUsername = prefs.getString("sshUsername", "") ?: "",
        sshPassword = prefs.getString("sshPassword", "") ?: "",
        socksHost = prefs.getString("socksHost", "127.0.0.1") ?: "127.0.0.1",
        socksPort = prefs.getInt("socksPort", 1080),
        mtu = prefs.getString("mtu", "1500") ?: "1500",
        vpnAddress = prefs.getString("vpnAddress", "10.10.0.2") ?: "10.10.0.2",
        vpnNetmask = prefs.getString("vpnNetmask", "255.255.255.0") ?: "255.255.255.0",
        dnsServer = prefs.getString("dnsServer", "1.1.1.1") ?: "1.1.1.1",
        reconnectAttempts = prefs.getInt("reconnectAttempts", 10),
        selectedApps = prefs.getStringSet("selectedApps", emptySet()) ?: emptySet()
    )

    fun save(config: VpnConfig) {
        prefs.edit()
            .putString("sshHost", config.sshHost.trim())
            .putInt("sshPort", config.sshPort)
            .putString("sshUsername", config.sshUsername.trim())
            .putString("sshPassword", config.sshPassword)
            .putString("socksHost", config.socksHost.trim())
            .putInt("socksPort", config.socksPort)
            .putString("mtu", config.mtu.trim())
            .putString("vpnAddress", config.vpnAddress.trim())
            .putString("vpnNetmask", config.vpnNetmask.trim())
            .putString("dnsServer", config.dnsServer.trim())
            .putInt("reconnectAttempts", config.reconnectAttempts)
            .putStringSet("selectedApps", config.selectedApps)
            .apply()
    }
}
