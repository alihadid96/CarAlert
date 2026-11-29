package com.caralert.app.push

import android.content.Context
import android.os.Build
import android.util.Log
import com.caralert.app.data.Api
import com.caralert.app.data.Prefs
import com.caralert.app.data.model.FcmConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

object FcmSetup {
    private const val TAG = "FcmSetup"

    fun initFromCache(context: Context) {
        Prefs.fcmConfig?.let { init(context, it) }
    }

    /** Initialise the default FirebaseApp with options from our server. Returns true if Firebase is ready. */
    fun init(context: Context, cfg: FcmConfig): Boolean = try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            val options = FirebaseOptions.Builder()
                .setApiKey(cfg.apiKey)
                .setApplicationId(cfg.appId)
                .setProjectId(cfg.projectId)
                .setGcmSenderId(cfg.senderId)
                .build()
            FirebaseApp.initializeApp(context, options)
        }
        FirebaseMessaging.getInstance().isAutoInitEnabled = true
        true
    } catch (e: Exception) {
        Log.e(TAG, "Firebase init failed", e); false
    }

    val ready: Boolean get() = runCatching { FirebaseApp.getInstance(); true }.getOrDefault(false)

    /**
     * Fetch server config, init Firebase, get the FCM token and register it with our backend
     *. Safe to call often.
     */
    suspend fun sync(context: Context): Result<String> = runCatching {
        val cfg = Api.service.config()
        if (cfg.fcm == null) error("push_not_configured")
        Prefs.fcmConfig = cfg.fcm
        if (!init(context, cfg.fcm)) error("firebase_init_failed")
        val token = FirebaseMessaging.getInstance().token.await()
        register(token)
        token
    }

    suspend fun register(token: String) {
        if (!Prefs.loggedIn) return
        Api.service.registerDevice(mapOf("fcmToken" to token, "label" to "${Build.MANUFACTURER} ${Build.MODEL}"))
        Prefs.registeredFcmToken = token
    }

    suspend fun unregister() {
        val t = Prefs.registeredFcmToken ?: return
        runCatching { Api.service.unregisterDevice(mapOf("fcmToken" to t)) }
        Prefs.registeredFcmToken = null
    }
}
