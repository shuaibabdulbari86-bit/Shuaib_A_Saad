package com.example.locationlab

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * يستأنف التتبع بعد إعادة تشغيل الجوال أو تحديث التطبيق، بشرطين:
 *  - أن يكون المستخدم فعّل «الاستئناف التلقائي»
 *  - أن يكون التتبع قيد التشغيل قبل الإيقاف (لم يوقفه المستخدم بنفسه)
 * أندرويد يشترط إذن «السماح طوال الوقت» لخدمة موقع تبدأ من الخلفية.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(ctx: Context, intent: Intent) {
        val a = intent.action
        if (a != Intent.ACTION_BOOT_COMPLETED && a != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val p = ctx.getSharedPreferences("lab", Context.MODE_PRIVATE)
        if (!p.getBoolean("autostart", false) || !p.getBoolean("wasRunning", false)) return

        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val bg = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine || !bg) {
            alert(ctx, "لم يُستأنف التتبع: يلزم إذن الموقع «السماح طوال الوقت». افتح التطبيق وابدأ يدويًا.")
            return
        }
        try {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, TrackingService::class.java).setAction(TrackingService.ACTION_START)
            )
        } catch (e: Exception) {
            alert(ctx, "تعذّر استئناف التتبع تلقائيًا (${e.message}). افتح التطبيق وابدأ يدويًا.")
        }
    }

    private fun alert(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("alerts", "تنبيهات", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            ctx, 2, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, "alerts")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Location Lab")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify(2, n)
    }
}
