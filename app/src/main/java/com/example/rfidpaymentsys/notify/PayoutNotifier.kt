package com.example.rfidpaymentsys.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.rfidpaymentsys.MainActivity
import com.example.rfidpaymentsys.R
import com.example.rfidpaymentsys.data.model.PayoutRequest
import java.util.concurrent.TimeUnit

/**
 * Tells the loader, with a phone notification, that the admin approved a payout
 * that has to be sent through GCash. Cash payouts do not trigger it.
 */
object PayoutNotifier {
    private const val CHANNEL_ID = "payouts_to_send"
    private const val PREFS = "payout_notifier"
    private const val WORK_NAME = "loader_payout_check"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Starts checking for approved GCash payouts in the background, even when the app is closed. */
    fun watch(context: Context) {
        prefs(context).edit().putBoolean("active", true).apply()
        val request = PeriodicWorkRequestBuilder<LoaderPayoutWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun stop(context: Context) {
        prefs(context).edit().putBoolean("active", false).remove("notified").apply()
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    fun isActive(context: Context): Boolean = prefs(context).getBoolean("active", false)

    /** Notifies about GCash payouts that were not announced yet. [toSend] is every approved GCash payout. */
    fun check(context: Context, toSend: List<PayoutRequest>) {
        val p = prefs(context)
        val known = p.getStringSet("notified", emptySet()) ?: emptySet()
        val currentIds = toSend.map { it.id }.toSet()
        val fresh = toSend.filter { it.id !in known }
        if (fresh.isNotEmpty() && canNotify(context)) {
            show(context, toSend)
            p.edit().putStringSet("notified", currentIds).apply()
        } else if (fresh.isEmpty()) {
            // Keep only payouts that are still waiting, so the list does not grow forever
            p.edit().putStringSet("notified", currentIds.intersect(known)).apply()
        }
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission")
    private fun show(context: Context, toSend: List<PayoutRequest>) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Payouts to send", NotificationManager.IMPORTANCE_HIGH)
            channel.description = "Tells the loader when an approved payout must be sent through GCash"
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val total = toSend.sumOf { it.amount }
        val text = if (toSend.size == 1) {
            "Send ₱" + String.format(java.util.Locale.US, "%,.2f", total) + " to " + toSend[0].operatorName + " through GCash."
        } else {
            "${toSend.size} payouts (₱" + String.format(java.util.Locale.US, "%,.2f", total) + ") are waiting to be sent through GCash."
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_low_balance)
            .setContentTitle("Payout to send")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(1002, notification)
    }
}
