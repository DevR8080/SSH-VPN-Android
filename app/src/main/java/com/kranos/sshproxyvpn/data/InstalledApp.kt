package com.kranos.sshproxyvpn.data

import android.graphics.drawable.Drawable

data class InstalledApp(
    val label: String,
    val packageName: String,
    val icon: Drawable?,
    val isSystemApp: Boolean = false,
    val hasLauncher: Boolean = false
)
