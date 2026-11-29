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
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Tells a client, with a normal phone notification, that their balance is low.
 * It fires once each time the balance drops below the limit, and again only after a top-up
 * has brought it back up and it drops again.
 */
object LowBalanceNotifier {
    const val LOW_BALANCE = 50.0

    private const val CHANNEL_ID = "low_balance"
    private const val PREFS = "low_balance"
    private const val WORK_NAME = "low_balance_check"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Starts checking this client's balance in the background, even when the app is closed. */
    fun watch(context: Context, userId: String) {
        prefs(context).edit().putString("watched", userId).apply()
        val request = PeriodicWorkRequestBuilder<LowBalanceWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Stops the background checks (used when the client logs out). */
    fun stop(context: Context) {
        prefs(context).edit().remove("watched").apply()
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    fun watchedUser(context: Context): String? = prefs(context).getString("watched", null)

    /** Shows the reminder when [balance] is under the limit and it has not been shown for this low spell yet. */
    fun check(context: Context, userId: String, balance: Double) {
        val p = prefs(context)
        val key = "notified_$userId"
        if (balance >= LOW_BALANCE) {
            if (p.getBoolean(key, false)) p.edit().putBoolean(key, false).apply()
            return
        }
        if (p.getBoolean(key, false)) return
        if (!canNotify(context)) return
        show(context, balance)
        p.edit().putBoolean(key, true).apply()
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission")
    private fun show(context: Context, balance: Double) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Low balance reminders", NotificationManager.IMPORTANCE_HIGH)
            channel.description = "Reminds you to top up when your balance is running low"
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "Your balance is ₱" + String.format(Locale.US, "%,.2f", balance) +
            ". Top up soon so you don't run out on your next ride."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_low_balance)
            .setContentTitle("Low balance")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(1001, notification)
    }
}
