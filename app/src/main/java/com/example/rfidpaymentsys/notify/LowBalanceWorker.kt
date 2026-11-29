package com.example.rfidpaymentsys.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.rfidpaymentsys.data.remote.RealtimeDatabaseManager
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await

/** Runs about every 15 minutes: looks up the signed-in client's balance and reminds them if it is low. */
class LowBalanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val userId = LowBalanceNotifier.watchedUser(applicationContext) ?: return Result.success()
        return try {
            val auth = FirebaseAuth.getInstance()
            if (auth.currentUser == null) auth.signInAnonymously().await()
            val balance = RealtimeDatabaseManager().fetchUserBalance(userId)
            if (balance != null) LowBalanceNotifier.check(applicationContext, userId, balance)
            Result.success()
        } catch (e: Exception) {
            // Probably no connection; the next scheduled run tries again
            Result.success()
        }
    }
}
