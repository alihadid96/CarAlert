package com.caralert.app.data

import android.content.Context
import android.content.SharedPreferences
import com.caralert.app.BuildConfig
import com.caralert.app.data.model.FcmConfig
import com.caralert.app.data.model.User

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("caralert", Context.MODE_PRIVATE)
    }

    var serverUrl: String
        get() = sp.getString("server", null) ?: BuildConfig.DEFAULT_SERVER
        set(v) = sp.edit().putString("server", v.trim().trimEnd('/')).apply()

    var token: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit().putString("token", v).apply()

    var user: User?
        get() = sp.getString("user", null)?.let { runCatching { Api.gson.fromJson(it, User::class.java) }.getOrNull() }
        set(v) = sp.edit().putString("user", v?.let { Api.gson.toJson(it) }).apply()

    /** "system" | "light" | "dark" */
    var theme: String
        get() = sp.getString("theme", "system")!!
        set(v) = sp.edit().putString("theme", v).apply()

    var fcmConfig: FcmConfig?
        get() = sp.getString("fcm", null)?.let { runCatching { Api.gson.fromJson(it, FcmConfig::class.java) }.getOrNull() }
        set(v) = sp.edit().putString("fcm", v?.let { Api.gson.toJson(it) }).apply()

    var registeredFcmToken: String?
        get() = sp.getString("fcm_token", null)
        set(v) = sp.edit().putString("fcm_token", v).apply()

    var languageInitialized: Boolean
        get() = sp.getBoolean("lang_init", false)
        set(v) = sp.edit().putBoolean("lang_init", v).apply()

    val loggedIn get() = !token.isNullOrEmpty()

    fun logout() {
        sp.edit().remove("token").remove("user").remove("fcm_token").apply()
    }
}
