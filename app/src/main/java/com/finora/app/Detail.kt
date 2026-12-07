package com.finora.app

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

private fun compact(v: Double): String {
    val nf = NumberFormat.getNumberInstance(Locale("en", "IN"))
    nf.maximumFractionDigits = if (v >= 1000) 0 else 2
    nf.minimumFractionDigits = if (v >= 1000) 0 else 2
    return nf.format(v)
}

@Composable
fun Detail(id: String, onBack: () -> Unit, onAlert: () -> Unit) {
    val ctx = LocalContext.current
    val q by Store.quotes.collectAsState()
    val watch by Store.watch.collectAsState()
    val quote = q[id]
    val isStock = id.startsWith("s:")
    val title = quote?.name ?: Metals.byId(id)?.name ?: watch.firstOrNull { "s:${it.symbol}" == id }?.name ?: id
    val cur = if (isStock) quote?.cur ?: "" else "INR"

    var range by remember { mutableStateOf(if (isStock) "1D" else "1M") }
    var base by remember { mutableStateOf<Double?>(null) }
    var from by remember { mutableIntStateOf(keyDaysAgo(30)) }
    var to by remember { mutableIntStateOf(todayKey()) }
    var pts by remember { mutableStateOf<List<Pt>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<Pt?>(null) }

    LaunchedEffect(id, range, from, to) {
        pts = null; failed = false; sel = null; base = null
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (range == "1D") Api.stockIntraday(id.removePrefix("s:")) else History.load(id, from, to) to null
            }.getOrNull()
        }
        if (r == null) failed = true
        base = r?.second
        pts = r?.first ?: emptyList()
    }
    val intra = range == "1D"
    fun lab(pt: Pt) = if (intra) timeLabel(pt.t) else dkLabel(pt.k)
    BackHandler(onBack = onBack)

    fun pick(initial: Int, done: (Int) -> Unit) {
        DatePickerDialog(ctx, { _, y, m, d -> done(y * 10000 + (m + 1) * 100 + d) }, initial / 10000, (initial / 100) % 100 - 1, initial % 100).show()
    }

    val p = pts
    val scrub = sel
    @Composable
    fun Tabs() {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ((if (isStock) listOf("1 day" to "1D") else emptyList()) + listOf("1 week" to "1W", "1 month" to "1M", "Custom" to "C")).forEach { (l, r) ->
                RangeTab(l, range == r) {
                    range = r
                    when (r) {
                        "1W" -> { from = keyDaysAgo(7); to = todayKey() }
                        "1M" -> { from = keyDaysAgo(30); to = todayKey() }
                        "C" -> pick(from) { f -> pick(to) { t -> from = minOf(f, t); to = maxOf(f, t) } }
                    }
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                if (isStock) Text(id.removePrefix("s:"), fontSize = 12.sp, color = Gold, fontFamily = FontFamily.Monospace)
                else Text(quote?.unit ?: Metals.byId(id)?.unit ?: "", fontSize = 12.sp, color = Muted)
            }
        }
        Text(if (scrub != null) money(scrub.v, cur) else animMoney(id, quote?.price, cur), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Monospace)

        if (p != null && p.size >= 2) {
            val first = if (intra) Pt(p.first().k, base ?: p.first().v) else p.first(); val tip = scrub ?: p.last()
            val ch = tip.v - first.v; val pc = if (first.v != 0.0) ch / first.v * 100 else 0.0
            val col = if (p.last().v >= first.v) Teal else Coral
            Text((if (ch >= 0) "▲ " else "▼ ") + money(Math.abs(ch), cur) + "  (" + "%.2f".format(Math.abs(pc)) + "%)   " + (if (scrub != null) (if (intra) timeLabel(scrub.t) else dkFull(scrub.k)) else if (intra) "Today" else dkLabel(first.k) + " → " + dkLabel(p.last().k)),
                color = if (ch >= 0) Teal else Coral, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Chart(p, col, first, intra, onSel = { sel = it })
            Tabs()
        } else {
            Tabs()
        }
        if (range == "C") Text("${dkFull(from)}  →  ${dkFull(to)}   (tap Custom to change)", color = Muted, fontSize = 12.sp)

        when {
            p == null -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Teal, strokeWidth = 2.dp) }
            p.size < 2 -> Text(
                if (failed) "Couldn't load history. Check your connection."
                else if (isStock) "No trading data in this period."
                else "Only ${p.size} day of IBJA data for this period so far. Metals history fills in each time Finora updates (and from IBJA's published tables).",
                color = Muted, fontSize = 13.sp)
            else -> {
                val first = if (intra) Pt(p.first().k, base ?: p.first().v) else p.first(); val last = p.last()
                val hi = p.maxByOrNull { it.v }!!; val lo = p.minByOrNull { it.v }!!
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat(if (intra) "Prev close" else "Start", money(first.v, cur), if (intra) "" else dkLabel(first.k), Modifier.weight(1f))
                    Stat(if (intra) "Last" else "End", money(last.v, cur), lab(last), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("High", money(hi.v, cur), lab(hi), Modifier.weight(1f))
                    Stat("Low", money(lo.v, cur), lab(lo), Modifier.weight(1f))
                }
                Text((if (intra) "${p.size} five-minute points · latest session" else "${p.size} trading days") + " · touch and drag the chart to inspect", color = Muted, fontSize = 11.sp)
            }
        }

        Button(onClick = onAlert, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Bg)) { Text("Set price alert") }
        if (isStock) OutlinedButton(onClick = { Store.setWatch(ctx, Store.watch.value.filter { "s:${it.symbol}" != id }); onBack() }, modifier = Modifier.fillMaxWidth()) {
            Text("Remove from watchlist", color = Coral)
        }
    }
}

@Composable
private fun RangeTab(label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip2().background(if (on) Teal.copy(alpha = 0.18f) else Color.Transparent).clickable2(onClick).padding(horizontal = 18.dp, vertical = 8.dp)) {
        Text(label, color = if (on) Teal else Muted, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}

private fun Modifier.clip2() = this.then(Modifier.clip(RoundedCornerShape(50)))
private fun Modifier.clickable2(onClick: () -> Unit) = this.then(Modifier.clickable(onClick = onClick))

@Composable
private fun Stat(label: String, value: String, sub: String, m: Modifier) {
    Column(m.background(CardBg, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(label, color = Muted, fontSize = 11.sp)
        Text(value, color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
        Text(sub, color = Muted, fontSize = 11.sp)
    }
}

/** Groww / TradingView style: thin line, dashed open-price line, price axis on the right, dates below, touch to scrub. */
@Composable
private fun Chart(p: List<Pt>, color: Color, open: Pt, intra: Boolean, onSel: (Pt?) -> Unit) {
    val prog = remember(p) { Animatable(0f) }
    LaunchedEffect(p) { prog.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    var touchX by remember(p) { mutableStateOf<Float?>(null) }
    val tm = rememberTextMeasurer()
    val label = TextStyle(color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 10f)) }

    Canvas(Modifier.fillMaxWidth().height(260.dp).pointerInput(p) {
        awaitEachGesture {
            val rightPad = 62.dp.toPx()
            fun upd(x: Float) {
                val w = size.width - rightPad
                val i = Math.round((x / w).coerceIn(0f, 1f) * (p.size - 1))
                touchX = w * i / (p.size - 1); onSel(p[i])
            }
            val down = awaitFirstDown()
            upd(down.position.x)
            do {
                val ev = awaitPointerEvent()
                ev.changes.firstOrNull()?.let { upd(it.position.x); it.consume() }
            } while (ev.changes.any { it.pressed })
            touchX = null; onSel(null)
        }
    }) {
        val rightPad = 62.dp.toPx(); val bottomPad = 22.dp.toPx(); val topPad = 10.dp.toPx()
        val w = size.width - rightPad; val h = size.height - bottomPad - topPad
        val mn = p.minOf { it.v }; val mx = p.maxOf { it.v }
        val pad = (mx - mn).takeIf { it > 0 }?.times(0.08) ?: (mx * 0.01)
        val lo = mn - pad; val hi = mx + pad; val span = hi - lo
        fun x(i: Int) = w * i / (p.size - 1)
        fun y(v: Double) = topPad + h * (1f - ((v - lo) / span).toFloat())

        // grid + price axis
        for (g in 0..2) {
            val v = hi - span * (g + 0.5) / 3
            val yy = y(v)
            drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, yy), Offset(w, yy), 1f)
            drawText(tm, compact(v), Offset(w + 8.dp.toPx(), yy - 7.dp.toPx()), label)
        }
        // date axis
        listOf(0, p.size / 2, p.size - 1).distinct().forEach { i ->
            val t = if (intra) timeLabel(p[i].t) else dkLabel(p[i].k)
            val r = tm.measure(t, label)
            val tx = (x(i) - r.size.width / 2f).coerceIn(0f, w - r.size.width)
            drawText(tm, t, Offset(tx, size.height - bottomPad + 6.dp.toPx()), label)
        }
        // open-price dashed line
        drawLine(Muted.copy(alpha = 0.7f), Offset(0f, y(open.v)), Offset(w, y(open.v)), 1.5f, pathEffect = dash)

        val path = Path()
        p.forEachIndexed { i, pt -> if (i == 0) path.moveTo(x(i), y(pt.v)) else path.lineTo(x(i), y(pt.v)) }
        val fill = Path().apply { addPath(path); lineTo(w, topPad + h); lineTo(0f, topPad + h); close() }
        clipRect(right = w * prog.value + 1f) {
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.16f), Color.Transparent), startY = topPad, endY = topPad + h))
            drawPath(path, color, style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val tx = touchX
        if (tx != null) {
            val i = Math.round(tx / w * (p.size - 1)).coerceIn(0, p.size - 1)
            drawLine(Color.White.copy(alpha = 0.5f), Offset(tx, topPad), Offset(tx, topPad + h), 1.5f, pathEffect = dash)
            drawCircle(Color.White, 9f, Offset(tx, y(p[i].v))); drawCircle(color, 6f, Offset(tx, y(p[i].v)))
        } else if (prog.value >= 1f) {
            drawCircle(color.copy(alpha = 0.3f), 14f, Offset(x(p.size - 1), y(p.last().v)))
            drawCircle(color, 6f, Offset(x(p.size - 1), y(p.last().v)))
        }
    }
}
