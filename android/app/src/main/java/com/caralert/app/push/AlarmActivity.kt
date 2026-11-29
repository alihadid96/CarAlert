package com.caralert.app.push

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.caralert.app.R
import kotlinx.coroutines.launch

/** Full-screen urgent alarm shown on escalation (over the lock screen where Android allows it). */
class AlarmActivity : AppCompatActivity() {
    companion object {
        fun intent(ctx: Context, d: PushData) = Intent(ctx, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            .putExtras(d.toBundle())
    }

    private var data by mutableStateOf<PushData?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
            getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        data = intent.extras?.let { PushData.from(it) }
        lifecycleScope.launch {
            AlarmBus.dismissed.collect { if (it == data?.alertId) finish() }
        }
        setContent {
            val d = data ?: return@setContent
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            Box(
                Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFB91C1C), Color(0xFF7C2D12)))),
                contentAlignment = Alignment.Center,
            ) {
                Column(Modifier.padding(28.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🚨", fontSize = 80.sp)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.alarm_title), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(20.dp))
                    Text("👤 ${d.customerName}", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("🚗 ${d.carName}", color = Color.White.copy(alpha = .9f), fontSize = 18.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(Notifier.typeText(this@AlarmActivity, d.type), color = Color.White, fontSize = 22.sp, textAlign = TextAlign.Center)
                    if (d.message.isNotBlank()) {
                        Spacer(Modifier.height(8.dp)); Text("📝 ${d.message}", color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(d.ref, color = Color.White.copy(alpha = .7f))
                    Spacer(Modifier.height(36.dp))
                    Button(
                        onClick = {
                            busy = true
                            lifecycleScope.launch {
                                error = AckReceiver.acknowledge(applicationContext, d.alertId, d.test, "app")
                                busy = false
                                if (error == null) finish()
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(72.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFB91C1C)),
                    ) { Text(stringResource(R.string.ack_button), fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                    if (d.customerPhone.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + d.customerPhone))) },
                            modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) { Text("📞 " + stringResource(R.string.call_customer) + "  " + d.customerPhone, fontSize = 18.sp) }
                    }
                    error?.let { Spacer(Modifier.height(12.dp)); Text(it, color = Color.White) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.extras?.let { data = PushData.from(it) }
    }
}
