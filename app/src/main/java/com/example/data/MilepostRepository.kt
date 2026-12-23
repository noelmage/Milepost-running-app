package com.example.data

import android.content.Context
import com.example.R
import com.example.domain.BreakCategory
import com.example.domain.CheerPlan
import com.example.domain.CourseSource
import com.example.domain.CrewMember
import com.example.domain.CrewRole
import com.example.domain.CrewStatus
import com.example.domain.MAX_ITINERARY_STOPS
import com.example.domain.RaceStatus
import com.example.domain.RoutePoint
import com.example.domain.SplitCheckIn
import com.example.domain.SpotType
import com.example.domain.TrafficLevel
import com.example.domain.TravelMode
import com.example.domain.ViewingSpot
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.firestore.snapshots
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Locale

class MilepostRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val functions by lazy { FirebaseFunctions.getInstance() }

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please sign in with Google before accessing cheer plans.")
    }

    fun currentDisplayName(): String {
        val user = auth.currentUser
        val name = user?.displayName?.trim().orEmpty()
        if (name.isNotEmpty()) return name.take(60)
        val emailPrefix = user?.email?.substringBefore("@")?.trim().orEmpty()
        return emailPrefix.take(60).ifBlank { "Supporter" }
    }

    fun observeMyPlans(userId: String): Flow<List<CheerPlan>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "cheerPlans"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CheerPlan::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val root = unwrapFirestoreError(error) ?: throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(root, OperationType.LIST, FirestoreArea.PLANS)
                    }
                    throw error
                }
        )
    }

    fun observePlan(planId: String): Flow<CheerPlan?> = flow {
        val uid = requireUserId()
        require(planId.isNotBlank()) { "Plan ID must not be blank" }
        emitAll(
            db.collection("cheerPlans").document(planId)
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(CheerPlan::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val root = unwrapFirestoreError(error) ?: throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(root, OperationType.GET, FirestoreArea.PLANS)
                    }
                    throw error
                }
        )
    }

    fun observeSpots(planId: String): Flow<List<ViewingSpot>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection("cheerPlans").document(planId).collection("spots")
                .snapshots()
                .map { snap ->
                    snap.toObjects(ViewingSpot::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(compareBy<ViewingSpot> { it.orderIndex }.thenBy { it.distanceKm })
                }
                .catch { error ->
                    val root = unwrapFirestoreError(error) ?: throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(root, OperationType.LIST, FirestoreArea.SPOTS)
                    }
                    throw error
                }
        )
    }

    fun observeSplits(planId: String): Flow<List<SplitCheckIn>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection("cheerPlans").document(planId).collection("splits")
                .snapshots()
                .map { snap ->
                    snap.toObjects(SplitCheckIn::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.distanceKm }
                }
                .catch { error ->
                    val root = unwrapFirestoreError(error) ?: throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(root, OperationType.LIST, FirestoreArea.SPLITS)
                    }
                    throw error
                }
        )
    }

    fun observeCrew(planId: String): Flow<List<CrewMember>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection("cheerPlans").document(planId).collection("crew")
                .snapshots()
                .map { snap ->
                    snap.toObjects(CrewMember::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(compareBy<CrewMember> { it.role != CrewRole.ORGANIZER.name }.thenBy { it.displayName })
                }
                .catch { error ->
                    val root = unwrapFirestoreError(error) ?: throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(root, OperationType.LIST, FirestoreArea.CREW)
                    }
                    throw error
                }
        )
    }

    suspend fun createCheerPlan(
        raceName: String,
        courseSource: CourseSource,
        presetCourseId: String,
        totalDistanceKm: Double,
        runnerName: String,
        runnerBib: String,
        waveStartEpochMillis: Long,
        targetPaceSecPerKm: Int,
        travelMode: TravelMode,
        trafficLevel: TrafficLevel,
        arrivalBufferMinutes: Int,
        useMiles: Boolean,
        customRoutePoints: List<RoutePoint>,
        initialSpots: List<ViewingSpot>
    ): Result<String> {
        return try {
            requireUserId()
            val cleanRace = raceName.trim().take(100)
            val cleanRunner = runnerName.trim().take(60)
            val cleanBib = runnerBib.trim().take(20)
            require(cleanRace.isNotEmpty()) { "Please enter a race name." }
            require(cleanRunner.isNotEmpty()) { "Please enter your runner's name." }
            require(totalDistanceKm > 0.0 && totalDistanceKm <= 100.0) { "Course distance must be between 0.1 and 100 km." }

            val planPayload = buildMap<String, Any> {
                put("raceName", cleanRace)
                put("courseSource", courseSource.name)
                put("presetCourseId", presetCourseId.take(64))
                put("totalDistanceKm", totalDistanceKm)
                put("runnerName", cleanRunner)
                put("runnerBib", cleanBib)
                put("waveStartEpochMillis", waveStartEpochMillis.coerceAtLeast(1L))
                put("targetPaceSecPerKm", targetPaceSecPerKm.coerceIn(150, 900))
                put("travelMode", travelMode.name)
                put("trafficLevel", trafficLevel.name)
                put("arrivalBufferMinutes", arrivalBufferMinutes.coerceIn(0, 60))
                put("useMiles", useMiles)
                if (courseSource == CourseSource.GPX && customRoutePoints.isNotEmpty()) {
                    put("routePoints", customRoutePoints.take(100).map { it.toFirestoreMap() })
                }
                put("initialSpots", initialSpots.take(12).map(::spotFields))
            }
            val result = functions.getHttpsCallable("createCheerPlan").call(planPayload).await()
            val planId = (result.data as? Map<*, *>)?.get("planId") as? String
                ?: error("Could not confirm the new plan.")
            Result.success(planId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, FirestoreArea.PLANS)
            Result.failure(e)
        }
    }

    suspend fun joinPlanByCode(rawCode: String): Result<String> {
        return try {
            requireUserId()
            val code = rawCode.trim().uppercase(Locale.ROOT)
            require(code.matches(Regex("^[A-Z0-9]{6}$"))) {
                "Enter a valid 6-character crew code (letters and numbers)."
            }
            val result = functions.getHttpsCallable("joinCheerPlan").call(mapOf("code" to code)).await()
            val planId = (result.data as? Map<*, *>)?.get("planId") as? String
                ?: error("Could not confirm the crew membership.")
            Result.success(planId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, FirestoreArea.CREW_JOIN)
            Result.failure(e)
        }
    }

    suspend fun updateRaceStatus(
        planId: String,
        newStatus: RaceStatus,
        waveStartEpochMillis: Long? = null
    ): Result<Unit> {
        return try {
            requireUserId()
            val payload = buildMap<String, Any> {
                put("raceStatus", newStatus.name)
                if (waveStartEpochMillis != null && waveStartEpochMillis > 0L) {
                    put("waveStartEpochMillis", waveStartEpochMillis)
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            db.collection("cheerPlans").document(planId).update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.PLANS)
            Result.failure(e)
        }
    }

    suspend fun updatePlanTransitAndTraffic(
        planId: String,
        travelMode: TravelMode,
        trafficLevel: TrafficLevel,
        arrivalBufferMinutes: Int
    ): Result<Unit> {
        return try {
            requireUserId()
            db.collection("cheerPlans").document(planId).update(
                mapOf(
                    "travelMode" to travelMode.name,
                    "trafficLevel" to trafficLevel.name,
                    "arrivalBufferMinutes" to arrivalBufferMinutes.coerceIn(0, 60),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.PLANS)
            Result.failure(e)
        }
    }

    suspend fun updatePlanDetails(
        planId: String,
        isOrganizer: Boolean,
        raceName: String,
        runnerName: String,
        runnerBib: String,
        waveStartEpochMillis: Long?,
        targetPaceSecPerKm: Int,
        useMiles: Boolean
    ): Result<Unit> {
        return try {
            requireUserId()
            val payload = buildMap<String, Any> {
                if (isOrganizer) {
                    val cleanRace = raceName.trim().take(100)
                    val cleanRunner = runnerName.trim().take(60)
                    require(cleanRace.isNotEmpty()) { "Please enter a race name." }
                    require(cleanRunner.isNotEmpty()) { "Please enter your runner's name." }
                    put("raceName", cleanRace)
                    put("runnerName", cleanRunner)
                    put("runnerBib", runnerBib.trim().take(20))
                    put("targetPaceSecPerKm", targetPaceSecPerKm.coerceIn(150, 900))
                    put("useMiles", useMiles)
                }
                if (waveStartEpochMillis != null) {
                    put("waveStartEpochMillis", waveStartEpochMillis.coerceAtLeast(1L))
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            db.collection("cheerPlans").document(planId).update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.PLANS)
            Result.failure(e)
        }
    }

    suspend fun updatePlanCourseRoute(
        planId: String,
        routePoints: List<RoutePoint>,
        totalDistanceKm: Double,
        spotUpdates: List<SpotLocationUpdate>
    ): Result<Unit> {
        return try {
            requireUserId()
            require(routePoints.size >= 2) { "Imported route must contain at least 2 points." }
            val trimmedPoints = routePoints.take(280).map { it.toFirestoreMap() }
            val safeKm = totalDistanceKm.coerceIn(0.5, 99.5)
            val planRef = db.collection("cheerPlans").document(planId)
            val batch = db.batch()
            batch.update(
                planRef,
                mapOf(
                    "courseSource" to CourseSource.GPX.name,
                    "presetCourseId" to "",
                    "totalDistanceKm" to safeKm,
                    "routePoints" to trimmedPoints,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            addSpotLocationUpdates(batch, planId, spotUpdates)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.PLANS)
            Result.failure(e)
        }
    }

    suspend fun saveItineraryStops(
        planId: String,
        orderedSpots: List<ViewingSpot>,
        replaceSpotIds: List<String>
    ): Result<Unit> {
        return try {
            requireUserId()
            require(orderedSpots.size <= MAX_ITINERARY_STOPS) {
                "An itinerary can contain up to $MAX_ITINERARY_STOPS stops."
            }
            val spots = db.collection("cheerPlans").document(planId).collection("spots")
            val batch = db.batch()
            replaceSpotIds.forEach { batch.delete(spots.document(it)) }
            orderedSpots.forEachIndexed { index, spot ->
                if (spot.id.isBlank()) {
                    batch.set(spots.document(), spotToCreateMap(spot.copy(orderIndex = index)))
                } else if (spot.orderIndex != index) {
                    batch.update(
                        spots.document(spot.id),
                        mapOf("orderIndex" to index, "updatedAt" to FieldValue.serverTimestamp())
                    )
                }
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    suspend fun addSpot(planId: String, spot: ViewingSpot): Result<String> {
        return try {
            requireUserId()
            require(spot.name.trim().isNotEmpty()) { "Spot name is required." }
            val spotRef = db.collection("cheerPlans").document(planId).collection("spots").document()
            spotRef.set(spotToCreateMap(spot)).await()
            Result.success(spotRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    /**
     * Atomically inserts [spot] at [insertIndex] within [existingOrderedSpots] and normalizes
     * all spots to dense orderIndex values (0..N) in a single Firestore write batch.
     */
    suspend fun insertSpotAt(
        planId: String,
        spot: ViewingSpot,
        existingOrderedSpots: List<ViewingSpot>,
        insertIndex: Int
    ): Result<String> {
        return try {
            requireUserId()
            require(spot.name.trim().isNotEmpty()) { "Spot name is required." }
            val safeExisting = existingOrderedSpots.filter { it.id.isNotBlank() }
            val clampedIndex = insertIndex.coerceIn(0, safeExisting.size.coerceAtMost(50))
            val spotsCol = db.collection("cheerPlans").document(planId).collection("spots")
            val newRef = spotsCol.document()
            val batch = db.batch()

            batch.set(newRef, spotToCreateMap(spot.copy(orderIndex = clampedIndex)))

            safeExisting.forEachIndexed { oldIdx, existing ->
                val newIdx = (if (oldIdx >= clampedIndex) oldIdx + 1 else oldIdx).coerceIn(0, 50)
                if (existing.orderIndex != newIdx) {
                    batch.update(
                        spotsCol.document(existing.id),
                        mapOf(
                            "orderIndex" to newIdx,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }

            batch.commit().await()
            Result.success(newRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    /**
     * Persists a new explicit itinerary order by writing dense orderIndex (0..N-1) across
     * all provided spots in a single atomic Firestore write batch.
     */
    suspend fun reorderSpots(
        planId: String,
        orderedSpots: List<ViewingSpot>
    ): Result<Unit> {
        return try {
            requireUserId()
            val validSpots = orderedSpots.filter { it.id.isNotBlank() }.take(51)
            if (validSpots.isEmpty()) return Result.success(Unit)
            val spotsCol = db.collection("cheerPlans").document(planId).collection("spots")
            val batch = db.batch()
            var hasChanges = false
            validSpots.forEachIndexed { idx, spot ->
                val targetIndex = idx.coerceIn(0, 50)
                if (spot.orderIndex != targetIndex) {
                    batch.update(
                        spotsCol.document(spot.id),
                        mapOf(
                            "orderIndex" to targetIndex,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    hasChanges = true
                }
            }
            if (hasChanges) {
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    suspend fun addBreakStop(
        planId: String,
        name: String,
        category: BreakCategory,
        anchorDistanceKm: Double,
        latitude: Double,
        longitude: Double,
        plannedStayMinutes: Int,
        plannedStartEpochMillis: Long,
        note: String,
        orderIndex: Int
    ): Result<String> {
        val breakSpot = ViewingSpot(
            orderIndex = orderIndex.coerceIn(0, 50),
            name = name.trim().take(80).ifBlank { category.label },
            distanceKm = anchorDistanceKm.coerceIn(0.0, 100.0),
            latitude = latitude.coerceIn(-90.0, 90.0),
            longitude = longitude.coerceIn(-180.0, 180.0),
            crowdNote = note.trim().take(200),
            transitTip = "Tap Navigate in Maps for directions to this ${category.label.lowercase()} stop.",
            locked = true,
            transitMinutes = 0,
            congestionMinutes = 0,
            spotType = SpotType.BREAK.name,
            breakCategory = category.name,
            plannedStayMinutes = plannedStayMinutes.coerceIn(5, 240),
            plannedStartEpochMillis = plannedStartEpochMillis.coerceAtLeast(0L)
        )
        return addSpot(planId, breakSpot)
    }

    suspend fun updateBreakStartTime(
        planId: String,
        spotId: String,
        plannedStartEpochMillis: Long
    ): Result<Unit> {
        return try {
            requireUserId()
            require(spotId.isNotBlank()) { "Spot ID cannot be blank" }
            db.collection("cheerPlans").document(planId)
                .collection("spots").document(spotId)
                .update(
                    mapOf(
                        "plannedStartEpochMillis" to plannedStartEpochMillis.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    data class SpotLocationUpdate(
        val spotId: String,
        val latitude: Double,
        val longitude: Double,
        val distanceKm: Double,
        val address: String
    )

    suspend fun updateSpotLocationsBatch(
        planId: String,
        updates: List<SpotLocationUpdate>
    ): Result<Unit> {
        return try {
            requireUserId()
            val batch = db.batch()
            addSpotLocationUpdates(batch, planId, updates)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    private fun addSpotLocationUpdates(batch: WriteBatch, planId: String, updates: List<SpotLocationUpdate>) {
        val spots = db.collection("cheerPlans").document(planId).collection("spots")
        for (update in updates) {
            batch.update(
                spots.document(update.spotId),
                mapOf(
                    "latitude" to update.latitude.coerceIn(-90.0, 90.0),
                    "longitude" to update.longitude.coerceIn(-180.0, 180.0),
                    "distanceKm" to update.distanceKm.coerceIn(0.0, 100.0),
                    "address" to update.address.trim().take(160),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
        }
    }

    suspend fun deleteSpot(planId: String, spotId: String): Result<Unit> {
        return try {
            requireUserId()
            require(spotId.isNotBlank()) { "Spot ID cannot be blank" }
            db.collection("cheerPlans").document(planId).collection("spots").document(spotId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, FirestoreArea.SPOTS)
            Result.failure(e)
        }
    }

    internal suspend fun syncSplit(split: PendingSplit): Boolean {
        check(requireUserId() == split.userId)
        val result = functions.getHttpsCallable("logSplitCheckIn").call(
            mapOf(
                "planId" to split.planId,
                "splitId" to split.id,
                "distanceKm" to split.distanceKm,
                "elapsedSeconds" to split.elapsedSeconds,
                "note" to split.note,
                "observedAtEpochMillis" to split.observedAtEpochMillis,
                "expectedAuthorUid" to split.userId
            )
        ).await()
        return (result.data as? Map<*, *>)?.get("removed") == true
    }

    suspend fun deleteSplitCheckIn(planId: String, splitId: String): Result<Unit> {
        return try {
            requireUserId()
            db.collection("cheerPlans").document(planId).collection("splits").document(splitId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, FirestoreArea.SPLITS)
            Result.failure(e)
        }
    }

    suspend fun updateMyCrewStatus(
        planId: String,
        assignedSpotId: String,
        status: CrewStatus,
        statusNote: String,
        isOrganizer: Boolean
    ): Result<Unit> {
        return try {
            val authedUid = requireUserId()
            val crewRef = db.collection("cheerPlans").document(planId).collection("crew").document(authedUid)
            val snap = crewRef.get().await()
            if (snap.exists()) {
                val existingMember = snap.toObject(CrewMember::class.java)
                val cleanSpotId = assignedSpotId.take(128)
                val updates = mutableMapOf<String, Any>(
                    "displayName" to currentDisplayName(),
                    "assignedSpotId" to cleanSpotId,
                    "status" to status.name,
                    "statusNote" to statusNote.trim().take(140),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanSpotId.isNotBlank() && existingMember?.isSkipping(cleanSpotId) == true) {
                    updates["skippedSpotIds"] = existingMember.skippedSpotIds.filterNot { it == cleanSpotId }
                }
                crewRef.update(updates).await()
            } else {
                crewRef.set(
                    mapOf(
                        "displayName" to currentDisplayName(),
                        "role" to if (isOrganizer) CrewRole.ORGANIZER.name else CrewRole.SUPPORTER.name,
                        "assignedSpotId" to assignedSpotId.take(128),
                        "status" to status.name,
                        "statusNote" to statusNote.trim().take(140),
                        "skippedSpotIds" to emptyList<String>(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.CREW)
            Result.failure(e)
        }
    }

    suspend fun toggleSkipSpot(
        planId: String,
        spotId: String,
        skip: Boolean,
        isOrganizer: Boolean
    ): Result<Boolean> {
        return try {
            val uid = requireUserId()
            val cleanSpotId = spotId.trim().take(128)
            require(cleanSpotId.isNotEmpty()) { "Spot ID cannot be blank" }
            val crewRef = db.collection("cheerPlans").document(planId).collection("crew").document(uid)
            val resultSkip = db.runTransaction { transaction ->
                val snap = transaction.get(crewRef)
                if (snap.exists()) {
                    val member = snap.toObject(CrewMember::class.java)
                    val currentSkips = member?.skippedSpotIds.orEmpty().filter { it.isNotBlank() }
                    val nextSkips = if (skip) {
                        (currentSkips + cleanSpotId).distinct().take(50)
                    } else {
                        currentSkips.filterNot { it == cleanSpotId }
                    }
                    val updates = mutableMapOf<String, Any>(
                        "skippedSpotIds" to nextSkips,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    if (skip && member?.assignedSpotId == cleanSpotId && member.status == CrewStatus.AT_SPOT.name) {
                        updates["assignedSpotId"] = ""
                        updates["status"] = CrewStatus.PLANNING.name
                        updates["statusNote"] = ""
                    }
                    transaction.update(crewRef, updates)
                } else {
                    transaction.set(
                        crewRef,
                        mapOf(
                            "displayName" to currentDisplayName(),
                            "role" to if (isOrganizer) CrewRole.ORGANIZER.name else CrewRole.SUPPORTER.name,
                            "assignedSpotId" to "",
                            "status" to CrewStatus.PLANNING.name,
                            "statusNote" to "",
                            "skippedSpotIds" to if (skip) listOf(cleanSpotId) else emptyList(),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                skip
            }.await()
            Result.success(resultSkip)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.CREW)
            Result.failure(e)
        }
    }

    suspend fun undoSpotCheckIn(planId: String, spotId: String): Result<Boolean> {
        return try {
            val uid = requireUserId()
            val crewRef = db.collection("cheerPlans").document(planId).collection("crew").document(uid)
            val undone = db.runTransaction { transaction ->
                val member = transaction.get(crewRef).toObject(CrewMember::class.java)
                if (member?.isCheckedInAt(spotId) != true) return@runTransaction false

                transaction.update(
                    crewRef,
                    mapOf(
                        "assignedSpotId" to "",
                        "status" to CrewStatus.PLANNING.name,
                        "statusNote" to "",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                true
            }.await()
            Result.success(undone)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.CREW)
            Result.failure(e)
        }
    }

    suspend fun correctInferredStart(planId: String, expectedStart: Long, correctedStart: Long): Result<Unit> =
        manageCrew("correctInferredStart", mapOf(
            "planId" to planId, "expectedStart" to expectedStart, "correctedStart" to correctedStart
        ))

    suspend fun managePlanPreview(planId: String, publish: Boolean): Result<String?> {
        return try {
            requireUserId()
            val action = if (publish) "publish" else "revoke"
            val response = functions.getHttpsCallable("managePlanPreview")
                .call(mapOf("planId" to planId, "action" to action)).await()
            val token = (response.data as? Map<*, *>)?.get("token") as? String
            if (publish) check(token != null && token.matches(Regex("[a-f0-9]{48}")))
            Result.success(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rotateCrewCode(planId: String): Result<Unit> =
        manageCrew("rotateCrewCode", mapOf("planId" to planId))

    suspend fun removeCrewMember(planId: String, memberUid: String): Result<Unit> =
        manageCrew("removeCrewMember", mapOf("planId" to planId, "memberUid" to memberUid))

    private suspend fun manageCrew(callable: String, data: Map<String, Any>): Result<Unit> {
        return try {
            requireUserId()
            functions.getHttpsCallable(callable).call(data).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, FirestoreArea.CREW)
            Result.failure(e)
        }
    }

    suspend fun deleteOrLeavePlan(plan: CheerPlan): Result<Unit> {
        return try {
            val uid = requireUserId()
            val planRef = db.collection("cheerPlans").document(plan.id)
            if (plan.ownerId == uid) {
                functions.getHttpsCallable("deleteCheerPlan").call(mapOf("planId" to plan.id)).await()
            } else {
                val batch = db.batch()
                batch.delete(planRef.collection("crew").document(uid))
                batch.update(
                    planRef,
                    mapOf(
                        "memberUids" to FieldValue.arrayRemove(uid),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, FirestoreArea.PLANS)
            Result.failure(e)
        }
    }

    private fun spotFields(spot: ViewingSpot): Map<String, Any> = mapOf(
        "name" to spot.name.trim().take(80).ifBlank { "Viewing Spot" },
        "distanceKm" to spot.distanceKm.coerceIn(0.0, 100.0),
        "latitude" to spot.latitude.coerceIn(-90.0, 90.0),
        "longitude" to spot.longitude.coerceIn(-180.0, 180.0),
        "crowdNote" to spot.crowdNote.trim().take(200),
        "transitTip" to spot.transitTip.trim().take(200),
        "locked" to spot.locked,
        "transitMinutes" to spot.transitMinutes.coerceIn(0, 180),
        "congestionMinutes" to spot.congestionMinutes.coerceIn(0, 120)
    )

    private fun spotToCreateMap(spot: ViewingSpot): Map<String, Any> = spotFields(spot) + mapOf(
        "orderIndex" to spot.orderIndex.coerceIn(0, 50),
        "spotType" to spot.parsedSpotType().name,
        "address" to spot.address.trim().take(160),
        "breakCategory" to (spot.parsedBreakCategory()?.name ?: ""),
        "plannedStayMinutes" to spot.plannedStayMinutes.coerceIn(0, 240),
        "plannedStartEpochMillis" to spot.plannedStartEpochMillis.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}
