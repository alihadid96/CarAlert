package com.caralert.app.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.*
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.caralert.app.data.Prefs
import com.caralert.app.push.FcmSetup
import com.caralert.app.ui.screens.*
import com.caralert.app.ui.theme.CarAlertTheme
import kotlinx.coroutines.launch

/** Small app-wide observable state. */
object AppState {
    var theme by mutableStateOf("system")
    var loggedIn by mutableStateOf(false)
    var pushStatus by mutableStateOf<String?>(null)   // null = ok, else reason
}

class MainActivity : AppCompatActivity() {
    companion object { const val EXTRA_ALERT_ID = "alertId" }

    private var pendingAlert by mutableStateOf<String?>(null)
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Arabic is the default language on first launch; English can be chosen in Settings.
        if (!Prefs.languageInitialized) {
            Prefs.languageInitialized = true
            if (AppCompatDelegate.getApplicationLocales().isEmpty) {
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("ar"))
            }
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppState.theme = Prefs.theme
        AppState.loggedIn = Prefs.loggedIn
        pendingAlert = intent.getStringExtra(EXTRA_ALERT_ID)

        setContent {
            CarAlertTheme(AppState.theme) {
                val nav = rememberNavController()
                AppNav(nav, AppState.loggedIn)
                LaunchedEffect(pendingAlert, AppState.loggedIn) {
                    val id = pendingAlert
                    if (id != null && AppState.loggedIn) { nav.navigate("alert/$id"); pendingAlert = null }
                }
                LaunchedEffect(AppState.loggedIn) {
                    if (AppState.loggedIn) onLoggedIn()
                    else if (nav.currentDestination?.route !in listOf("login", "register")) nav.navigate("login") { popUpTo(0) }
                }
            }
        }
    }

    private fun onLoggedIn() {
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        lifecycleScope.launch {
            AppState.pushStatus = FcmSetup.sync(applicationContext).exceptionOrNull()?.let { it.message ?: "error" }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_ALERT_ID)?.let { pendingAlert = it }
    }
}

@Composable
fun AppNav(nav: NavHostController, loggedIn: Boolean) {
    val start = remember { if (loggedIn) "home" else "login" }
    NavHost(nav, startDestination = start) {
        composable("login") { LoginScreen(onDone = { nav.navigate("home") { popUpTo(0) } }, onRegister = { nav.navigate("register") }) }
        composable("register") { RegisterScreen(onDone = { nav.navigate("home") { popUpTo(0) } }, onBack = { nav.popBackStack() }) }
        composable("home") { HomeScreen(nav) }
        composable("customer/new") { CustomerEditScreen(null, onBack = { nav.popBackStack() }, onSaved = { id -> nav.popBackStack(); nav.navigate("customer/$id") }) }
        composable("customer/{id}") { CustomerDetailScreen(it.arguments!!.getString("id")!!, nav) }
        composable("customer/{id}/edit") { e -> CustomerEditScreen(e.arguments!!.getString("id"), onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() }) }
        composable("car/new/{customerId}") { e ->
            CarEditScreen(null, e.arguments!!.getString("customerId"), onBack = { nav.popBackStack() }, onSaved = { id -> nav.popBackStack(); nav.navigate("car/$id") })
        }
        composable("car/{id}") { CarDetailScreen(it.arguments!!.getString("id")!!, nav) }
        composable("car/{id}/edit") { e -> CarEditScreen(e.arguments!!.getString("id"), null, onBack = { nav.popBackStack() }, onSaved = { nav.popBackStack() }) }
        composable("alert/{id}") { AlertDetailScreen(it.arguments!!.getString("id")!!, onBack = { nav.popBackStack() }) }
        composable("settings/notifications") { NotificationSettingsScreen(onBack = { nav.popBackStack() }) }
        composable("settings/account") {
            AccountScreen(onBack = { nav.popBackStack() }, onLoggedOut = { AppState.loggedIn = false; nav.navigate("login") { popUpTo(0) } })
        }
    }
}
