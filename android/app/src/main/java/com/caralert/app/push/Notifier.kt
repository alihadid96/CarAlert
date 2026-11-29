package com.caralert.app.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.caralert.app.R
import com.caralert.app.ui.MainActivity

object Notifier {
    const val CH_ALERTS = "alerts_v1"
    const val CH_ESCALATION = "escalation_v1"
    private val ALERT_VIBRATION = longArrayOf(0, 400, 200, 400, 200, 600)
    private val ALARM_VIBRATION = longArrayOf(0, 1000, 500, 1000, 500, 1000, 500, 1000)

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val alerts = NotificationChannel(CH_ALERTS, ctx.getString(R.string.ch_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = ALERT_VIBRATION
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        val escalation = NotificationChannel(CH_ESCALATION, ctx.getString(R.string.ch_escalation), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = ALARM_VIBRATION
            val alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            // USAGE_ALARM → plays on the alarm stream, so it is loud even when the ringer is low
            setSound(alarm, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            setBypassDnd(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannels(listOf(alerts, escalation))
    }

    fun alertNotifId(alertId: String) = alertId.hashCode()
    fun alarmNotifId(alertId: String) = alertId.hashCode() + 1

    private fun openApp(ctx: Context, alertId: String): PendingIntent =
        PendingIntent.getActivity(ctx, alertId.hashCode(),
            Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_ALERT_ID, alertId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ackAction(ctx: Context, alertId: String, test: Boolean): NotificationCompat.Action {
        val pi = PendingIntent.getBroadcast(ctx, alertId.hashCode() + 7,
            Intent(ctx, AckReceiver::class.java).putExtra(AckReceiver.EXTRA_ALERT_ID, alertId).putExtra(AckReceiver.EXTRA_TEST, test),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(R.drawable.ic_notification, ctx.getString(R.string.ack_button), pi).build()
    }

    /** Opens the dialer with the customer's number (user still presses call – no permission, no cost to us). */
    private fun dialAction(ctx: Context, d: PushData): NotificationCompat.Action? {
        if (d.customerPhone.isBlank()) return null
        val pi = PendingIntent.getActivity(ctx, d.alertId.hashCode() + 9,
            Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + d.customerPhone)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(R.drawable.ic_notification, ctx.getString(R.string.call_customer), pi).build()
    }

    fun typeText(ctx: Context, type: String): String = when (type) {
        "double_parked" -> ctx.getString(R.string.type_double_parked)
        "window_open" -> ctx.getString(R.string.type_window_open)
        "door_open" -> ctx.getString(R.string.type_door_open)
        "hit" -> ctx.getString(R.string.type_hit)
        else -> ctx.getString(R.string.type_other)
    }

    private fun canPost(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    /** First notification: sound + vibration + "seen" button. */
    @android.annotation.SuppressLint("MissingPermission")
    fun showAlert(ctx: Context, d: PushData) {
        if (!canPost(ctx)) return
        val body = "👤 ${d.customerName} · 🚗 ${d.carName}\n" + typeText(ctx, d.type) +
            (if (d.message.isNotBlank()) "\n📝 ${d.message}" else "") +
            (if (!d.customerLinked) "\n⚠️ " + ctx.getString(R.string.customer_not_linked_warning) else "") + "\n🆔 ${d.ref}"
        val b = NotificationCompat.Builder(ctx, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.notif_new_alert, d.customerName) + if (d.test) " " + ctx.getString(R.string.test_label) else "")
            .setContentText(typeText(ctx, d.type))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setWhen(d.createdAtMillis).setShowWhen(true)
            .setAutoCancel(false)
            .setContentIntent(openApp(ctx, d.alertId))
            .addAction(ackAction(ctx, d.alertId, d.test))
        dialAction(ctx, d)?.let { b.addAction(it) }
        NotificationManagerCompat.from(ctx).notify(alertNotifId(d.alertId), b.build())
    }

    /** Escalation: insistent alarm sound (repeats until handled), vibration, full-screen activity when allowed. */
    @android.annotation.SuppressLint("MissingPermission")
    fun showEscalation(ctx: Context, d: PushData) {
        if (!canPost(ctx)) return
        NotificationManagerCompat.from(ctx).cancel(alertNotifId(d.alertId))
        val full = PendingIntent.getActivity(ctx, d.alertId.hashCode() + 3,
            AlarmActivity.intent(ctx, d), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = "👤 ${d.customerName} · 🚗 ${d.carName}\n${typeText(ctx, d.type)}" + (if (d.message.isNotBlank()) "\n📝 ${d.message}" else "") +
            (if (d.customerPhone.isNotBlank()) "\n📞 ${d.customerPhone}" else "")
        val b = NotificationCompat.Builder(ctx, CH_ESCALATION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.notif_urgent) + if (d.test) " " + ctx.getString(R.string.test_label) else "")
            .setContentText("${d.customerName}: ${typeText(ctx, d.type)}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .addAction(ackAction(ctx, d.alertId, d.test))
        dialAction(ctx, d)?.let { b.addAction(it) }
        val n = b.build()
        n.flags = n.flags or android.app.Notification.FLAG_INSISTENT
        NotificationManagerCompat.from(ctx).notify(alarmNotifId(d.alertId), n)
    }

    fun cancelNotifications(ctx: Context, alertId: String) {
        val nm = NotificationManagerCompat.from(ctx)
        nm.cancel(alertNotifId(alertId)); nm.cancel(alarmNotifId(alertId))
    }

    fun cancelAll(ctx: Context, alertId: String) {
        cancelNotifications(ctx, alertId)
        AlarmBus.dismiss(alertId)
    }

    fun canUseFullScreen(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 34) ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() else true
}
