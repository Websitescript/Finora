package com.finora.app

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class Metal(val id: String, val name: String, val unit: String)
data class Quote(val id: String, val name: String, val price: Double, val prev: Double?, val unit: String, val cur: String, val ts: Long) {
    val pct: Double? get() = prev?.takeIf { it != 0.0 }?.let { (price - it) / it * 100 }
}
data class Watch(val symbol: String, val name: String)
data class Alert(val id: Long, val assetId: String, val assetName: String, val above: Boolean, val target: Double, val active: Boolean = true, val firedAt: Long = 0)
data class Settings(val alertNotif: Boolean = true, val summary: Boolean = false, val live: Boolean = false)

data class Pt(val k: Int, val v: Double, val t: Long = 0)
private typealias Row = Pair<Int, List<Double?>>

private val MON = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
fun dkLabel(k: Int) = "${k % 100} ${MON[(k / 100) % 100 - 1]}"
fun dkFull(k: Int) = "${k % 100} ${MON[(k / 100) % 100 - 1]} ${k / 10000}"
private val DROP = setOf("composite", "limited", "ltd", "ltd.", "lt", "inc", "inc.", "corp", "corp.", "corporation", "co", "co.", "company", "plc", "etf", "index", "-", "&")
/** "NASDAQ Composite" -> "NASDAQ", "Reliance Industries Ltd" -> "Reliance Industries" */
fun shortName(n: String): String {
    val w = n.trim().split(Regex("\\s+")).filter { it.lowercase() !in DROP }
    return w.take(2).joinToString(" ").ifBlank { n.trim() }
}
/** "^IXIC (NASDAQ)", "RELIANCE (Reliance Industries)" */
fun stockLabel(symbol: String, name: String?): String {
    val s = symbol.removeSuffix(".NS").removeSuffix(".BO")
    val n = name?.let { shortName(it) }?.takeIf { it.isNotBlank() && !it.equals(s, true) }
    return if (n == null) s else "$s ($n)"
}
fun timeLabel(t: Long): String {
    val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = t * 1000 }
    val h = c.get(Calendar.HOUR)
    return "%d:%02d %s".format(if (h == 0) 12 else h, c.get(Calendar.MINUTE), if (c.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM")
}
fun todayKey(): Int = keyDaysAgo(0)
fun keyDaysAgo(n: Int): Int {
    val c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")); c.add(Calendar.DAY_OF_YEAR, -n)
    return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
}

object Metals {
    val list = listOf(
        Metal("gold999", "Gold 24K · 999", "per 10 g"),
        Metal("gold916", "Gold 22K · 916", "per 10 g"),
        Metal("gold750", "Gold 18K · 750", "per 10 g"),
        Metal("gold995", "Gold 995", "per 10 g"),
        Metal("silver999", "Silver 999", "per kg"),
        Metal("plat999", "Platinum 999", "per 10 g"),
    )
    fun byId(id: String) = list.firstOrNull { it.id == id }
}

fun money(v: Double, cur: String): String {
    val nf = NumberFormat.getNumberInstance(Locale("en", "IN"))
    nf.maximumFractionDigits = if (v >= 1000 && cur == "INR") 0 else 2
    nf.minimumFractionDigits = if (v >= 1000 && cur == "INR") 0 else 2
    val sym = when (cur) { "INR" -> "₹"; "USD" -> "$"; "" -> ""; else -> "$cur " }
    return sym + nf.format(v)
}

object Store {
    val quotes = MutableStateFlow<Map<String, Quote>>(emptyMap())
    val watch = MutableStateFlow<List<Watch>>(emptyList())
    val alerts = MutableStateFlow<List<Alert>>(emptyList())
    val settings = MutableStateFlow(Settings())
    val widgetItems = MutableStateFlow<List<String>>(emptyList())
    private val hist = mutableMapOf<String, MutableMap<Int, Double>>()
    fun histOf(id: String): Map<Int, Double> = hist[id] ?: emptyMap()
    fun record(id: String, k: Int, v: Double) { hist.getOrPut(id) { mutableMapOf() }[k] = v }
    fun saveHist(c: Context) {
        val o = JSONObject()
        hist.forEach { (id, m) -> o.put(id, m.toSortedMap().entries.toList().takeLast(500).joinToString(",") { "${it.key}:${it.value}" }) }
        sp(c).edit().putString("hist", o.toString()).apply()
    }
    fun page(c: Context): Int = sp(c).getInt("w_page", 0)
    fun setPage(c: Context, v: Int) { sp(c).edit().putInt("w_page", v).apply() }
    val busy = MutableStateFlow(false)
    val last = MutableStateFlow(0L)

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("pulse", 0)

    fun load(c: Context) {
        val p = sp(c)
        last.value = p.getLong("last", 0)
        settings.value = Settings(p.getBoolean("s_alert", true), p.getBoolean("s_sum", false), p.getBoolean("s_live", false))
        val q = mutableMapOf<String, Quote>()
        runCatching {
            val a = JSONArray(p.getString("quotes", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                q[it.getString("id")] = Quote(it.getString("id"), it.getString("name"), it.getDouble("price"),
                    if (it.has("prev")) it.getDouble("prev") else null, it.getString("unit"), it.getString("cur"), it.getLong("ts"))
            }
        }
        quotes.value = q
        val w = mutableListOf<Watch>()
        if (!p.contains("watch")) {
            w += listOf(Watch("^NSEI", "NIFTY 50"), Watch("RELIANCE.NS", "Reliance Industries"), Watch("TCS.NS", "TCS"), Watch("AAPL", "Apple"))
        } else runCatching {
            val a = JSONArray(p.getString("watch", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let { w += Watch(it.getString("s"), it.getString("n")) }
        }
        watch.value = w
        runCatching {
            val o = JSONObject(p.getString("hist", "{}"))
            o.keys().forEach { id ->
                val m = mutableMapOf<Int, Double>()
                o.getString(id).split(",").forEach { e -> e.split(":").let { if (it.size == 2) m[it[0].toInt()] = it[1].toDouble() } }
                hist[id] = m
            }
        }
        widgetItems.value = p.getString("w_items", null)?.split("|")?.filter { it.isNotBlank() }
            ?: (listOf("gold999", "gold916", "silver999") + w.take(1).map { "s:${it.symbol}" })
        val al = mutableListOf<Alert>()
        runCatching {
            val a = JSONArray(p.getString("alerts", "[]"))
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                al += Alert(it.getLong("id"), it.getString("asset"), it.getString("name"), it.getBoolean("above"), it.getDouble("target"), it.getBoolean("active"), it.getLong("fired"))
            }
        }
        alerts.value = al
    }

    fun saveQuotes(c: Context) {
        val a = JSONArray()
        quotes.value.values.forEach { q ->
            a.put(JSONObject().put("id", q.id).put("name", q.name).put("price", q.price).put("unit", q.unit).put("cur", q.cur).put("ts", q.ts)
                .also { if (q.prev != null) it.put("prev", q.prev) })
        }
        sp(c).edit().putString("quotes", a.toString()).putLong("last", last.value).apply()
    }

    fun setWatch(c: Context, l: List<Watch>) {
        watch.value = l
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("s", it.symbol).put("n", it.name)) }
        sp(c).edit().putString("watch", a.toString()).apply()
    }

    fun setAlerts(c: Context, l: List<Alert>) {
        alerts.value = l
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("asset", it.assetId).put("name", it.assetName).put("above", it.above).put("target", it.target).put("active", it.active).put("fired", it.firedAt)) }
        sp(c).edit().putString("alerts", a.toString()).apply()
        Widgets.updateAll(c)
    }

    fun setWidgetItems(c: Context, l: List<String>) {
        widgetItems.value = l
        sp(c).edit().putString("w_items", l.joinToString("|")).apply()
        Widgets.updateAll(c)
    }

    fun setSettings(c: Context, s: Settings) {
        settings.value = s
        sp(c).edit().putBoolean("s_alert", s.alertNotif).putBoolean("s_sum", s.summary).putBoolean("s_live", s.live).apply()
        if (!s.live) Notifier.clearLive(c) else Notifier.live(c)
    }
}

object Api {
    fun get(url: String, html: Boolean = false): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/124 Safari/537.36")
        c.setRequestProperty("Accept", if (html) "text/html,*/*" else "application/json")
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun num(s: String?) = s?.replace(",", "")?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }

    data class MetalRate(val price: Double, val prev: Double?, val note: String?, val dk: Int = 0)

    private val rowRe = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val cellRe = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val tagRe = Regex("<[^>]+>")
    private val dateRe = Regex("\\d{2}/\\d{2}/\\d{4}")

    private fun dateKey(d: String): Int { val p = d.split("/"); return p[2].toInt() * 10000 + p[1].toInt() * 100 + p[0].toInt() }

    // column in the IBJA history tables: date | 999 | 995 | 916 | 750 | 585 | silver | platinum
    private val cols = mapOf("gold999" to 1, "gold995" to 2, "gold916" to 3, "gold750" to 4, "silver999" to 6, "plat999" to 7)
    private val spans = mapOf("gold999" to "Gold999", "gold995" to "Gold995", "gold916" to "Gold916", "gold750" to "Gold750", "silver999" to "Silver999", "plat999" to "Platinum999")

    private fun cell(r: Row, c: Int) = r.second.getOrNull(c - 1)?.takeIf { it > 0 }

    /** AM table and PM table from the page; each newest-first. */
    private fun tables(html: String): Pair<List<Row>, List<Row>> {
        val rows = mutableListOf<Row>()
        rowRe.findAll(html).forEach { m ->
            val cs = cellRe.findAll(m.groupValues[1]).map { tagRe.replace(it.groupValues[1], "").replace("&nbsp;", " ").trim() }.toList()
            if (cs.size >= 7 && dateRe.matches(cs[0])) rows += dateKey(cs[0]) to cs.drop(1).map { num(it) }
        }
        var split = rows.size
        for (i in 1 until rows.size) if (rows[i].first >= rows[i - 1].first) { split = i; break }
        return if (split < rows.size) rows.subList(0, split) to rows.subList(split, rows.size) else emptyList<Row>() to rows
    }

    private fun span(html: String, id: String) = Regex("id=\"$id\"[^>]*>\\s*([0-9,.]+)\\s*<").find(html)?.groupValues?.get(1)?.let { num(it) }

    private val SITES = listOf("https://ibjarates.com/", "https://www.ibjarates.com/", "https://www.ibjarates.com/index.html")

    private fun newest(html: String): Int { val (am, pm) = tables(html); return (am + pm).maxOfOrNull { it.first } ?: 0 }

    /** Fetch IBJA pages until one is fresh (some mirrors serve an old static copy). Returns freshest first. */
    private fun siteHtmls(): List<String> {
        val got = mutableListOf<Pair<Int, String>>()
        for (u in SITES) {
            val h = runCatching { get(u, html = true) }.getOrNull() ?: continue
            val n = newest(h)
            got += n to h
            if (n >= keyDaysAgo(6)) break
        }
        return got.sortedByDescending { it.first }.map { it.second }
    }

    private fun lastWeekdayKey(): Int {
        val c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
        while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) c.add(Calendar.DAY_OF_YEAR, -1)
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    /** One IBJA page: today's live rate if published, otherwise the latest published close in its tables, with that date noted. */
    private fun ibjaSite(html: String): Map<String, MetalRate> {
        val today = todayKey()
        val (am, pm) = tables(html)
        val fresh = newest(html) >= keyDaysAgo(6)
        val out = mutableMapOf<String, MetalRate>()
        for ((id, c) in cols) {
            val live = if (fresh) span(html, "lbl${spans[id]}_PM") ?: span(html, "lbl${spans[id]}_AM") else null
            if (live != null) {
                val prev = pm.firstOrNull { it.first < today && cell(it, c) != null }?.let { cell(it, c) }
                out[id] = MetalRate(live, prev, null, today)
                continue
            }
            val best = listOfNotNull(pm.firstOrNull { cell(it, c) != null }, am.firstOrNull { cell(it, c) != null }).maxByOrNull { it.first } ?: continue
            val price = cell(best, c) ?: continue
            val prev = pm.firstOrNull { it.first < best.first && cell(it, c) != null }?.let { cell(it, c) }
            out[id] = MetalRate(price, prev, if (best.first == today) null else dkLabel(best.first), best.first)
        }
        return out
    }

    /** The longer daily series the IBJA page ships in hidden fields. Only accepted if it parses and agrees with the table. */
    private fun hiddenSeries(html: String, field: String): Map<Int, Double> {
        val tag = Regex("<input[^>]*id=\"$field\"[^>]*>", RegexOption.IGNORE_CASE).find(html)?.value ?: return emptyMap()
        val v = Regex("value=\"([^\"]*)\"").find(tag)?.groupValues?.get(1) ?: return emptyMap()
        val raw = v.replace("&quot;", "\"").replace("&amp;", "&").replace("&#39;", "'")
        val d = "(\\d{2}/\\d{2}/\\d{4}|\\d{4}-\\d{2}-\\d{2})"
        fun key(s: String) = if (s.contains('/')) dateKey(s) else s.replace("-", "").toInt()
        val out = mutableMapOf<Int, Double>()
        Regex("$d\\D{1,30}?(\\d{3,7}(?:\\.\\d+)?)").findAll(raw).forEach { out[key(it.groupValues[1])] = it.groupValues[2].toDouble() }
        if (out.size < 5) {
            out.clear()
            Regex("(\\d{3,7}(?:\\.\\d+)?)\\D{1,30}?$d").findAll(raw).forEach { out[key(it.groupValues[2])] = it.groupValues[1].toDouble() }
        }
        return if (out.size >= 5) out else emptyMap()
    }

    /** Daily closes for one metal: page tables (PM, else AM) + the hidden long series when it checks out. */
    fun metalSeries(id: String): Map<Int, Double> {
        val c = cols[id] ?: return emptyMap()
        val out = mutableMapOf<Int, Double>()
        for (html in siteHtmls().reversed()) {            // oldest page first so fresher pages overwrite
            val (am, pm) = tables(html)
            for (r in am) cell(r, c)?.let { out[r.first] = it }
            for (r in pm) cell(r, c)?.let { out[r.first] = it }
            val field = when (id) { "gold999" -> "HdnGold"; "silver999" -> "HdnSilver"; else -> null }
            if (field != null) {
                val h = hiddenSeries(html, field)
                val known = pm.firstOrNull { cell(it, c) != null }?.let { cell(it, c) }
                if (h.isNotEmpty() && (known == null || h.values.any { Math.abs(it - known) < 1.0 })) h.forEach { (k, v) -> out.putIfAbsent(k, v) }
            }
        }
        return out
    }

    /** Today's (or the last session's) 5-minute prices, plus the previous close the day's change is measured from. */
    fun stockIntraday(symbol: String): Pair<List<Pt>, Double?> {
        val u = "https://query1.finance.yahoo.com/v8/finance/chart/${URLEncoder.encode(symbol, "UTF-8")}?range=1d&interval=5m"
        val r = JSONObject(get(u)).getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val meta = r.getJSONObject("meta")
        val prev = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose", Double.NaN)).takeUnless { it.isNaN() }
        val ts = r.optJSONArray("timestamp") ?: return emptyList<Pt>() to prev
        val off = meta.optLong("gmtoffset", 0)
        val close = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        val out = mutableListOf<Pt>()
        for (i in 0 until ts.length()) {
            if (close.isNull(i)) continue
            val t = ts.getLong(i) + off
            val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = t * 1000 }
            out += Pt(c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH), close.getDouble(i), t)
        }
        return out to prev
    }

    /** Stock / index daily closes between two yyyyMMdd keys. */
    fun stockSeries(symbol: String, from: Int, to: Int): List<Pt> {
        fun epoch(k: Int): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(k / 10000, (k / 100) % 100 - 1, k % 100) }.timeInMillis / 1000
        val u = "https://query1.finance.yahoo.com/v8/finance/chart/${URLEncoder.encode(symbol, "UTF-8")}?period1=${epoch(from) - 86400}&period2=${epoch(to) + 2 * 86400}&interval=1d"
        val r = JSONObject(get(u)).getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val ts = r.optJSONArray("timestamp") ?: return emptyList()
        val off = r.getJSONObject("meta").optLong("gmtoffset", 0)
        val close = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        val out = mutableListOf<Pt>()
        for (i in 0 until ts.length()) {
            if (close.isNull(i)) continue
            val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = (ts.getLong(i) + off) * 1000 }
            out += Pt(c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH), close.getDouble(i))
        }
        return out.filter { it.k in from..to }
    }

    private fun apiNote(): String? = lastWeekdayKey().let { if (it == todayKey()) null else dkLabel(it) }

    /** Fallback: the ibja-api.vercel.app endpoints BullionDesk uses. */
    private fun ibjaApi(): Map<String, MetalRate> {
        val out = mutableMapOf<String, MetalRate>()
        val base = "https://ibja-api.vercel.app"
        runCatching {
            val j = JSONObject(get("$base/latest"))
            for (p in listOf("999", "995", "916", "750")) (num(j.optString("lblGold${p}_PM")) ?: num(j.optString("lblGold${p}_AM")))?.let { out["gold$p"] = MetalRate(it, null, apiNote(), lastWeekdayKey()) }
        }
        runCatching {
            val j = JSONObject(get("$base/silver/latest"))
            (num(j.optString("lblSilver999_PM")) ?: num(j.optString("lblSilver999_AM")))?.let { out["silver999"] = MetalRate(it, null, apiNote(), lastWeekdayKey()) }
        }
        runCatching {
            val j = JSONObject(get("$base/platinum/latest"))
            (num(j.optString("lblPlatinum999_PM")) ?: num(j.optString("lblPlatinum999_AM")))?.let { out["plat999"] = MetalRate(it, null, apiNote(), lastWeekdayKey()) }
        }
        return out
    }

    /** Per metal, take whichever source has the newest rate (site pages first on ties: they carry the previous close too). */
    fun metals(): Map<String, MetalRate> {
        val cands = siteHtmls().mapNotNull { h -> runCatching { ibjaSite(h) }.getOrNull() }.toMutableList()
        cands += runCatching { ibjaApi() }.getOrDefault(emptyMap())
        val out = mutableMapOf<String, MetalRate>()
        for (id in cols.keys) cands.mapNotNull { it[id] }.maxByOrNull { it.dk }?.let { out[id] = it }
        return out
    }

    /** Stock / index quote from Yahoo Finance (same source as AlphaScreen's yfinance server). */
    fun stock(w: Watch): Quote? {
        val u = "https://query1.finance.yahoo.com/v8/finance/chart/${URLEncoder.encode(w.symbol, "UTF-8")}?range=1d&interval=1d"
        val m = JSONObject(get(u)).getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
        val p = m.optDouble("regularMarketPrice", Double.NaN)
        if (p.isNaN()) return null
        val pc = m.optDouble("chartPreviousClose", m.optDouble("previousClose", Double.NaN))
        return Quote("s:${w.symbol}", m.optString("shortName", w.name).ifBlank { w.name }, p, pc.takeUnless { it.isNaN() }, w.symbol, m.optString("currency", ""), System.currentTimeMillis())
    }

    fun search(q: String): List<Watch> {
        val j = JSONObject(get("https://query1.finance.yahoo.com/v1/finance/search?q=${URLEncoder.encode(q, "UTF-8")}&quotesCount=8&newsCount=0"))
        val a = j.optJSONArray("quotes") ?: return emptyList()
        return (0 until a.length()).mapNotNull {
            val o = a.getJSONObject(it)
            val s = o.optString("symbol")
            if (s.isBlank()) null else Watch(s, o.optString("shortname", o.optString("longname", s)))
        }
    }
}

object Repo {
    /** Fetch everything, store it, fire alerts, refresh widgets and the live notification. */
    suspend fun refresh(c: Context): Boolean = withContext(Dispatchers.IO) {
        val app = c.applicationContext
        Store.busy.value = true
        try {
            val old = Store.quotes.value
            val new = old.toMutableMap()
            val now = System.currentTimeMillis()
            var ok = false
            coroutineScope {
                val m = async { runCatching { Api.metals() }.getOrDefault(emptyMap()) }
                val s = Store.watch.value.map { w -> async { w to runCatching { Api.stock(w) }.getOrNull() } }
                m.await().forEach { (id, r) ->
                    val mt = Metals.byId(id) ?: return@forEach
                    val o = old[id]
                    val prev = r.prev ?: if (o != null && o.price != r.price) o.price else o?.prev
                    new[id] = Quote(id, mt.name, r.price, prev, mt.unit + (r.note?.let { " · $it" } ?: ""), "INR", now); ok = true
                    if (r.dk > 0) Store.record(id, r.dk, r.price)
                }
                s.awaitAll().forEach { (_, q) -> if (q != null) { new[q.id] = q.copy(ts = now); ok = true } }
            }
            if (!ok) return@withContext false
            Store.quotes.value = new
            Store.last.value = now
            Store.saveQuotes(app)
            Store.saveHist(app)

            val fired = mutableListOf<Pair<Alert, Double>>()
            val al = Store.alerts.value.map { a ->
                val p = new[a.assetId]?.price
                if (a.active && p != null && ((a.above && p >= a.target) || (!a.above && p <= a.target))) {
                    fired += a to p; a.copy(active = false, firedAt = now)
                } else a
            }
            if (fired.isNotEmpty()) {
                Store.setAlerts(app, al)
                if (Store.settings.value.alertNotif) fired.forEach { Notifier.alert(app, it.first, it.second) }
            }
            Widgets.updateAll(app)
            if (Store.settings.value.live) Notifier.live(app)
            true
        } finally { Store.busy.value = false }
    }
}

object History {
    /** Closes between two yyyyMMdd keys (inclusive), oldest first. */
    fun load(id: String, from: Int, to: Int): List<Pt> {
        if (id.startsWith("s:")) return Api.stockSeries(id.removePrefix("s:"), from, to)
        val m = mutableMapOf<Int, Double>()
        m.putAll(Store.histOf(id))
        runCatching { Api.metalSeries(id) }.getOrNull()?.let { m.putAll(it) }
        return m.filterKeys { it in from..to }.toSortedMap().map { Pt(it.key, it.value) }
    }
}
