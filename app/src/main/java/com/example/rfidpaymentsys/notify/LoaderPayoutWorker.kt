package com.example.rfidpaymentsys.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.rfidpaymentsys.data.remote.RealtimeDatabaseManager
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await

/** Runs about every 15 minutes while a loader is signed in: reminds them of approved GCash payouts. */
class LoaderPayoutWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!PayoutNotifier.isActive(applicationContext)) return Result.success()
        return try {
            val auth = FirebaseAuth.getInstance()
            if (auth.currentUser == null) auth.signInAnonymously().await()
            val toSend = RealtimeDatabaseManager().fetchApprovedGcashPayouts()
            if (toSend != null) PayoutNotifier.check(applicationContext, toSend)
            Result.success()
        } catch (e: Exception) {
            Result.success()
        }
    }
}
