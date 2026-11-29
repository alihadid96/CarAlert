package com.caralert.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.caralert.app.R
import com.caralert.app.data.Api
import com.caralert.app.data.model.Customer
import com.caralert.app.sticker.StickerRenderer
import com.caralert.app.ui.theme.*
import kotlinx.coroutines.launch

// ---------------- list (Home tab) ----------------
@Composable
fun CustomersTab(nav: NavHostController) {
    val state = rememberLoadable { Api.service.customers() }
    var query by remember { mutableStateOf("") }
    LoadableContent(state) { list ->
        if (list.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("👥", fontSize = 64.sp)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.no_customers), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val filtered = list.filter { query.isBlank() || it.name.contains(query, true) || it.phone.orEmpty().contains(query) }
            LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.search)) },
                        leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true, shape = RoundedCornerShape(16.dp))
                }
                items(filtered, key = { it.id }) { c -> CustomerCard(c) { nav.navigate("customer/${c.id}") } }
            }
        }
    }
}

@Composable
private fun CustomerCard(c: Customer, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(50.dp).background(Brush.linearGradient(listOf(Brand, Brand2)), CircleShape), contentAlignment = Alignment.Center) {
                Text(c.name.trim().take(1), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                c.phone?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (c.telegramLinked) StatusPill(stringResource(R.string.telegram_linked_short), Ok) else StatusPill(stringResource(R.string.telegram_not_linked_short), Warn)
                    Text("🚗 ${c.carCount ?: 0}  ·  🔔 ${c.alertCount ?: 0}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------- create / edit ----------------
@Composable
fun CustomerEditScreen(customerId: String?, onBack: () -> Unit, onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(customerId) {
        if (customerId != null) runCatching { Api.service.customer(customerId) }
            .onSuccess { name = it.name; phone = it.phone.orEmpty(); notes = it.notes.orEmpty() }
            .onFailure { error = Api.errorMessage(it, ctx.getString(R.string.error_network)) }
    }

    Scaffold(topBar = { BackTopBar(stringResource(if (customerId == null) R.string.add_customer else R.string.edit_customer), onBack) },
        containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.customer_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it }, label = { Text(stringResource(R.string.phone)) }, placeholder = { Text("+9639XXXXXXXX") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                supportingText = { Text(stringResource(R.string.phone_help)) })
            OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            val body = mapOf("name" to name.trim(), "phone" to phone.trim().ifEmpty { null }, "notes" to notes.trim().ifEmpty { null })
                            val c = if (customerId == null) Api.service.createCustomer(body) else Api.service.updateCustomer(customerId, body)
                            onSaved(c.id)
                        } catch (e: Exception) { error = Api.errorMessage(e, ctx.getString(R.string.error_network)) }
                        busy = false
                    }
                },
                enabled = !busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
            ) { Text(stringResource(R.string.save)) }
        }
    }
}

// ---------------- detail ----------------
private fun shareText(ctx: Context, text: String, whatsapp: Boolean) {
    val base = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    if (whatsapp) {
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try { ctx.startActivity(Intent(base).setPackage(pkg)); return } catch (_: Exception) { }
        }
    }
    ctx.startActivity(Intent.createChooser(base, null))
}

@Composable
fun CustomerDetailScreen(customerId: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = rememberLoadable(customerId) { Api.service.customer(customerId) }
    val cars = rememberLoadable(customerId) { Api.service.cars(customerId = customerId) }
    val history = rememberLoadable(customerId) { Api.service.alerts(customerId = customerId, limit = 30) }
    var confirm by remember { mutableStateOf<String?>(null) }  // delete | relink

    fun toastErr(e: Throwable) = Toast.makeText(ctx, Api.errorMessage(e, ctx.getString(R.string.error_network)), Toast.LENGTH_LONG).show()

    Scaffold(
        topBar = {
            BackTopBar(state.data?.name ?: "", { nav.popBackStack() }) {
                IconButton(onClick = { nav.navigate("customer/$customerId/edit") }) { Icon(Icons.Filled.Edit, null) }
                IconButton(onClick = { confirm = "delete" }) { Icon(Icons.Filled.Delete, null) }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { nav.navigate("car/new/$customerId") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text(stringResource(R.string.add_car)) })
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.padding(pad)) {
            LoadableContent(state) { c ->
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionCard {
                        c.phone?.let { p ->
                            Row(Modifier.fillMaxWidth().clickable { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$p"))) }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Call, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp)); Text(p, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (!c.notes.isNullOrBlank()) Text("📝 ${c.notes}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    TelegramCard(c,
                        onTest = { scope.launch { runCatching { Api.service.testCustomer(c.id) }.onSuccess { Toast.makeText(ctx, ctx.getString(R.string.test_sent), Toast.LENGTH_SHORT).show() }.onFailure { toastErr(it) } } },
                        onNewLink = { confirm = "relink" },
                        onRefresh = { state.reload() })

                    SectionCard(title = stringResource(R.string.customer_cars)) {
                        val list = cars.data
                        when {
                            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            list.isEmpty() -> Text(stringResource(R.string.no_cars_customer), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else -> list.forEach { car ->
                                Row(Modifier.fillMaxWidth().clickable { nav.navigate("car/${car.id}") }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.DirectionsCar, null, tint = if (car.active) Brand else Warn)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(car.name, fontWeight = FontWeight.SemiBold)
                                        Text(listOfNotNull(car.brand, car.model, car.color).filter { it.isNotBlank() }.joinToString(" · ") + "   📷 ${car.scanCount}",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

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
        "delete" -> ConfirmDialog(stringResource(R.string.delete_customer_confirm), onDismiss = { confirm = null }, onConfirm = {
            scope.launch { runCatching { Api.service.deleteCustomer(customerId) }.onSuccess { nav.popBackStack() }.onFailure { toastErr(it) } }
        })
        "relink" -> ConfirmDialog(stringResource(R.string.relink_confirm), onDismiss = { confirm = null }, onConfirm = {
            scope.launch { runCatching { Api.service.newCustomerLink(customerId) }.onSuccess { state.data = it }.onFailure { toastErr(it) } }
        })
    }
}

@Composable
private fun TelegramCard(c: Customer, onTest: () -> Unit, onNewLink: () -> Unit, onRefresh: () -> Unit) {
    val ctx = LocalContext.current
    SectionCard(title = stringResource(R.string.telegram_customer_title)) {
        if (c.telegramLinked) {
            StatusPill(stringResource(R.string.telegram_linked_short), Ok)
            Spacer(Modifier.height(6.dp))
            c.telegramName?.let { Text("👤 $it") }
            c.linkedAt?.let { Text(com.caralert.app.ui.Fmt.dateTime(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onTest, Modifier.weight(1f)) { Text(stringResource(R.string.send_test_customer)) }
                OutlinedButton(onClick = onNewLink, Modifier.weight(1f)) { Text(stringResource(R.string.new_link)) }
            }
        } else if (c.linkUrl == null) {
            Text(stringResource(R.string.telegram_not_configured), color = Danger)
            TextButton(onClick = onNewLink) { Text(stringResource(R.string.new_link)) }
        } else {
            StatusPill(stringResource(R.string.telegram_not_linked_short), Warn)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.link_instructions), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            val qr = remember(c.linkUrl) { StickerRenderer.qrBitmap(c.linkUrl, 600).asImageBitmap() }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Image(qr, null, Modifier.size(200.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp))
            }
            Text(stringResource(R.string.link_scan_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            Spacer(Modifier.height(10.dp))
            val msg = stringResource(R.string.link_share_message, c.name, c.linkUrl)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { shareText(ctx, msg, whatsapp = true) }, Modifier.weight(1f)) { Text(stringResource(R.string.send_via_whatsapp)) }
                OutlinedButton(onClick = { shareText(ctx, msg, whatsapp = false) }, Modifier.weight(1f)) { Icon(Icons.Filled.Share, null) }
                OutlinedButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", c.linkUrl))
                    Toast.makeText(ctx, ctx.getString(R.string.copied), Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Filled.ContentCopy, null) }
            }
            TextButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.check_link_status)) }
            Text(stringResource(R.string.link_security_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
