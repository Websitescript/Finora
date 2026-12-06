package com.falah.pulse

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val ACTION_REFRESH = "com.falah.pulse.REFRESH"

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
            rv.setRemoteAdapter(R.id.list, Intent(c, PriceListService::class.java))
            rv.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 8, Intent(c, MainActivity::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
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
        if (price) m.notifyAppWidgetViewDataChanged(ids, R.id.list)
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
        if (i.action == ACTION_REFRESH) Scheduler.refreshNow(c)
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
    labelOf(id) + (if (!id.startsWith("s:")) x?.unit?.substringAfter(" · ", "")?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "" else "")

/** Scrollable list for the Price widget: every price or stock chosen in the picker. */
class PriceListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = object : RemoteViewsFactory {
        val c: Context = applicationContext
        var items = listOf<String>()
        override fun onCreate() {}
        override fun onDataSetChanged() { Store.load(c); items = Store.widgetItems.value }
        override fun onDestroy() {}
        override fun getCount() = items.size
        override fun getViewAt(position: Int): RemoteViews {
            val id = items[position]
            val x = Store.quotes.value[id]
            val rv = RemoteViews(c.packageName, R.layout.widget_row)
            rv.setTextViewText(R.id.rl, rowLabel(id, x))
            rv.setTextViewText(R.id.rp, x?.let { money(it.price, it.cur) } ?: "—")
            val pc = x?.pct
            rv.setTextViewText(R.id.rc, pc?.let { (if (it >= 0) "▲ " else "▼ ") + "%.2f%%".format(Math.abs(it)) } ?: "")
            rv.setTextColor(R.id.rc, if ((pc ?: 0.0) >= 0) Color.parseColor("#2DD4BF") else Color.parseColor("#FF6B6B"))
            rv.setOnClickFillInIntent(R.id.row, Intent())
            return rv
        }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
    }
}
