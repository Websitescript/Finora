package com.falah.pulse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Teal = Color(0xFF2DD4BF)
val Gold = Color(0xFFF5C451)
val Coral = Color(0xFFFF6B6B)
val Bg = Color(0xFF0B0E11)
val CardBg = Color(0xFF14181D)
val Card2 = Color(0xFF1C2229)
val Muted = Color(0xFF8A94A0)
private val Mono = FontFamily.Monospace

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.load(this)
        Notifier.channels(this)
        Scheduler.next(this, append = false)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Teal, onPrimary = Bg, secondary = Gold, tertiary = Coral,
                background = Bg, surface = CardBg, onSurface = Color.White, surfaceVariant = Card2, onSurfaceVariant = Muted)) {
                App()
            }
        }
    }
}

private fun curOf(id: String, q: Map<String, Quote>) = if (id.startsWith("s:")) q[id]?.cur ?: "" else "INR"
private fun clock(t: Long) = if (t <= 0) "never" else SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(t))

data class EditorState(val preset: String?)

@Composable
fun App() {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    var detail by remember { mutableStateOf<String?>(null) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            perm.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (System.currentTimeMillis() - Store.last.value > 30 * 60 * 1000) Repo.refresh(ctx)
        Updater.check()
    }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = CardBg) {
                listOf("Prices" to Icons.Default.Home, "Alerts" to Icons.Default.Notifications, "Settings" to Icons.Default.Settings).forEachIndexed { i, (l, ic) ->
                    NavigationBarItem(selected = tab == i && detail == null, onClick = { tab = i; detail = null }, icon = { Icon(ic, l) }, label = { Text(l) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = Card2, selectedIconColor = Teal, selectedTextColor = Teal, unselectedIconColor = Muted, unselectedTextColor = Muted))
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            AnimatedContent(
                targetState = detail ?: "tab$tab",
                transitionSpec = { (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 24 }) togetherWith fadeOut(tween(120)) },
                label = "screen"
            ) { s ->
                when (s) {
                    "tab0" -> Home { detail = it }
                    "tab1" -> Alerts { editor = EditorState(null) }
                    "tab2" -> SettingsScreen()
                    else -> Detail(s, onBack = { detail = null }, onAlert = { editor = EditorState(s) })
                }
            }
        }
    }
    editor?.let { e -> AlertEditor(e.preset) { saved -> editor = null; if (saved) { detail = null; tab = 1 } } }
}

@Composable
fun Home(onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val q by Store.quotes.collectAsState()
    val watch by Store.watch.collectAsState()
    val busy by Store.busy.collectAsState()
    val last by Store.last.collectAsState()
    val upd by Updater.available.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2), modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(span = full) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Finora", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("Updated ${clock(last)} · next auto ${Scheduler.nextLabel()}", fontSize = 12.sp, color = Muted)
                }
                val spin = rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "rot")
                IconButton(enabled = !busy, onClick = {
                    scope.launch { if (!Repo.refresh(ctx)) Toast.makeText(ctx, "Couldn't refresh. Check your connection.", Toast.LENGTH_SHORT).show() }
                }) { Icon(Icons.Default.Refresh, "Refresh", tint = Teal, modifier = Modifier.rotate(if (busy) spin.value else 0f)) }
            }
        }
        upd?.let { u ->
            item(span = full) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Teal.copy(alpha = 0.15f)).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Update ${u.name} available", Modifier.weight(1f), color = Teal, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    TextButton(onClick = { scope.launch { Updater.install(ctx, u) } }) { Text("Install", color = Teal) }
                }
            }
        }
        item(span = full) { Label("METALS · IBJA") }
        items(Metals.list) { m -> MetalCard(m, q[m.id]) { onOpen(m.id) } }
        item(span = full) { Label("WATCHLIST") }
        items(watch) { w -> StockCard(w, q["s:${w.symbol}"], 6 + watch.indexOf(w)) { onOpen("s:${w.symbol}") } }
        item {
            Box(Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(18.dp)).background(Card2).clickable { adding = true }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Add, null, tint = Teal); Spacer(Modifier.width(4.dp)); Text("Add stock", color = Teal, fontSize = 13.sp)
                }
            }
        }
    }

    if (adding) AddStock { adding = false }
}

@Composable
private fun Label(t: String) = Text(t, fontSize = 11.sp, color = Muted, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))

@Composable
private fun MetalCard(m: Metal, x: Quote?, onClick: () -> Unit) {
    val g = when {
        m.id.startsWith("gold") -> listOf(Color(0xFF7A5A12), Color(0xFFC99A2E))
        m.id.startsWith("silver") -> listOf(Color(0xFF3F4752), Color(0xFF7B8794))
        else -> listOf(Color(0xFF2F3E5E), Color(0xFF5B73A8))
    }
    Column(Modifier.fillMaxWidth().height(92.dp).appear("m:${m.id}", Metals.list.indexOf(m)).bounceClick(onClick).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(g)).padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        Text(m.name, fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(animMoney(m.id, x?.price, x?.cur ?: "INR"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = Mono)
        Row {
            Text(m.unit.let { x?.unit ?: it }, fontSize = 10.sp, color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            x?.pct?.let { Text((if (it >= 0) "▲ " else "▼ ") + "%.2f%%".format(Math.abs(it)), fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
private fun StockCard(w: Watch, x: Quote?, order: Int, onClick: () -> Unit) {
    val pct = x?.pct
    Column(Modifier.fillMaxWidth().height(92.dp).appear("s:${w.symbol}", order).bounceClick(onClick).clip(RoundedCornerShape(18.dp)).background(CardBg).border(1.dp, Card2, RoundedCornerShape(18.dp)).padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(w.symbol.removeSuffix(".NS"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Gold, fontFamily = Mono, maxLines = 1)
            Text(x?.name ?: w.name, fontSize = 10.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(animMoney("s:${w.symbol}", x?.price, x?.cur ?: ""), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = Mono, maxLines = 1)
            pct?.let { Text((if (it >= 0) "▲" else "▼") + "%.1f%%".format(Math.abs(it)), fontSize = 10.sp, color = if (it >= 0) Teal else Coral, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
fun AddStock(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<List<Watch>>(emptyList()) }
    var msg by remember { mutableStateOf("Try TCS, AAPL, NIFTY or a symbol like RELIANCE.NS") }
    fun go() {
        if (text.isBlank()) return
        msg = "Searching…"
        scope.launch {
            res = withContext(Dispatchers.IO) { runCatching { Api.search(text.trim()) }.getOrDefault(emptyList()) }
            msg = if (res.isEmpty()) "No results" else ""
        }
    }
    AlertDialog(onDismissRequest = onClose, containerColor = CardBg, title = { Text("Add stock") },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Name or symbol") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }))
                if (msg.isNotEmpty()) Text(msg, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                res.forEach { r ->
                    Column(Modifier.fillMaxWidth().clickable {
                        if (Store.watch.value.none { it.symbol == r.symbol }) Store.setWatch(ctx, Store.watch.value + r)
                        scope.launch { Repo.refresh(ctx) }
                        onClose()
                    }.padding(vertical = 8.dp)) {
                        Text(r.symbol, color = Gold, fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(r.name, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { go() }) { Text("Search", color = Teal) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } })
}

@Composable
fun Alerts(onNew: () -> Unit) {
    val ctx = LocalContext.current
    val al by Store.alerts.collectAsState()
    val q by Store.quotes.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp, 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Alerts", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("Checked after every price update", fontSize = 12.sp, color = Muted)
            }
            FilledIconButton(onClick = onNew, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Teal, contentColor = Bg)) { Icon(Icons.Default.Add, "New alert") }
        }
        Spacer(Modifier.height(12.dp))
        if (al.isEmpty()) {
            Text("No alerts yet. Tap + or tap any price card to get notified when it crosses your target.", color = Muted, fontSize = 14.sp)
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(al, key = { it.id }) { a ->
                val cur = curOf(a.assetId, q)
                Row(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).border(1.dp, Card2, RoundedCornerShape(18.dp)).padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(a.assetName, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text((if (a.above) "Rises to ≥ " else "Falls to ≤ ") + money(a.target, cur), color = if (a.above) Teal else Coral, fontFamily = Mono, fontSize = 13.sp)
                        Text(if (!a.active && a.firedAt > 0) "Triggered at ${clock(a.firedAt)}" else "Now ${q[a.assetId]?.let { money(it.price, cur) } ?: "—"}",
                            color = if (!a.active && a.firedAt > 0) Gold else Muted, fontSize = 11.sp)
                    }
                    Switch(checked = a.active, onCheckedChange = { on ->
                        Store.setAlerts(ctx, Store.alerts.value.map { if (it.id == a.id) it.copy(active = on, firedAt = if (on) 0 else it.firedAt) else it })
                    }, colors = SwitchDefaults.colors(checkedTrackColor = Teal, checkedThumbColor = Bg))
                    IconButton(onClick = { Store.setAlerts(ctx, Store.alerts.value.filter { it.id != a.id }) }) { Icon(Icons.Default.Delete, "Delete", tint = Muted) }
                }
            }
        }
    }
}

@Composable
fun AlertEditor(preset: String?, onClose: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val q by Store.quotes.collectAsState()
    val watch by Store.watch.collectAsState()
    val options = Metals.list.map { it.id to it.name } + watch.map { "s:${it.symbol}" to (q["s:${it.symbol}"]?.name ?: it.name) }
    var sel by remember { mutableStateOf(preset ?: options.first().first) }
    var above by remember { mutableStateOf(true) }
    var target by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(sel) { target = q[sel]?.price?.let { String.format(Locale.US, "%.2f", it) } ?: "" }
    val name = options.firstOrNull { it.first == sel }?.second ?: sel
    AlertDialog(onDismissRequest = { onClose(false) }, containerColor = CardBg, title = { Text("New alert") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box {
                    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        options.forEach { (id, n) -> DropdownMenuItem(text = { Text(n) }, onClick = { sel = id; open = false }) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = above, onClick = { above = true }, label = { Text("Rises to ≥") })
                    FilterChip(selected = !above, onClick = { above = false }, label = { Text("Falls to ≤") })
                }
                OutlinedTextField(value = target, onValueChange = { target = it }, singleLine = true, label = { Text("Target price") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                q[sel]?.let { Text("Current ${money(it.price, it.cur)}", color = Muted, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val t = target.replace(",", "").toDoubleOrNull()
                if (t != null && t > 0) { Store.setAlerts(ctx, Store.alerts.value + Alert(System.currentTimeMillis(), sel, name, above, t)); onClose(true) }
            }) { Text("Save", color = Teal) }
        },
        dismissButton = { TextButton(onClick = { onClose(false) }) { Text("Cancel") } })
}

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by Store.settings.collectAsState()
    val busy by Store.busy.collectAsState()
    val last by Store.last.collectAsState()
    val upd by Updater.available.collectAsState()
    val status by Updater.status.collectAsState()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)

        Section("NOTIFICATIONS") {
            Toggle("Alert notifications", "Notify when a price hits your target", s.alertNotif) { Store.setSettings(ctx, s.copy(alertNotif = it)) }
            Toggle("Update summary", "A short notification after each scheduled update", s.summary) { Store.setSettings(ctx, s.copy(summary = it)) }
            Toggle("Live price notification", "Always-on gold, silver and stock prices (shows as a Live Alert on supported Realme phones)", s.live) { Store.setSettings(ctx, s.copy(live = it)) }
        }

        Section("PRICE UPDATES") {
            Text("Auto-updates every day at 8:30 AM, 12:00 PM and 6:00 PM. Next: ${Scheduler.nextLabel()}. Last: ${clock(last)}.", color = Muted, fontSize = 13.sp)
            Button(onClick = { scope.launch { if (!Repo.refresh(ctx)) Toast.makeText(ctx, "Couldn't refresh. Check your connection.", Toast.LENGTH_SHORT).show() } },
                enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Bg)) { Text(if (busy) "Updating…" else "Update now") }
            OutlinedButton(onClick = {
                runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
            }) { Text("Allow background activity") }
            Text("Realme tip: Settings → Apps → Finora → Battery usage → Allow background activity, and turn on Auto-launch, so the 3 daily updates are never skipped.", color = Muted, fontSize = 12.sp)
        }

        Section("WIDGETS") {
            Text("Choose which prices and stocks the Price widget lists. It scrolls, so add as many as you like. You can also tap FINORA ✎ on the widget.", color = Muted, fontSize = 13.sp)
            OutlinedButton(onClick = { ctx.startActivity(Intent(ctx, ConfigActivity::class.java)) }) { Text("Choose widget prices & stocks") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { if (!Widgets.pin(ctx, true)) Toast.makeText(ctx, "Use long-press → Widgets → Finora", Toast.LENGTH_LONG).show() }) { Text("Price widget") }
                OutlinedButton(onClick = { if (!Widgets.pin(ctx, false)) Toast.makeText(ctx, "Use long-press → Widgets → Finora", Toast.LENGTH_LONG).show() }) { Text("Alerts widget") }
            }
        }

        Section("APP UPDATE") {
            Text("Version ${BuildConfig.VERSION_NAME}", color = Color.White, fontFamily = Mono, fontSize = 14.sp)
            if (status.isNotEmpty()) Text(status, color = Muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { Updater.check() } }) { Text("Check for update") }
                upd?.let { u -> Button(onClick = { scope.launch { Updater.install(ctx, u) } }, colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Bg)) { Text("Install ${u.name}") } }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).border(1.dp, Card2, RoundedCornerShape(18.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 11.sp, color = Gold, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Toggle(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            Text(sub, color = Muted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Teal, checkedThumbColor = Bg))
    }
}


private val seen = mutableSetOf<String>()
private val shown = mutableMapOf<String, Double>()

/** Fade + slide up, staggered by [order]; plays once per item per app run. */
@Composable
fun Modifier.appear(key: String, order: Int): Modifier {
    val a = remember(key) { Animatable(if (seen.contains(key)) 1f else 0f) }
    LaunchedEffect(key) {
        if (a.value < 1f) { delay(order * 45L); a.animateTo(1f, tween(450, easing = FastOutSlowInEasing)) }
        seen.add(key)
    }
    return graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 48f; scaleX = 0.96f + 0.04f * a.value; scaleY = 0.96f + 0.04f * a.value }
}

/** Springy press-down scale on tap. */
@Composable
fun Modifier.bounceClick(onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "press")
    return graphicsLayer { scaleX = sc; scaleY = sc }.clickable(interactionSource = src, indication = null, onClick = onClick)
}

/** Price text that rolls to its new value whenever it changes. */
@Composable
fun animMoney(key: String, price: Double?, cur: String): String {
    if (price == null) return "—"
    val a = remember(key) { Animatable((shown[key] ?: (price * 0.97)).toFloat()) }
    LaunchedEffect(price) { a.animateTo(price.toFloat(), tween(800, easing = FastOutSlowInEasing)); shown[key] = price }
    return money(a.value.toDouble(), cur)
}
