package com.caralert.app.push

import com.caralert.app.data.Prefs
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/** Admin phone only: customers receive their alerts on Telegram and never install the app. */
class PushService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        if (!Prefs.loggedIn) return
        runBlocking { runCatching { FcmSetup.register(token) } }
    }

    override fun onMessageReceived(msg: RemoteMessage) {
        val d = PushData.from(msg.data)
        if (d.alertId.isEmpty() || !Prefs.loggedIn) return
        when (d.kind) {
            "alert" -> Notifier.showAlert(this, d)
            "escalation" -> Notifier.showEscalation(this, d)
            "dismiss" -> Notifier.cancelAll(this, d.alertId)
        }
    }
}
