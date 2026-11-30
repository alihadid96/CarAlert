package com.caralert.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.caralert.app.R
import com.caralert.app.data.Api
import com.caralert.app.data.model.Car
import com.caralert.app.sticker.StickerRenderer
import com.caralert.app.ui.Fmt
import com.caralert.app.ui.theme.Ok
import com.caralert.app.ui.theme.Warn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CarEditScreen(carId: String?, customerId: String?, onBack: () -> Unit, onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var brand by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var color by remember { mutableStateOf("") }
    var plate by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(carId) {
        if (carId != null) runCatching { Api.service.car(carId) }.onSuccess {
            name = it.name; brand = it.brand.orEmpty(); model = it.model.orEmpty(); color = it.color.orEmpty(); plate = it.plate.orEmpty()
        }.onFailure { error = Api.errorMessage(it, ctx.getString(R.string.error_network)) }
    }

    Scaffold(topBar = { BackTopBar(stringResource(if (carId == null) R.string.add_car else R.string.edit_car), onBack) },
        containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.car_name)) }, placeholder = { Text("سيارة أحمد") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(brand, { brand = it }, label = { Text(stringResource(R.string.brand)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(model, { model = it }, label = { Text(stringResource(R.string.model)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(color, { color = it }, label = { Text(stringResource(R.string.color)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(plate, { plate = it }, label = { Text(stringResource(R.string.plate)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            val body = mapOf("name" to name.trim(), "brand" to brand.trim(), "model" to model.trim(), "color" to color.trim(), "plate" to plate.trim().ifEmpty { null })
                            val car = if (carId == null) Api.service.createCar(body + ("customerId" to customerId)) else Api.service.updateCar(carId, body)
                            onSaved(car.id)
                        } catch (e: Exception) { error = Api.errorMessage(e, ctx.getString(R.string.error_network)) }
                        busy = false
                    }
                },
                enabled = !busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
            ) { Text(stringResource(R.string.save)) }
        }
    }
}

@Composable
fun CarDetailScreen(carId: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberLoadable(carId) { Api.service.car(carId) }
    val history = rememberLoadable(carId) { Api.service.alerts(carId = carId, limit = 50) }
    var confirm by remember { mutableStateOf<String?>(null) }   // "delete" | "regen"

    fun mutate(block: suspend () -> Car?) = scope.launch {
        try { block()?.let { state.data = it } } catch (e: Exception) {
            Toast.makeText(ctx, Api.errorMessage(e, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        topBar = {
            BackTopBar(state.data?.name ?: "", { nav.popBackStack() }) {
                IconButton(onClick = { nav.navigate("car/$carId/edit") }) { Icon(Icons.Filled.Edit, null) }
                IconButton(onClick = { confirm = "delete" }) { Icon(Icons.Filled.Delete, null) }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.padding(pad)) {
            LoadableContent(state) { car ->
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                car.customerName?.let { Text("👤 $it", fontWeight = FontWeight.Bold, modifier = Modifier.clickable { nav.navigate("customer/${car.customerId}") }) }
                                Text(listOfNotNull(car.brand, car.model, car.color).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.SemiBold)
                                car.plate?.let { Text("🔢 $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Text("📷 ${stringResource(R.string.scans)}: ${car.scanCount}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            StatusPill(stringResource(if (car.active) R.string.active else R.string.inactive), if (car.active) Ok else Warn)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.qr_active), Modifier.weight(1f))
                            Switch(car.active, onCheckedChange = { v -> mutate { Api.service.updateCar(carId, mapOf("active" to v)) } })
                        }
                    }
                    StickerCard(car) { confirm = "regen" }
                    SectionCard(title = stringResource(R.string.history)) {
                        val list = history.data
                        if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (list.isEmpty()) Text(stringResource(R.string.no_alerts), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else list.forEach { a -> Box(Modifier.padding(vertical = 4.dp)) { AlertRow(a) { nav.navigate("alert/${a.id}") } } }
                    }
                }
            }
        }
    }

    when (confirm) {
        "delete" -> ConfirmDialog(stringResource(R.string.delete_car_confirm), onDismiss = { confirm = null }, onConfirm = {
            scope.launch { runCatching { Api.service.deleteCar(carId) }.onSuccess { nav.popBackStack() } }
        })
        "regen" -> ConfirmDialog(stringResource(R.string.regenerate_confirm), onDismiss = { confirm = null }, onConfirm = {
            mutate { Api.service.regenerateQr(carId) }
        })
    }
}

@Composable
private fun StickerCard(car: Car, onRegenerate: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sizeCm by remember { mutableIntStateOf(10) }
    val title = stringResource(R.string.sticker_title)
    val sub = stringResource(R.string.sticker_sub)
    val hint = stringResource(R.string.print_hint)
    val savedMsg = stringResource(R.string.saved_to_downloads)
    val preview = remember(car.qrUrl) { StickerRenderer.render(car.qrUrl, title, sub, 720).asImageBitmap() }
    val safeName = car.name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").take(30)

    fun export(pdf: Boolean, shareOnly: Boolean) = scope.launch {
        val file = withContext(Dispatchers.IO) {
            if (pdf) StickerRenderer.pdfFile(ctx, car.qrUrl, title, sub, sizeCm, safeName, hint)
            else StickerRenderer.pngFile(ctx, car.qrUrl, title, sub, sizeCm, safeName)
        }
        val mime = if (pdf) "application/pdf" else "image/png"
        val saved = !shareOnly && withContext(Dispatchers.IO) { StickerRenderer.saveToDownloads(ctx, file, mime) }
        if (saved) Toast.makeText(ctx, savedMsg, Toast.LENGTH_SHORT).show() else StickerRenderer.share(ctx, file, mime)
    }

    SectionCard(title = stringResource(R.string.qr_generator)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(preview, null, Modifier.fillMaxWidth(0.75f))
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.sticker_size), fontWeight = FontWeight.SemiBold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StickerRenderer.SIZES_CM.forEach { cm -> FilterChip(sizeCm == cm, { sizeCm = cm }, { Text("$cm cm") }) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { export(pdf = false, shareOnly = false) }, Modifier.weight(1f)) { Icon(Icons.Filled.Image, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.save_png)) }
            Button(onClick = { export(pdf = true, shareOnly = false) }, Modifier.weight(1f)) { Icon(Icons.Filled.Print, null); Spacer(Modifier.width(6.dp)); Text("PDF") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { export(pdf = true, shareOnly = true) }, Modifier.weight(1f)) { Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.share)) }
            OutlinedButton(onClick = onRegenerate, Modifier.weight(1f)) { Icon(Icons.Filled.Autorenew, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.regenerate_qr)) }
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AlertDetailScreen(alertId: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberLoadable(alertId) { Api.service.alert(alertId) }
    var busy by remember { mutableStateOf(false) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.alert_details), onBack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Box(Modifier.padding(pad)) {
            LoadableContent(state) { a ->
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionCard {
                        Text(com.caralert.app.push.Notifier.typeText(ctx, a.type), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (!a.message.isNullOrBlank()) { Spacer(Modifier.height(6.dp)); Text("📝 ${a.message}") }
                        Spacer(Modifier.height(10.dp))
                        InfoRow(stringResource(R.string.alert_id), a.ref)
                        InfoRow(stringResource(R.string.customer), a.customerName.orEmpty())
                        InfoRow(stringResource(R.string.car), a.carName.orEmpty())
                        InfoRow(stringResource(R.string.time), Fmt.dateTime(a.createdAt))
                        InfoRow(stringResource(R.string.ack_time), a.acknowledgedAt?.let { Fmt.dateTime(it) } ?: "—")
                        a.ackVia?.let { InfoRow(stringResource(R.string.ack_via), it) }
                        InfoRow(stringResource(R.string.escalation), Fmt.escalation(ctx, a.escalationState) + (a.escalatedAt?.let { " · " + Fmt.dateTime(it) } ?: ""))
                    }
                    if (a.acknowledgedAt == null) {
                        Button(
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        Api.service.ack(a.id).alert?.let { state.data = it }
                                        com.caralert.app.push.Notifier.cancelAll(ctx, a.id)
                                    } catch (e: Exception) {
                                        Toast.makeText(ctx, Api.errorMessage(e, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show()
                                    }
                                    busy = false
                                }
                            },
                            enabled = !busy, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Ok),
                        ) { Icon(Icons.Filled.CheckCircle, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.ack_button), fontWeight = FontWeight.Bold) }
                    }
                    a.customerPhone?.takeIf { it.isNotBlank() }?.let { p ->
                        OutlinedButton(onClick = { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse("tel:$p"))) },
                            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Filled.Call, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.call_customer) + "  " + p)
                        }
                    }
                    a.notifyResult?.takeIf { it.isJsonObject }?.let { SectionCard(title = stringResource(R.string.delivery)) { Text(prettyResult(it.toString()), style = MaterialTheme.typography.bodySmall) } }
                    a.escalationResult?.takeIf { it.isJsonObject }?.let { SectionCard(title = stringResource(R.string.escalation)) { Text(prettyResult(it.toString()), style = MaterialTheme.typography.bodySmall) } }
                }
            }
        }
    }
}

/** Compact, readable rendering of the server's delivery report JSON. */
private fun prettyResult(json: String): String = runCatching {
    val o = com.google.gson.JsonParser.parseString(json).asJsonObject
    o.entrySet().joinToString("\n") { (k, v) ->
        if (v.isJsonObject) {
            val vo = v.asJsonObject
            val ok = vo.get("ok")?.takeIf { it.isJsonPrimitive }?.asBoolean
            val extra = listOfNotNull(vo.get("reason")?.asString, vo.get("result")?.asString, vo.get("sent")?.let { "sent=${it.asInt}" }).joinToString(", ")
            "${if (ok == true) "✅" else if (ok == false) "❌" else "•"} $k ${if (extra.isNotEmpty()) "($extra)" else ""}"
        } else "• $k: $v"
    }
}.getOrDefault(json)
