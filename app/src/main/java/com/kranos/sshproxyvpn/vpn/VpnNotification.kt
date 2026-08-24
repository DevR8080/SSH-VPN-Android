package com.kranos.sshproxyvpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.kranos.sshproxyvpn.MainActivity
import com.kranos.sshproxyvpn.R

object VpnNotification {
    const val CHANNEL_ID = "ssh_proxy_vpn_channel"
    const val NOTIFICATION_ID = 1001

    fun create(context: Context, title: String, message: String): Notification {
        ensureChannel(context)

        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_noti)
            .setContentTitle(title)
            .setContentText(message)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SSH Proxy VPN",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Connection status for the VPN tunnel"
        }
        manager.createNotificationChannel(channel)
    }
}
