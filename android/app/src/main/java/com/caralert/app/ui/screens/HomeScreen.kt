package com.caralert.app.ui.screens

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import androidx.navigation.NavHostController
import com.caralert.app.BuildConfig
import com.caralert.app.R
import com.caralert.app.data.Api
import com.caralert.app.data.Prefs
import com.caralert.app.data.model.AlertItem
import com.caralert.app.push.Notifier
import com.caralert.app.ui.AppState
import com.caralert.app.ui.Fmt
import com.caralert.app.ui.theme.*

private data class Tab(val label: Int, val icon: ImageVector)
private val tabs = listOf(
    Tab(R.string.tab_customers, Icons.Filled.People),
    Tab(R.string.tab_alerts, Icons.Filled.Notifications),
    Tab(R.string.tab_stats, Icons.Filled.BarChart),
    Tab(R.string.tab_settings, Icons.Filled.Settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(tabs[tab].label), fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(t.icon, null) }, label = { Text(stringResource(t.label)) })
                }
            }
        },
        floatingActionButton = {
            if (tab == 0) ExtendedFloatingActionButton(onClick = { nav.navigate("customer/new") }, icon = { Icon(Icons.Filled.PersonAdd, null) }, text = { Text(stringResource(R.string.add_customer)) })
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> CustomersTab(nav)
                1 -> AlertsTab(nav)
                2 -> StatsTab()
                else -> SettingsTab(nav)
            }
        }
    }
}

// ---------------- Alerts ----------------
@Composable
private fun AlertsTab(nav: NavHostController) {
    var carFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val cars = rememberLoadable { Api.service.customers() }
    val alerts = rememberLoadable(carFilter) { Api.service.alerts(customerId = carFilter) }
    Column(Modifier.fillMaxSize()) {
        cars.data?.takeIf { it.size > 1 }?.let { list ->
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(carFilter == null, { carFilter = null }, { Text(stringResource(R.string.all_customers)) }) }
                items(list, key = { it.id }) { c -> FilterChip(carFilter == c.id, { carFilter = c.id }, { Text(c.name) }) }
            }
        }
        LoadableContent(alerts) { list -> AlertList(list, onRefresh = { alerts.reload() }) { nav.navigate("alert/${it.id}") } }
    }
}

@Composable
fun AlertList(list: List<AlertItem>, onRefresh: (() -> Unit)? = null, onClick: (AlertItem) -> Unit) {
    if (list.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.no_alerts), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onRefresh != null) item {
            TextButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.refresh)) }
        }
        items(list, key = { it.id }) { a -> AlertRow(a) { onClick(a) } }
    }
}

@Composable
fun AlertRow(a: AlertItem, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(Notifier.typeText(ctx, a.type), fontWeight = FontWeight.Bold)
            if (!a.message.isNullOrBlank()) Text("📝 ${a.message}", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text("👤 ${a.customerName ?: ""} · 🚗 ${a.carName ?: ""} · ${Fmt.dateTime(a.createdAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.acknowledgedAt != null) StatusPill(stringResource(R.string.acknowledged), Ok) else StatusPill(stringResource(R.string.not_acknowledged), Danger)
                val escColor = when (a.escalationState) { "done" -> Danger; "cancelled" -> Ok; else -> Warn }
                StatusPill(Fmt.escalation(ctx, a.escalationState), escColor)
            }
        }
    }
}

// ---------------- Stats ----------------
@Composable
private fun StatsTab() {
    val ctx = LocalContext.current
    val state = rememberLoadable { Api.service.stats() }
    LoadableContent(state) { s ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(stringResource(R.string.stats_total), s.total.toString(), Brand, Modifier.weight(1f))
                StatTile(stringResource(R.string.stats_scans), s.totalScans.toString(), Brand2, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(stringResource(R.string.stats_acked), s.acknowledged.toString(), Ok, Modifier.weight(1f))
                StatTile(stringResource(R.string.stats_escalated), s.escalated.toString(), Danger, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(stringResource(R.string.stats_avg_ack), Fmt.seconds(ctx, s.avgAckSeconds), Warn, Modifier.weight(1f))
                StatTile(stringResource(R.string.stats_last30), s.last30Days.toString(), Brand, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(stringResource(R.string.stats_customers), s.customers.toString(), Brand2, Modifier.weight(1f))
                StatTile(stringResource(R.string.stats_linked), "${s.customersLinked}/${s.customers}", Ok, Modifier.weight(1f))
            }
            SectionCard(title = stringResource(R.string.stats_daily)) {
                val max = (s.daily.maxOfOrNull { it.n } ?: 0).coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    s.daily.forEach { d ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (d.n > 0) Text(d.n.toString(), style = MaterialTheme.typography.labelSmall)
                            Box(Modifier.fillMaxWidth().height((100f * d.n / max).dp.coerceAtLeast(3.dp))
                                .background(if (d.n > 0) Brand else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
            SectionCard(title = stringResource(R.string.stats_by_type)) {
                val max = (s.byType.maxOfOrNull { it.n } ?: 0).coerceAtLeast(1)
                if (s.byType.isEmpty()) Text(stringResource(R.string.no_alerts), color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.byType.forEach { t -> Bar(Notifier.typeText(ctx, t.type), t.n, max, Brand2) }
            }
            SectionCard(title = stringResource(R.string.stats_by_car)) {
                s.byCar.forEach { c -> InfoRow(c.name, "🔔 ${c.alerts}   ·   📷 ${c.scans}") }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, color: Color, modifier: Modifier) {
    Card(modifier, shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(value, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = color)
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Bar(label: String, n: Int, max: Int, color: Color) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(n.toString(), fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))) {
            Box(Modifier.fillMaxWidth(n.toFloat() / max).fillMaxHeight().background(color, RoundedCornerShape(4.dp)))
        }
    }
}

// ---------------- Settings ----------------
@Composable
private fun SettingsTab(nav: NavHostController) {
    val current = AppCompatDelegate.getApplicationLocales().toLanguageTags().ifEmpty { "ar" }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsLink(Icons.Filled.NotificationsActive, stringResource(R.string.notif_settings)) { nav.navigate("settings/notifications") }
        SettingsLink(Icons.Filled.Person, stringResource(R.string.account)) { nav.navigate("settings/account") }

        SectionCard(title = stringResource(R.string.language)) {
            listOf("ar" to R.string.arabic, "en" to R.string.english).forEach { (tag, label) ->
                RadioRow(stringResource(label), current.startsWith(tag)) {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                }
            }
        }
        SectionCard(title = stringResource(R.string.appearance)) {
            listOf("system" to R.string.theme_system, "light" to R.string.theme_light, "dark" to R.string.theme_dark).forEach { (v, label) ->
                RadioRow(stringResource(label), AppState.theme == v) { Prefs.theme = v; AppState.theme = v }
            }
        }
        SectionCard(title = stringResource(R.string.about)) {
            Text(stringResource(R.string.about_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            InfoRow(stringResource(R.string.server_url), Prefs.serverUrl)
            InfoRow("Version", BuildConfig.VERSION_NAME)
        }
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Spacer(Modifier.width(10.dp))
        Text(label)
    }
}

@Composable
private fun SettingsLink(icon: ImageVector, label: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp)) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
