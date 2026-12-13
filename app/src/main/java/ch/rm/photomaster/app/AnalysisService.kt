package ch.rm.photomaster.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/** Hält die App beim Analysieren im Vordergrund, damit Android sie nicht beendet, wenn der Bildschirm ausgeht. */
class AnalysisService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("pm", "PhotoChaos", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "pm")
            .setContentTitle("PhotoChaos © RM")
            .setContentText("Fotos werden analysiert und sortiert …")
            .setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setOngoing(true)
            .build()
        try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        fun start(ctx: Context) { try { ctx.startForegroundService(Intent(ctx, AnalysisService::class.java)) } catch (e: Exception) { } }
        fun stop(ctx: Context) { try { ctx.stopService(Intent(ctx, AnalysisService::class.java)) } catch (e: Exception) { } }
    }
}
