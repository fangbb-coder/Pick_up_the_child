package com.fbb.pickup.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.fbb.pickup.MainActivity

/**
 * 通知与提醒。
 * 提醒通道本身静音，声音与震动由我们手动控制，方便在设置里开关。
 */
class Notifier(private val ctx: Context) {

    private val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensureChannels() {
        val svc = NotificationChannel(CH_SERVICE, "监听服务", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            description = "常驻通知，提示监听是否在运行"
        }
        val alert = NotificationChannel(CH_ALERT, "接近提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
            description = "孩子接近或到达时的预警"
        }
        nm.createNotificationChannel(svc)
        nm.createNotificationChannel(alert)
    }

    fun serviceNotification(summary: String): Notification {
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("接孩子 · 监听中")
            .setContentText(summary)
            .setContentIntent(pi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    fun updateService(summary: String) {
        try {
            nm.notify(ID_SERVICE, serviceNotification(summary))
        } catch (e: Exception) {
            // 通知权限被关时忽略
        }
    }

    fun alert(id: Int, title: String, text: String, sound: Boolean, vibrate: Boolean) {
        val pi = PendingIntent.getActivity(
            ctx, id, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .build()
        try {
            nm.notify(id, n)
        } catch (e: Exception) {
            // 忽略
        }
        if (sound) playSound()
        if (vibrate) vibrate()
    }

    private fun playSound() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val ring = RingtoneManager.getRingtone(ctx, uri) ?: return
            ring.play()
        } catch (e: Exception) {
            // 忽略
        }
    }

    private fun vibrate() {
        try {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!v.hasVibrator()) return
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 250, 400), -1))
        } catch (e: Exception) {
            // 忽略
        }
    }

    companion object {
        const val CH_SERVICE = "pickup_service"
        const val CH_ALERT = "pickup_alert"
        const val ID_SERVICE = 1001
    }
}
