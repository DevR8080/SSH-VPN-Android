package com.kranos.sshproxyvpn.data

data class VpnConfig(
    val sshHost: String = "",
    val sshPort: Int = 22,
    val sshUsername: String = "",
    val sshPassword: String = "",
    val socksHost: String = "127.0.0.1",
    val socksPort: Int = 1080,
    val mtu: String = "1500",
    val vpnAddress: String = "10.10.0.2",
    val vpnNetmask: String = "255.255.255.0",
    val dnsServer: String = "1.1.1.1",
    val reconnectAttempts: Int = 10,
    val selectedApps: Set<String> = emptySet()
) {
    fun requireValid(): VpnConfig {
        require(sshHost.isNotBlank()) { "SSH host is required" }
        require(sshUsername.isNotBlank()) { "SSH username is required" }
        require(sshPassword.isNotBlank()) { "SSH password is required" }
        require(sshPort in 1..65535) { "SSH port must be 1-65535" }
        require(socksPort in 1..65535) { "SOCKS port must be 1-65535" }
        require((mtu.toIntOrNull() ?: 0) in 576..9000) { "MTU must be 576-9000" }
        require(reconnectAttempts in 0..100) { "Reconnect attempts must be 0-100" }
        return this
    }
}
