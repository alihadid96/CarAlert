package com.caralert.app.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.caralert.app.R
import com.caralert.app.data.Api
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Handles the "تم الاطلاع" button inside notifications. */
class AckReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_ALERT_ID = "alertId"
        const val EXTRA_TEST = "test"

        /** Acknowledge on the server and stop local alarms. Returns null on success or an error message. */
        suspend fun acknowledge(ctx: Context, alertId: String, test: Boolean, via: String): String? {
            Notifier.cancelNotifications(ctx, alertId)   // stop the sound immediately
            if (test) { AlarmBus.dismiss(alertId); return null }
            return try {
                Api.service.ack(alertId, mapOf("via" to via)); AlarmBus.dismiss(alertId); null
            } catch (e: Exception) {
                Api.errorMessage(e, ctx.getString(R.string.error_network))
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ALERT_ID) ?: return
        val test = intent.getBooleanExtra(EXTRA_TEST, false)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val err = acknowledge(context.applicationContext, id, test, "notification")
            withContext(Dispatchers.Main) {
                Toast.makeText(context, err ?: context.getString(R.string.acknowledged), Toast.LENGTH_SHORT).show()
            }
            pending.finish()
        }
    }
}
