package com.caralert.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.caralert.app.R
import com.caralert.app.data.Api
import com.caralert.app.data.Prefs
import com.caralert.app.data.model.NotifSettings
import com.caralert.app.push.FcmSetup
import com.caralert.app.push.Notifier
import com.caralert.app.push.PushData
import com.caralert.app.ui.AppState
import com.caralert.app.ui.theme.Danger
import com.caralert.app.ui.theme.Ok
import com.caralert.app.ui.theme.Warn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Re-evaluates [block] whenever the screen resumes (e.g. after returning from system settings). */
@Composable
private fun <T> onResumeValue(block: () -> T): T {
    var value by remember { mutableStateOf(block()) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) value = block() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return value
}

private data class Readiness(val notifications: Boolean, val fullScreen: Boolean, val battery: Boolean)

private fun readiness(ctx: Context) = Readiness(
    notifications = NotificationManagerCompat.from(ctx).areNotificationsEnabled(),
    fullScreen = Notifier.canUseFullScreen(ctx),
    battery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName),
)

@SuppressLint("BatteryLife")
@Composable
fun NotificationSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberLoadable { Api.service.settings() }
    val ready = onResumeValue { readiness(ctx) }
    val sentMsg = stringResource(R.string.test_sent)
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun update(body: Map<String, Any>) = scope.launch {
        try { state.data = Api.service.updateSettings(body) } catch (e: Exception) {
            Toast.makeText(ctx, Api.errorMessage(e, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show()
        }
    }

    // Refresh when coming back from Telegram / system settings
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME && state.data != null) state.reload() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.notif_settings), onBack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Box(Modifier.padding(pad)) {
            LoadableContent(state) { s: NotifSettings ->
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

                    // --- How customers are notified
                    SectionCard(title = stringResource(R.string.customer_channel_title)) {
                        Text(stringResource(R.string.customer_channel_desc), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        if (s.available.telegram) Text("✅ @${s.telegramBot ?: ""}", fontWeight = FontWeight.SemiBold, color = Ok)
                        else Text(stringResource(R.string.telegram_not_configured), color = Danger)
                    }

                    // --- Escalation delay
                    SectionCard(title = stringResource(R.string.escalation_after)) {
                        var secs by remember(s.escalationSeconds) { mutableFloatStateOf(s.escalationSeconds.toFloat()) }
                        Text(stringResource(R.string.seconds_fmt, secs.roundToInt()), fontWeight = FontWeight.Bold)
                        Slider(secs, { secs = (it / 15f).roundToInt() * 15f }, valueRange = 15f..300f, steps = 18,
                            onValueChangeFinished = { update(mapOf("escalationSeconds" to secs.roundToInt())) })
                        Text(stringResource(R.string.escalation_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    // --- What the admin (you) receives on this phone
                    SectionCard(title = stringResource(R.string.admin_notifs_title)) {
                        ToggleRow(stringResource(R.string.push), stringResource(R.string.push_desc), s.pushEnabled && s.available.push, enabled = s.available.push,
                            note = if (!s.available.push) stringResource(R.string.unavailable_server) else null) { update(mapOf("pushEnabled" to it)) }
                        ToggleRow(stringResource(R.string.admin_on_escalation), stringResource(R.string.admin_on_escalation_desc), s.adminOnEscalation) { update(mapOf("adminOnEscalation" to it)) }
                        ToggleRow(stringResource(R.string.admin_copy_all), stringResource(R.string.admin_copy_all_desc), s.adminCopyAll) { update(mapOf("adminCopyAll" to it)) }
                    }

                    // --- Admin's own Telegram copy (optional)
                    if (s.available.telegram) SectionCard(title = stringResource(R.string.admin_telegram_title)) {
                        if (s.telegramLinked) {
                            ToggleRow(stringResource(R.string.telegram_linked), null, s.telegramEnabled) { update(mapOf("telegramEnabled" to it)) }
                            TextButton(onClick = { scope.launch { runCatching { state.data = Api.service.telegramUnlink() } } }) { Text(stringResource(R.string.telegram_unlink), color = Danger) }
                        } else {
                            Button(onClick = {
                                scope.launch {
                                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Api.service.telegramLink().url))) }
                                    catch (e: Exception) { Toast.makeText(ctx, Api.errorMessage(e, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show() }
                                }
                            }, shape = RoundedCornerShape(14.dp)) { Text(stringResource(R.string.telegram_connect)) }
                        }
                    }

                    // --- Readiness checklist for THIS (admin) phone
                    SectionCard(title = stringResource(R.string.readiness)) {
                        CheckRow(stringResource(R.string.perm_fcm), AppState.pushStatus == null && FcmSetup.ready, detail = AppState.pushStatus) {
                            scope.launch { AppState.pushStatus = FcmSetup.sync(ctx.applicationContext).exceptionOrNull()?.let { it.message ?: "error" } }
                        }
                        CheckRow(stringResource(R.string.perm_notifications), ready.notifications) {
                            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                        }
                        CheckRow(stringResource(R.string.perm_fullscreen), ready.fullScreen) {
                            if (Build.VERSION.SDK_INT >= 34) ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
                        }
                        CheckRow(stringResource(R.string.perm_battery), ready.battery) {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                                .onFailure { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        }
                    }

                    // --- Tests
                    SectionCard(title = stringResource(R.string.tests)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    runCatching { Api.service.sendTest(mapOf("kind" to "alert")) }
                                        .onSuccess { Toast.makeText(ctx, sentMsg, Toast.LENGTH_SHORT).show() }
                                        .onFailure { Toast.makeText(ctx, Api.errorMessage(it, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show() }
                                }
                            }, Modifier.weight(1f)) { Text(stringResource(R.string.test_alert)) }
                            OutlinedButton(onClick = {
                                Notifier.showEscalation(ctx, PushData("escalation", "00000000-0000-0000-0000-000000000001", "CA-TEST", "double_parked", "",
                                    "TEST", "TEST", "", customerLinked = true, createdAtMillis = System.currentTimeMillis(), test = true))
                            }, Modifier.weight(1f)) { Text(stringResource(R.string.test_alarm)) }
                        }
                    }

                    Text(stringResource(R.string.honest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, ok: Boolean, detail: String? = null, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✅" else "⚠️")
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label)
            if (!ok && detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Warn)
        }
        if (ok) Text(stringResource(R.string.ok), color = Ok, fontWeight = FontWeight.SemiBold)
        else TextButton(onClick = onFix) { Text(stringResource(R.string.fix)) }
    }
}

@Composable
private fun ToggleRow(title: String, desc: String?, checked: Boolean, enabled: Boolean = true, note: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            desc?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked, onChange, enabled = enabled)
    }
}

// ---------------- Account ----------------
@Composable
fun AccountScreen(onBack: () -> Unit, onLoggedOut: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberLoadable { Api.service.me() }
    var showPw by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    val savedMsg = stringResource(R.string.saved)

    fun toastErr(e: Throwable) = Toast.makeText(ctx, Api.errorMessage(e, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show()

    Scaffold(topBar = { BackTopBar(stringResource(R.string.account), onBack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Box(Modifier.padding(pad)) {
            LoadableContent(state) { u ->
                var name by remember(u) { mutableStateOf(u.name) }
                var phone by remember(u) { mutableStateOf(u.phone.orEmpty()) }
                Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionCard {
                        InfoRow(stringResource(R.string.email), u.email)
                        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(phone, { phone = it }, label = { Text(stringResource(R.string.phone)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), supportingText = { Text(stringResource(R.string.phone_help)) })
                        Button(onClick = {
                            scope.launch {
                                runCatching { Api.service.updateMe(mapOf("name" to name.trim(), "phone" to phone.trim().ifEmpty { null })) }
                                    .onSuccess { Prefs.user = it; state.data = it; Toast.makeText(ctx, savedMsg, Toast.LENGTH_SHORT).show() }
                                    .onFailure { toastErr(it) }
                            }
                        }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.save)) }
                    }
                    OutlinedButton(onClick = { showPw = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.change_password)) }
                    OutlinedButton(onClick = {
                        scope.launch { FcmSetup.unregister(); Prefs.logout(); onLoggedOut() }
                    }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.logout)) }
                    TextButton(onClick = { showDelete = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.delete_account), color = Danger) }
                }
            }
        }
    }

    if (showPw) {
        var cur by remember { mutableStateOf("") }
        var new by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPw = false },
            title = { Text(stringResource(R.string.change_password)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(cur, { cur = it }, label = { Text(stringResource(R.string.current_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(new, { new = it }, label = { Text(stringResource(R.string.new_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = new.length >= 8, onClick = {
                    scope.launch {
                        runCatching { Api.service.changePassword(mapOf("currentPassword" to cur, "newPassword" to new)) }
                            .onSuccess { showPw = false; Toast.makeText(ctx, savedMsg, Toast.LENGTH_SHORT).show() }
                            .onFailure { toastErr(it) }
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { showPw = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (showDelete) {
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.delete_account)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.delete_account_confirm))
                    OutlinedTextField(pw, { pw = it }, label = { Text(stringResource(R.string.password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { Api.service.deleteMe(mapOf("password" to pw)) }
                            .onSuccess { showDelete = false; Prefs.logout(); onLoggedOut() }
                            .onFailure { toastErr(it) }
                    }
                }) { Text(stringResource(R.string.delete), color = Danger) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
