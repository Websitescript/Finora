package com.falah.pulse

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Locale

data class Metal(val id: String, val name: String, val unit: String)
data class Quote(val id: String, val name: String, val price: Double, val prev: Double?, val unit: String, val cur: String, val ts: Long) {
    val pct: Double? get() = prev?.takeIf { it != 0.0 }?.let { (price - it) / it * 100 }
}
data class Watch(val symbol: String, val name: String)
data class Alert(val id: Long, val assetId: String, val assetName: String, val above: Boolean, val target: Double, val active: Boolean = true, val firedAt: Long = 0)
data class Settings(val alertNotif: Boolean = true, val summary: Boolean = false, val live: Boolean = false)

object Metals {
    val list = listOf(
        Metal("gold999", "Gold 24K · 999", "per 10 g"),
        Metal("gold916", "Gold 22K · 916", "per 10 g"),
        Metal("gold750", "Gold 18K · 750", "per 10 g"),
        Metal("gold995", "Gold 995", "per 10 g"),
        Metal("silver999", "Silver 999", "per kg"),
        Metal("plat999", "Platinum 999", "per g"),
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

    fun setSettings(c: Context, s: Settings) {
        settings.value = s
        sp(c).edit().putBoolean("s_alert", s.alertNotif).putBoolean("s_sum", s.summary).putBoolean("s_live", s.live).apply()
        if (!s.live) Notifier.clearLive(c) else Notifier.live(c)
    }
}

object Api {
    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Pulse")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun num(s: String?) = s?.replace(",", "")?.trim()?.toDoubleOrNull()?.takeIf { it > 0 }

    /** IBJA rates via the same API BullionDesk uses. Latest session (PM if published, else AM). */
    fun metals(): Map<String, Double> {
        val out = mutableMapOf<String, Double>()
        val base = "https://ibja-api.vercel.app"
        runCatching {
            val j = JSONObject(get("$base/latest"))
            for (p in listOf("999", "995", "916", "750")) {
                (num(j.optString("lblGold${p}_PM")) ?: num(j.optString("lblGold${p}_AM")))?.let { out["gold$p"] = it }
            }
        }
        runCatching {
            val j = JSONObject(get("$base/silver/latest"))
            (num(j.optString("lblSilver999_PM")) ?: num(j.optString("lblSilver999_AM")))?.let { out["silver999"] = it }
        }
        runCatching {
            val j = JSONObject(get("$base/platinum/latest"))
            (num(j.optString("lblPlatinum999_PM")) ?: num(j.optString("lblPlatinum999_AM")))?.let { out["plat999"] = it }
        }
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
                m.await().forEach { (id, price) ->
                    val mt = Metals.byId(id) ?: return@forEach
                    val o = old[id]
                    val prev = if (o != null && o.price != price) o.price else o?.prev
                    new[id] = Quote(id, mt.name, price, prev, mt.unit, "INR", now); ok = true
                }
                s.awaitAll().forEach { (_, q) -> if (q != null) { new[q.id] = q.copy(ts = now); ok = true } }
            }
            if (!ok) return@withContext false
            Store.quotes.value = new
            Store.last.value = now
            Store.saveQuotes(app)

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
