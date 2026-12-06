package com.falah.pulse

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import java.util.Calendar
import java.util.concurrent.TimeUnit

class RefreshWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        Store.load(c)
        val ok = Repo.refresh(c)
        if (inputData.getBoolean("sched", false)) {
            if (ok && Store.settings.value.summary) Notifier.summary(c)
            Scheduler.next(c, append = true)
        }
        return Result.success()
    }
}

object Scheduler {
    // 8:30 AM, 12:00 PM, 6:00 PM (device time)
    private val slots = listOf(8 * 60 + 30, 12 * 60, 18 * 60)

    private fun nextSlot(now: Calendar): Calendar {
        for (day in 0..1) for (m in slots) {
            val t = (now.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, day)
                set(Calendar.HOUR_OF_DAY, m / 60); set(Calendar.MINUTE, m % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            if (t.timeInMillis > now.timeInMillis + 30_000) return t
        }
        return now
    }

    fun nextLabel(): String {
        val t = nextSlot(Calendar.getInstance())
        val h = t.get(Calendar.HOUR); val m = t.get(Calendar.MINUTE)
        return "%d:%02d %s".format(if (h == 0) 12 else h, m, if (t.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM")
    }

    fun next(c: Context, append: Boolean) {
        val now = Calendar.getInstance()
        val delay = nextSlot(now).timeInMillis - now.timeInMillis
        val req = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("sched" to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniqueWork("sched", if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP, req)
    }

    fun refreshNow(c: Context) {
        WorkManager.getInstance(c).enqueue(OneTimeWorkRequestBuilder<RefreshWorker>().build())
    }
}

object Notifier {
    private const val CH_ALERT = "alerts"; private const val CH_SUM = "summary"; private const val CH_LIVE = "live"

    fun channels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Price alerts", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_SUM, "Price updates", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Live prices", NotificationManager.IMPORTANCE_LOW))
    }

    private fun open(c: Context) = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun allowed(c: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun post(c: Context, id: Int, b: NotificationCompat.Builder) {
        if (allowed(c)) NotificationManagerCompat.from(c).notify(id, b.build())
    }

    fun alert(c: Context, a: Alert, price: Double) {
        channels(c)
        val cur = if (a.assetId.startsWith("s:")) Store.quotes.value[a.assetId]?.cur ?: "" else "INR"
        val b = NotificationCompat.Builder(c, CH_ALERT).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("${a.assetName} ${if (a.above) "above" else "below"} ${money(a.target, cur)}")
            .setContentText("Now ${money(price, cur)}")
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open(c))
        post(c, 1000 + (a.id % 100000).toInt(), b)
    }

    fun summary(c: Context) {
        channels(c)
        val q = Store.quotes.value
        val line = listOf("gold999", "silver999").mapNotNull { id -> q[id]?.let { "${it.name.substringBefore(" ·")} ${money(it.price, it.cur)}" } }.joinToString("  ·  ")
        val b = NotificationCompat.Builder(c, CH_SUM).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Prices updated").setContentText(line).setAutoCancel(true).setContentIntent(open(c))
        post(c, 2, b)
    }

    /** Ongoing notification. Realme / ColorOS can surface ongoing notifications as Live Alerts; Android 16 also gets the promoted flag. */
    fun live(c: Context) {
        channels(c)
        val q = Store.quotes.value
        val g = q["gold999"]; val s = q["silver999"]
        val title = listOfNotNull(g?.let { "Gold ${money(it.price, it.cur)}" }, s?.let { "Silver ${money(it.price, it.cur)}" }).joinToString("  ·  ").ifBlank { "Finora" }
        val text = Store.watch.value.take(3).mapNotNull { w -> q["s:${w.symbol}"]?.let { "${w.symbol.removeSuffix(".NS")} ${money(it.price, it.cur)}" } }.joinToString("   ")
        val b = NotificationCompat.Builder(c, CH_LIVE).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(c))
            .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        post(c, 3, b)
    }

    fun clearLive(c: Context) = NotificationManagerCompat.from(c).cancel(3)
}
