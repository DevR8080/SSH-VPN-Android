package com.kranos.sshproxyvpn.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

class InstalledAppsRepository(private val context: Context) {
    fun loadInstalledApps(): List<InstalledApp> {
        val packageManager = context.packageManager
        val launcherPackages = loadLauncherPackages(packageManager)
        val installedApplications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getInstalledApplications(
                PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(PackageManager.MATCH_ALL)
        }

        return installedApplications
            .asSequence()
            .filter { it.packageName != context.packageName }
            .filter { appInfo ->
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                !isSystem && !isUpdatedSystem
            }
            .map { appInfo -> appInfo.toInstalledApp(packageManager, launcherPackages) }
            .distinctBy { it.packageName }
            .sortedWith(
                compareBy<InstalledApp> { it.label.lowercase() }
                    .thenBy { it.packageName }
            )
            .toList()
    }

    fun loadLaunchableApps(): List<InstalledApp> = loadInstalledApps()

    private fun loadLauncherPackages(packageManager: PackageManager): Set<String> {
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }

        return resolveInfos
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }

    private fun ApplicationInfo.toInstalledApp(
        packageManager: PackageManager,
        launcherPackages: Set<String>
    ): InstalledApp {
        val isSystem = (flags and ApplicationInfo.FLAG_SYSTEM) != 0
        return InstalledApp(
            label = loadLabel(packageManager).toString().ifBlank { packageName },
            packageName = packageName,
            icon = runCatching { loadIcon(packageManager) }.getOrNull(),
            isSystemApp = isSystem,
            hasLauncher = packageName in launcherPackages
        )
    }
}
