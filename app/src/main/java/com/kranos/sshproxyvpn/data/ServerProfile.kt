package com.kranos.sshproxyvpn.data

data class ServerProfile(
    val id: String,
    val name: String,
    val location: String,
    val host: String,
    val sshPort: Int = 22,
    val dns: String = "1.1.1.1",
    val mtu: Int = 1500
)
