package com.example.data

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.domain.CheerPlan
import com.example.domain.PaceProjectionEngine
import com.example.domain.ViewingSpot
import com.example.domain.mergeRaceSplits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36, 37])
class PendingSplitQueueTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val split = PendingSplit(
        "split-1", "crew-1", "plan-1", 10.0, 3600, "Spotted at the bridge", 1_800_000_000_000L
    )

    @Test
    fun failedDiskWriteDoesNotPublishASavedSplit() = runBlocking {
        val prefs = context.getSharedPreferences("split-failure", Context.MODE_PRIVATE)
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor =
                object : SharedPreferences.Editor by prefs.edit() {
                    override fun commit() = false
                }
        }
        val queue = PendingSplitQueue(failing)
        val failure = runCatching { queue.add(split) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(queue.splits.value.isEmpty())
    }

    @Test
    fun pendingSplitRetainsItsIdentityAndObservationTimeAfterReload() = runBlocking {
        val preferences = context.getSharedPreferences("split-queue-test", Context.MODE_PRIVATE)
        val queue = PendingSplitQueue(preferences)
        queue.add(split)
        val reloaded = PendingSplitQueue(preferences)
        assertEquals(listOf(split), reloaded.splits.value)
        reloaded.setState(split.id, SplitSyncState.SENT)
        assertEquals(listOf(split.copy(state = SplitSyncState.SENT)), PendingSplitQueue(preferences).splits.value)
        reloaded.remove(setOf(split.id))
        assertEquals(emptyList<PendingSplit>(), PendingSplitQueue(preferences).splits.value)
    }

    @Test
    fun queuedObservationUpdatesEtaAndServerEchoDoesNotDuplicateIt() {
        val plan = CheerPlan(waveStartEpochMillis = split.observedAtEpochMillis - 3_000_000L)
        val spots = listOf(ViewingSpot(distanceKm = 12.0))
        val queued = split.toSplit()
        val local = mergeRaceSplits(emptyList(), listOf(queued))
        val originalEta = PaceProjectionEngine.computeSchedule(plan, spots, emptyList(), 3000).single().runnerEtaEpochMillis
        val localEta = PaceProjectionEngine.computeSchedule(plan, spots, local, 3000).single().runnerEtaEpochMillis
        val pace = PaceProjectionEngine.computeProjectedPaceSecPerKm(plan.targetPaceSecPerKm, local)
        assertNotEquals(originalEta, localEta)
        assertEquals(split.observedAtEpochMillis + 2_000L * pace, localEta)

        val confirmed = queued.copy(verifiedAuthorName = "Crew member")
        val reconciled = mergeRaceSplits(listOf(confirmed), listOf(queued))
        assertEquals(listOf(confirmed), reconciled)
        assertEquals(localEta, PaceProjectionEngine.computeSchedule(plan, spots, reconciled, 3000).single().runnerEtaEpochMillis)
    }

    @Test
    fun retrySendsTheSameObservationAndNeverUsesAnotherAccount() = runBlocking {
        val preferences = context.getSharedPreferences("split-retry-test", Context.MODE_PRIVATE)
        val queue = PendingSplitQueue(preferences)
        val other = split.copy(id = "split-2", userId = "crew-2")
        queue.add(split)
        queue.add(other)
        val attempts = mutableListOf<PendingSplit>()
        val send: suspend (PendingSplit) -> Boolean = { sighting ->
            attempts += sighting
            if (attempts.size == 1) error("Connection dropped before acknowledgment")
            false
        }
        assertFalse(queue.sendWaiting(split.userId, { true }, send))
        assertEquals(SplitSyncState.WAITING, queue.splits.value.first().state)
        val reopened = PendingSplitQueue(preferences)
        assertTrue(reopened.sendWaiting(split.userId, { false }, send))
        assertTrue(reopened.sendWaiting(split.userId, { true }, send))
        assertTrue(reopened.sendWaiting(split.userId, { true }, send))
        assertEquals(listOf(split, split), attempts)
        assertEquals(listOf(split.copy(state = SplitSyncState.SENT), other), reopened.splits.value)
    }
}
