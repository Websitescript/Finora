package com.finora.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val ACTION_REFRESH = "com.finora.app.REFRESH"
const val ACTION_NEXT = "com.finora.app.NEXT"
const val ACTION_PREV = "com.finora.app.PREV"

fun labelOf(id: String): String =
    if (id.startsWith("s:")) id.removePrefix("s:").removeSuffix(".NS").removeSuffix(".BO")
    else Metals.byId(id)?.name?.substringBefore(" ·") ?: id

object Widgets {
    fun updateAll(c: Context) {
        val m = AppWidgetManager.getInstance(c)
        for (cls in listOf(PriceWidget::class.java, AlertWidget::class.java)) {
            val ids = m.getAppWidgetIds(ComponentName(c, cls))
            if (ids.isNotEmpty()) render(c, m, ids, cls == PriceWidget::class.java)
        }
    }

    fun render(c: Context, m: AppWidgetManager, ids: IntArray, price: Boolean) {
        Store.load(c)
        val q = Store.quotes.value
        val rv = RemoteViews(c.packageName, if (price) R.layout.widget_price else R.layout.widget_alert)
        val t = if (Store.last.value > 0) SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(Store.last.value)) else "--"
        rv.setTextViewText(R.id.upd, t)
        if (price) {
            val items = Store.widgetItems.value
            val pages = maxOf(1, (items.size + 3) / 4)
            val page = Store.page(c).coerceIn(0, pages - 1)
            val rows = listOf(Triple(R.id.l1, R.id.p1, R.id.c1), Triple(R.id.l2, R.id.p2, R.id.c2), Triple(R.id.l3, R.id.p3, R.id.c3), Triple(R.id.l4, R.id.p4, R.id.c4))
            rows.forEachIndexed { i, (l, p, ch) ->
                val id = items.getOrNull(page * 4 + i)
                val x = id?.let { q[it] }
                rv.setTextViewText(l, id?.let { rowLabel(it, x) } ?: "")
                rv.setTextViewText(p, if (id == null) "" else x?.let { money(it.price, it.cur) } ?: "—")
                val pc = x?.pct
                rv.setTextViewText(ch, pc?.let { (if (it >= 0) "▲ " else "▼ ") + "%.2f%%".format(Math.abs(it)) } ?: "")
                rv.setTextColor(ch, if ((pc ?: 0.0) >= 0) Color.parseColor("#2DD4BF") else Color.parseColor("#FF6B6B"))
            }
            val vis = if (pages > 1) View.VISIBLE else View.GONE
            rv.setViewVisibility(R.id.prev, vis); rv.setViewVisibility(R.id.next, vis); rv.setViewVisibility(R.id.pg, vis)
            rv.setTextViewText(R.id.pg, "${page + 1}/$pages")
            fun bc(code: Int, action: String) = PendingIntent.getBroadcast(c, code, Intent(c, PriceWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            rv.setOnClickPendingIntent(R.id.prev, bc(3, ACTION_PREV))
            rv.setOnClickPendingIntent(R.id.next, bc(4, ACTION_NEXT))
            val cfg = PendingIntent.getActivity(c, 7, Intent(c, ConfigActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            rv.setOnClickPendingIntent(R.id.title, cfg)
        } else {
            val al = Store.alerts.value
            listOf(R.id.a1, R.id.a2, R.id.a3, R.id.a4).forEachIndexed { i, id ->
                val a = al.getOrNull(i)
                if (a == null) {
                    rv.setTextViewText(id, if (i == 0) "No alerts yet — tap to add" else "")
                } else {
                    val cur = Store.quotes.value[a.assetId]?.cur ?: "INR"
                    val now = Store.quotes.value[a.assetId]?.price
                    val st = if (a.active) "●" else "✓"
                    rv.setTextViewText(id, "$st ${a.assetName} ${if (a.above) "≥" else "≤"} ${money(a.target, cur)}" + (now?.let { "  ·  now ${money(it, cur)}" } ?: ""))
                    rv.setTextColor(id, if (a.active) Color.parseColor("#C9D1D9") else Color.parseColor("#F5C451"))
                }
            }
        }
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cls = if (price) PriceWidget::class.java else AlertWidget::class.java
        val ref = PendingIntent.getBroadcast(c, if (price) 1 else 2, Intent(c, cls).setAction(ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        rv.setOnClickPendingIntent(R.id.root, open)
        rv.setOnClickPendingIntent(R.id.refresh, ref)
        m.updateAppWidget(ids, rv)
    }

    fun pin(c: Context, price: Boolean): Boolean {
        val m = AppWidgetManager.getInstance(c)
        if (!m.isRequestPinAppWidgetSupported) return false
        return m.requestPinAppWidget(ComponentName(c, if (price) PriceWidget::class.java else AlertWidget::class.java), null, null)
    }
}

class PriceWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.render(c, m, ids, true)
    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        when (i.action) {
            ACTION_REFRESH -> Scheduler.refreshNow(c)
            ACTION_NEXT, ACTION_PREV -> {
                Store.load(c)
                val pages = maxOf(1, (Store.widgetItems.value.size + 3) / 4)
                val step = if (i.action == ACTION_NEXT) 1 else pages - 1
                Store.setPage(c, (Store.page(c) + step) % pages)
                Widgets.updateAll(c)
            }
        }
    }
}

class AlertWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = Widgets.render(c, m, ids, false)
    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        if (i.action == ACTION_REFRESH) Scheduler.refreshNow(c)
    }
}

fun rowLabel(id: String, x: Quote?): String =
    if (id.startsWith("s:")) stockLabel(id.removePrefix("s:"), x?.name ?: Store.watch.value.firstOrNull { "s:${it.symbol}" == id }?.name)
    else labelOf(id) + (x?.unit?.substringAfter(" · ", "")?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "")
