package com.caralert.app

import android.app.Application
import com.caralert.app.data.Prefs
import com.caralert.app.push.FcmSetup
import com.caralert.app.push.Notifier

class CarAlertApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Notifier.createChannels(this)
        // Firebase is initialised from the config our own server provides (no google-services.json in the APK)
        FcmSetup.initFromCache(this)
    }
}
