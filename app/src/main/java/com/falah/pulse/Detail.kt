package com.falah.pulse

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Detail(id: String, onBack: () -> Unit, onAlert: () -> Unit) {
    val ctx = LocalContext.current
    val q by Store.quotes.collectAsState()
    val watch by Store.watch.collectAsState()
    val quote = q[id]
    val isStock = id.startsWith("s:")
    val title = quote?.name ?: Metals.byId(id)?.name ?: watch.firstOrNull { "s:${it.symbol}" == id }?.name ?: id
    val cur = if (isStock) quote?.cur ?: "" else "INR"

    var range by remember { mutableStateOf("1M") }
    var from by remember { mutableIntStateOf(keyDaysAgo(30)) }
    var to by remember { mutableIntStateOf(todayKey()) }
    var pts by remember { mutableStateOf<List<Pt>?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(id, from, to) {
        pts = null; failed = false
        pts = withContext(Dispatchers.IO) { runCatching { History.load(id, from, to) }.getOrElse { failed = true; emptyList() } }
    }
    BackHandler(onBack = onBack)

    fun pick(initial: Int, done: (Int) -> Unit) {
        DatePickerDialog(ctx, { _, y, m, d -> done(y * 10000 + (m + 1) * 100 + d) }, initial / 10000, (initial / 100) % 100 - 1, initial % 100).show()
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
        Text(animMoney(id, quote?.price, cur), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Monospace)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = range == "1W", onClick = { range = "1W"; from = keyDaysAgo(7); to = todayKey() }, label = { Text("1 week") })
            FilterChip(selected = range == "1M", onClick = { range = "1M"; from = keyDaysAgo(30); to = todayKey() }, label = { Text("1 month") })
            FilterChip(selected = range == "C", onClick = {
                range = "C"
                pick(from) { f -> pick(to) { t -> from = minOf(f, t); to = maxOf(f, t) } }
            }, label = { Text("Custom") })
        }
        if (range == "C") Text("${dkFull(from)}  →  ${dkFull(to)}   (tap Custom to change)", color = Muted, fontSize = 12.sp)

        val p = pts
        when {
            p == null -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Teal, strokeWidth = 2.dp) }
            p.size < 2 -> Text(
                if (failed) "Couldn't load history. Check your connection."
                else if (isStock) "No trading data in this period."
                else "Only ${p.size} day of IBJA data for this period so far. Metals history fills in each time Pulse updates (and from IBJA's published tables).",
                color = Muted, fontSize = 13.sp)
            else -> {
                val first = p.first(); val last = p.last()
                val ch = last.v - first.v; val pc = if (first.v != 0.0) ch / first.v * 100 else 0.0
                val up = ch >= 0
                val col = if (up) Teal else Coral
                Text((if (up) "▲ " else "▼ ") + money(Math.abs(ch), cur) + "  (" + "%.2f".format(Math.abs(pc)) + "%)  ·  " + dkLabel(first.k) + " → " + dkLabel(last.k),
                    color = col, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Chart(p, col)
                val hi = p.maxByOrNull { it.v }!!; val lo = p.minByOrNull { it.v }!!
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("Start", money(first.v, cur), dkLabel(first.k), Modifier.weight(1f))
                    Stat("End", money(last.v, cur), dkLabel(last.k), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("High", money(hi.v, cur), dkLabel(hi.k), Modifier.weight(1f))
                    Stat("Low", money(lo.v, cur), dkLabel(lo.k), Modifier.weight(1f))
                }
                Text("${p.size} trading days", color = Muted, fontSize = 11.sp)
            }
        }

        Button(onClick = onAlert, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Teal, contentColor = Bg)) { Text("Set price alert") }
        if (isStock) OutlinedButton(onClick = { Store.setWatch(ctx, Store.watch.value.filter { "s:${it.symbol}" != id }); onBack() }, modifier = Modifier.fillMaxWidth()) {
            Text("Remove from watchlist", color = Coral)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, sub: String, m: Modifier) {
    Column(m.background(CardBg, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(label, color = Muted, fontSize = 11.sp)
        Text(value, color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
        Text(sub, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun Chart(p: List<Pt>, color: Color) {
    val prog = remember(p) { Animatable(0f) }
    LaunchedEffect(p) { prog.animateTo(1f, tween(1000, easing = FastOutSlowInEasing)) }
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val mn = p.minOf { it.v }; val mx = p.maxOf { it.v }
        val span = (mx - mn).takeIf { it > 0 } ?: 1.0
        fun x(i: Int) = size.width * i / (p.size - 1)
        fun y(v: Double) = size.height * 0.05f + size.height * 0.9f * (1f - ((v - mn) / span).toFloat())
        val path = Path()
        p.forEachIndexed { i, pt -> if (i == 0) path.moveTo(x(i), y(pt.v)) else path.lineTo(x(i), y(pt.v)) }
        val fill = Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        clipRect(right = size.width * prog.value) {
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.25f), Color.Transparent)))
            drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (prog.value >= 1f) drawCircle(color, 7f, Offset(x(p.size - 1), y(p.last().v)))
    }
}
