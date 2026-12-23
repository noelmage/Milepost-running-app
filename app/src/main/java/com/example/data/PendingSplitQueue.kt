package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.domain.SplitCheckIn
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal enum class SplitSyncState { WAITING, SENT, REJECTED }

internal data class PendingSplit(
    val id: String,
    val userId: String,
    val planId: String,
    val distanceKm: Double,
    val elapsedSeconds: Int,
    val note: String,
    val observedAtEpochMillis: Long,
    val state: SplitSyncState = SplitSyncState.WAITING
) {
    fun toSplit() = SplitCheckIn(
        id = id,
        distanceKm = distanceKm,
        elapsedSeconds = elapsedSeconds,
        observedAtEpochMillis = observedAtEpochMillis,
        recordedByUid = userId,
        note = note
    )
}

internal class PendingSplitQueue(private val preferences: SharedPreferences) {
    private val state = MutableStateFlow(read())
    val splits = state.asStateFlow()

    suspend fun add(split: PendingSplit) = change { it + split }

    suspend fun setState(id: String, state: SplitSyncState) = change { entries ->
        entries.map { if (it.id == id) it.copy(state = state) else it }
    }

    suspend fun remove(ids: Set<String>) = change { entries -> entries.filterNot { it.id in ids } }

    suspend fun sendWaiting(
        userId: String,
        canSend: () -> Boolean,
        send: suspend (PendingSplit) -> Boolean
    ): Boolean {
        val pending = splits.value
            .filter { it.userId == userId && it.state == SplitSyncState.WAITING }
            .sortedBy { it.observedAtEpochMillis }
        for (split in pending) {
            if (!canSend()) return true
            try {
                val removed = withTimeoutOrNull(20_000L) { send(split) } ?: return false
                if (removed) remove(setOf(split.id)) else setState(split.id, SplitSyncState.SENT)
            } catch (error: FirebaseFunctionsException) {
                when (error.code) {
                    FirebaseFunctionsException.Code.PERMISSION_DENIED,
                    FirebaseFunctionsException.Code.NOT_FOUND,
                    FirebaseFunctionsException.Code.INVALID_ARGUMENT,
                    FirebaseFunctionsException.Code.ALREADY_EXISTS,
                    FirebaseFunctionsException.Code.FAILED_PRECONDITION -> setState(split.id, SplitSyncState.REJECTED)
                    else -> return false
                }
            } catch (_: IllegalStateException) {
                return false
            }
        }
        return true
    }

    private suspend fun change(transform: (List<PendingSplit>) -> List<PendingSplit>) =
        withContext(Dispatchers.IO) {
            synchronized(this@PendingSplitQueue) {
                val current = state.value
                val next = transform(current)
                if (next != current) {
                    val array = JSONArray()
                    next.forEach { split ->
                        array.put(JSONObject()
                            .put("id", split.id)
                            .put("userId", split.userId)
                            .put("planId", split.planId)
                            .put("distanceKm", split.distanceKm)
                            .put("elapsedSeconds", split.elapsedSeconds)
                            .put("note", split.note)
                            .put("observedAtEpochMillis", split.observedAtEpochMillis)
                            .put("state", split.state.name))
                    }
                    persist(array.toString())
                    state.value = next
                }
            }
        }

    // KTX edit discards commit's result. Only publish the new queue after a confirmed write.
    @SuppressLint("UseKtx")
    private fun persist(json: String) {
        val editor = preferences.edit()
        editor.putString("splits", json)
        check(editor.commit()) { "Could not save the split on this phone." }
    }

    private fun read(): List<PendingSplit> {
        val raw = preferences.getString("splits", "[]") ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val result = ArrayList<PendingSplit>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val parsed = runCatching {
                PendingSplit(
                    id = row.getString("id"),
                    userId = row.getString("userId"),
                    planId = row.getString("planId"),
                    distanceKm = row.getDouble("distanceKm"),
                    elapsedSeconds = row.getInt("elapsedSeconds"),
                    note = row.getString("note"),
                    observedAtEpochMillis = row.getLong("observedAtEpochMillis"),
                    state = SplitSyncState.valueOf(row.getString("state"))
                )
            }.getOrNull()
            if (parsed != null) result.add(parsed)
        }
        return result
    }

    companion object {
        @Volatile private var instance: PendingSplitQueue? = null

        fun get(context: Context): PendingSplitQueue = instance ?: synchronized(this) {
            instance ?: PendingSplitQueue(
                context.applicationContext.getSharedPreferences("pending_race_splits", Context.MODE_PRIVATE)
            ).also { instance = it }
        }
    }
}

class SplitSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER_ID) ?: return Result.failure()
        val queue = PendingSplitQueue.get(applicationContext)
        val repository = MilepostRepository(applicationContext)
        val drained = queue.sendWaiting(userId, { Firebase.auth.currentUser?.uid == userId }, repository::syncSplit)
        return if (drained) Result.success() else Result.retry()
    }

    companion object {
        private const val USER_ID = "userId"

        internal fun schedule(context: Context, userId: String, newlyQueued: Boolean = false) {
            val work = OneTimeWorkRequestBuilder<SplitSyncWorker>()
                .setInputData(workDataOf(USER_ID to userId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "race-split-sync-$userId",
                if (newlyQueued) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                work
            )
        }
    }
}
