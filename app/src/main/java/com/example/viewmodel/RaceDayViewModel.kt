package com.example.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AddressGeocoder
import com.example.data.BulkAddressPreviewItem
import com.example.data.MilepostRepository
import com.example.data.PendingSplit
import com.example.data.PendingSplitQueue
import com.example.data.SplitSyncState
import com.example.data.unwrapFirestoreError
import com.example.domain.AddressImportEngine
import com.example.domain.BreakCategory
import com.example.domain.CandidateSpot
import com.example.domain.CheerPlan
import com.example.domain.ComputedSpotSchedule
import com.example.domain.CourseSource
import com.example.domain.CrewMember
import com.example.domain.CrewStatus
import com.example.domain.LiveRaceTelemetry
import com.example.domain.mergeRaceSplits
import com.example.domain.PaceProjectionEngine
import com.example.domain.ParsedGpxCourse
import com.example.domain.PresetMarathonCourses
import com.example.domain.RaceStatus
import com.example.domain.RaceTiming
import com.example.domain.RoutePoint
import com.example.domain.SplitCheckIn
import com.example.domain.SpotType
import com.example.domain.SuggestedSpotOption
import com.example.domain.SuggestedSpotRanker
import com.example.domain.TrafficLevel
import com.example.domain.TravelMode
import com.example.domain.UiState
import com.example.domain.ViewingSpot
import com.example.domain.ViewingSpotOptimizer
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

data class RaceDayBundle(
    val plan: CheerPlan,
    val routePoints: List<RoutePoint>,
    val schedule: List<ComputedSpotSchedule>,
    val splits: List<SplitCheckIn>,
    val pendingSplitIds: Set<String>,
    val rejectedSplits: List<SplitCheckIn>,
    val raceStartEpochMillis: Long,
    val provisionalStart: Boolean,
    val crew: List<CrewMember>,
    val telemetry: LiveRaceTelemetry,
    val currentUserId: String,
    val myCrewEntry: CrewMember?,
    val suggestedSpots: List<SuggestedSpotOption> = emptyList(),
    val confirmedFinish: Int? = null,
    val decisionNowMillis: Long? = null
) {
    val isOrganizer: Boolean get() = plan.ownerId == currentUserId
    val isFinished: Boolean get() = plan.parsedRaceStatus() == RaceStatus.FINISHED
}

class RaceDayViewModel internal constructor(
    private val repository: MilepostRepository,
    private val splitQueue: PendingSplitQueue,
    private val scheduleSplitSync: () -> Unit,
    private val planId: String,
    private val currentUserId: String
) : ViewModel() {

    private val _previewElapsedSeconds = MutableStateFlow<Int?>(null)
    val previewElapsedSeconds: StateFlow<Int?> = _previewElapsedSeconds.asStateFlow()

    private val _selectedSpotId = MutableStateFlow<String?>(null)
    val selectedSpotId: StateFlow<String?> = _selectedSpotId.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    // This cache belongs to one plan and one serialized flow collector.
    private data class RouteKey(
        val preset: String, val points: List<RoutePoint>, val distance: Double, val miles: Boolean
    )
    private data class RankingKey(
        val route: RouteKey, val spots: List<ViewingSpot>, val skipped: Set<String>,
        val start: Long, val pace: Int, val mode: TravelMode, val traffic: TrafficLevel,
        val buffer: Int, val latest: SplitCheckIn?
    )
    private var lastRanking: RankingKey? = null
    private var candidates: List<CandidateSpot> = emptyList()
    private var suggestions: List<SuggestedSpotOption> = emptyList()

    private fun rankIfChanged(key: RankingKey): List<SuggestedSpotOption> {
        if (key == lastRanking) return suggestions
        if (key.route != lastRanking?.route) {
            candidates = with(key.route) {
                SuggestedSpotRanker.courseCandidatesForPlan(preset, points, distance, miles)
            }
        }
        suggestions = with(key) {
            SuggestedSpotRanker.rankSuggestions(
                candidates, spots, skipped, start, pace, mode, traffic, buffer, latest
            )
        }
        lastRanking = key
        return suggestions
    }

    private val clockTicker = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000L)
        }
    }

    val uiState: StateFlow<UiState<RaceDayBundle>> = combine(
        repository.observePlan(planId),
        repository.observeSpots(planId),
        combine(repository.observeSplits(planId), splitQueue.splits) { shared, local ->
            shared to local.filter { it.planId == planId && it.userId == currentUserId }
        },
        repository.observeCrew(planId),
        combine(clockTicker, _previewElapsedSeconds) { now, preview -> now to preview }
    ) { plan, spots, (sharedSplits, localSplits), crew, (nowMillis, previewSec) ->
        if (plan == null) {
            UiState.Error("This cheer plan is no longer available.")
        } else {
            val routePoints = plan.resolvedRoutePoints()
            val status = plan.parsedRaceStatus()
            val sharedIds = sharedSplits.mapTo(mutableSetOf()) { it.id }
            if (status != RaceStatus.PLANNED) {
                val confirmed = localSplits.filter { it.state == SplitSyncState.SENT && it.id in sharedIds }
                if (confirmed.isNotEmpty()) splitQueue.remove(confirmed.mapTo(mutableSetOf()) { it.id })
            }
            val observations = localSplits.filter { it.state != SplitSyncState.REJECTED }
            val unsynced = observations.filterNot { it.id in sharedIds }
            val splits = mergeRaceSplits(sharedSplits, unsynced.map(PendingSplit::toSplit))
            val firstLocal = observations.minByOrNull { it.observedAtEpochMillis }
                ?.takeIf { status == RaceStatus.PLANNED }
            val start = firstLocal?.let {
                (it.observedAtEpochMillis - it.elapsedSeconds * 1000L).coerceAtLeast(1L)
            } ?: plan.waveStartEpochMillis
            val projectionPlan = if (firstLocal != null) plan.copy(waveStartEpochMillis = start) else plan
            val confirmedFinish = if (status == RaceStatus.FINISHED) {
                RaceTiming.finishedSeconds(plan.totalDistanceKm, sharedSplits.map { it.distanceKm to it.elapsedSeconds })
            } else null
            val liveElapsed = when (status) {
                RaceStatus.LIVE -> ((nowMillis - start) / 1000L).toInt().coerceAtLeast(0)
                RaceStatus.FINISHED -> confirmedFinish ?: 0
                RaceStatus.PLANNED -> if (firstLocal == null) 0 else ((nowMillis - start) / 1000L).toInt().coerceAtLeast(0)
            }
            val effectiveElapsed = previewSec ?: liveElapsed
            val myCrewEntry = crew.firstOrNull { it.id == currentUserId }
            val mySkippedIds = myCrewEntry?.skippedSpotIds?.toSet().orEmpty()
            val schedule = PaceProjectionEngine.computeSchedule(
                plan = projectionPlan,
                spots = spots,
                splits = splits,
                effectiveElapsedSeconds = effectiveElapsed,
                skippedSpotIds = mySkippedIds,
                crew = crew
            )
            val telemetry = PaceProjectionEngine.computeTelemetry(
                plan = projectionPlan,
                schedule = schedule,
                splits = splits,
                routePoints = routePoints,
                effectiveElapsedSeconds = effectiveElapsed,
                previewModeActive = previewSec != null
            )
            val suggestedSpots = rankIfChanged(
                RankingKey(
                    RouteKey(plan.presetCourseId, routePoints, plan.totalDistanceKm, plan.useMiles),
                    spots, mySkippedIds, start, telemetry.projectedPaceSecPerKm, plan.parsedTravelMode(),
                    plan.parsedTrafficLevel(), plan.arrivalBufferMinutes, splits.maxByOrNull { it.distanceKm }
                )
            )
            UiState.Success(
                RaceDayBundle(
                    plan = plan,
                    routePoints = routePoints,
                    schedule = schedule,
                    splits = splits,
                    pendingSplitIds = unsynced.mapTo(mutableSetOf()) { it.id },
                    rejectedSplits = localSplits.filter { it.state == SplitSyncState.REJECTED }.map(PendingSplit::toSplit),
                    raceStartEpochMillis = start,
                    provisionalStart = firstLocal != null,
                    crew = crew,
                    telemetry = telemetry,
                    currentUserId = currentUserId,
                    myCrewEntry = myCrewEntry,
                    suggestedSpots = suggestedSpots,
                    confirmedFinish = confirmedFinish,
                    decisionNowMillis = when {
                        previewSec != null -> start + effectiveElapsed * 1000L
                        status == RaceStatus.LIVE || firstLocal != null -> nowMillis
                        else -> null
                    }
                )
            )
        }
    }
        .catch { error ->
            val root = unwrapFirestoreError(error) ?: throw error
            emit(UiState.Error(root.message ?: "Failed to sync live race plan."))
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    fun selectSpot(spotId: String?) {
        _selectedSpotId.value = spotId
    }

    private val rehearsing get() = _previewElapsedSeconds.value != null

    fun setPreviewElapsedSeconds(seconds: Int?) {
        if (seconds != null && _isBusy.value) return
        _previewElapsedSeconds.value = seconds
    }

    fun startRaceNow() {
        if (rehearsing) return
        viewModelScope.launch {
            _isBusy.value = true
            _previewElapsedSeconds.value = null
            val res = repository.updateRaceStatus(
                planId = planId,
                newStatus = RaceStatus.LIVE,
                waveStartEpochMillis = System.currentTimeMillis()
            )
            _isBusy.value = false
            res.fold(
                onSuccess = { _snackbarMessage.value = "Race clock started! Crew ETAs are now live." },
                onFailure = { _snackbarMessage.value = it.message ?: "Could not start race clock." }
            )
        }
    }

    fun markRaceFinished() {
        if (rehearsing) return
        viewModelScope.launch {
            _isBusy.value = true
            _previewElapsedSeconds.value = null
            val res = repository.updateRaceStatus(planId = planId, newStatus = RaceStatus.FINISHED)
            _isBusy.value = false
            res.fold(
                onSuccess = { _snackbarMessage.value = "Race marked finished! Congrats to your runner!" },
                onFailure = { _snackbarMessage.value = it.message ?: "Could not finish race." }
            )
        }
    }

    fun reopenRace() {
        if (rehearsing || _isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            _previewElapsedSeconds.value = null
            val res = repository.updateRaceStatus(planId = planId, newStatus = RaceStatus.LIVE)
            _isBusy.value = false
            res.fold(
                onSuccess = { _snackbarMessage.value = "Race reopened! Live clock and edits resumed." },
                onFailure = { _snackbarMessage.value = it.message ?: "Could not reopen race." }
            )
        }
    }

    fun correctInferredStart(expectedStart: Long, correctedStart: Long) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || current.isFinished || !current.isOrganizer) return
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.correctInferredStart(planId, expectedStart, correctedStart)
            _isBusy.value = false
            _snackbarMessage.value = result.fold(
                onSuccess = { "Race clock corrected. Existing split records are unchanged." },
                onFailure = { it.message ?: "Could not correct the race clock." }
            )
        }
    }

    fun updatePlanDetails(
        raceName: String,
        runnerName: String,
        runnerBib: String,
        waveStartEpochMillis: Long?,
        targetPaceSecPerKm: Int,
        useMiles: Boolean
    ) {
        if (rehearsing) return
        val current = (uiState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.updatePlanDetails(
                planId = planId,
                isOrganizer = current.isOrganizer,
                raceName = raceName,
                runnerName = runnerName,
                runnerBib = runnerBib,
                waveStartEpochMillis = waveStartEpochMillis,
                targetPaceSecPerKm = targetPaceSecPerKm,
                useMiles = useMiles
            )
            _isBusy.value = false
            res.fold(
                onSuccess = {
                    _snackbarMessage.value = if (current.isOrganizer) {
                        "Plan details saved! All viewing spot ETAs updated."
                    } else {
                        "Wave start time updated for the crew!"
                    }
                },
                onFailure = {
                    _snackbarMessage.value = it.message ?: "Could not save plan details."
                }
            )
        }
    }

    fun reoptimizeItinerary(
        travelMode: TravelMode,
        trafficLevel: TrafficLevel,
        arrivalBufferMinutes: Int
    ) {
        if (rehearsing) return
        val current = (uiState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val updateRes = repository.updatePlanTransitAndTraffic(
                planId = planId,
                travelMode = travelMode,
                trafficLevel = trafficLevel,
                arrivalBufferMinutes = arrivalBufferMinutes
            )
            if (updateRes.isFailure) {
                _isBusy.value = false
                _snackbarMessage.value = updateRes.exceptionOrNull()?.message ?: "Could not update transit profile."
                return@launch
            }

            val candidates = if (current.plan.parsedCourseSource() == CourseSource.PRESET) {
                PresetMarathonCourses.findById(current.plan.presetCourseId)?.candidateSpots
                    ?: buildFallbackCandidates(current.routePoints)
            } else {
                buildFallbackCandidates(current.routePoints)
            }

            val effectivePace = current.telemetry.projectedPaceSecPerKm
            val optimized = ViewingSpotOptimizer.optimizeSpots(
                candidates = candidates,
                targetPaceSecPerKm = effectivePace,
                travelMode = travelMode,
                trafficLevel = trafficLevel,
                arrivalBufferMinutes = arrivalBufferMinutes,
                maxSpots = 5,
                routePoints = current.routePoints
            )
            if (optimized.isEmpty()) {
                _isBusy.value = false
                _snackbarMessage.value = "Transit and crowd settings updated. No new cheer stations were found."
                return@launch
            }
            val existingSpots = current.schedule.map { it.spot }
            val replaceRes = repository.saveItineraryStops(
                planId = planId,
                orderedSpots = ViewingSpotOptimizer.mergeOptimizedCheerStops(existingSpots, optimized),
                replaceSpotIds = existingSpots.filter { it.isCheerStop() }.map { it.id }
            )
            _isBusy.value = false
            replaceRes.fold(
                onSuccess = {
                    _snackbarMessage.value = "Re-optimized ${optimized.size} spots for ${trafficLevel.label.lowercase()} traffic."
                },
                onFailure = {
                    _snackbarMessage.value = it.message ?: "Could not save optimized viewing spots."
                }
            )
        }
    }

    private fun autoInsertIndexForDistance(
        schedule: List<ComputedSpotSchedule>,
        distanceKm: Double
    ): Int {
        val idx = schedule.indexOfFirst { it.spot.distanceKm > distanceKm }
        return if (idx >= 0) idx else schedule.size
    }

    fun addCustomSpot(
        name: String,
        distanceKm: Double,
        crowdNote: String,
        transitTip: String,
        insertIndex: Int? = null
    ) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val safeKm = distanceKm.coerceIn(0.2, current.plan.totalDistanceKm)
                val pt = ViewingSpotOptimizer.interpolatePointAtKm(current.routePoints, safeKm)
                val existingOrdered = current.schedule.map { it.spot }
                val targetIndex = (insertIndex ?: autoInsertIndexForDistance(current.schedule, safeKm))
                    .coerceIn(0, existingOrdered.size.coerceAtMost(50))
                val newSpot = ViewingSpot(
                    orderIndex = targetIndex,
                    name = name.trim().ifBlank { "Milepost Spot" },
                    distanceKm = safeKm,
                    latitude = pt.lat,
                    longitude = pt.lng,
                    crowdNote = crowdNote.trim().ifBlank { "Custom cheer spot added by crew." },
                    transitTip = transitTip.trim().ifBlank { "Tap Navigate in Maps for live routing." },
                    locked = true,
                    transitMinutes = 0,
                    congestionMinutes = 0
                )
                val res = repository.insertSpotAt(planId, newSpot, existingOrdered, targetIndex)
                res.fold(
                    onSuccess = { _snackbarMessage.value = "Added ${newSpot.name} at stop #${targetIndex + 1}." },
                    onFailure = { _snackbarMessage.value = it.message ?: "Could not add viewing spot." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun addAddressSpot(
        name: String,
        address: String,
        distanceKm: Double,
        latitude: Double,
        longitude: Double,
        spotType: SpotType,
        crowdNote: String,
        transitTip: String,
        insertIndex: Int? = null
    ) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val safeKm = distanceKm.coerceIn(0.05, current.plan.totalDistanceKm.coerceAtLeast(1.0))
                val cleanName = name.trim().take(80).ifBlank {
                    address.substringBefore(",").trim().take(80).ifBlank {
                        if (spotType == SpotType.PARKING) "Parking Pin" else "Cheer Stop"
                    }
                }
                val defaultTip = if (spotType == SpotType.PARKING) {
                    "Tap Drive for turn-by-turn directions to this parking spot."
                } else {
                    "Tap Maps for live walking or transit directions."
                }
                val existingOrdered = current.schedule.map { it.spot }
                val targetIndex = (insertIndex ?: autoInsertIndexForDistance(current.schedule, safeKm))
                    .coerceIn(0, existingOrdered.size.coerceAtMost(50))
                val newSpot = ViewingSpot(
                    orderIndex = targetIndex,
                    name = cleanName,
                    distanceKm = safeKm,
                    latitude = latitude.coerceIn(-90.0, 90.0),
                    longitude = longitude.coerceIn(-180.0, 180.0),
                    crowdNote = crowdNote.trim().take(200),
                    transitTip = transitTip.trim().take(200).ifBlank { defaultTip },
                    locked = true,
                    transitMinutes = 0,
                    congestionMinutes = 0,
                    spotType = spotType.name,
                    address = address.trim().take(160)
                )
                val res = repository.insertSpotAt(planId, newSpot, existingOrdered, targetIndex)
                _snackbarMessage.value = res.fold(
                    onSuccess = {
                        if (spotType == SpotType.PARKING) {
                            "Added $cleanName parking pin at stop #${targetIndex + 1}."
                        } else {
                            "Added $cleanName at stop #${targetIndex + 1}."
                        }
                    },
                    onFailure = { it.message ?: "Could not add stop." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun moveSpot(spotId: String, delta: Int) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || current.isFinished) return
        val ordered = current.schedule.map { it.spot }.toMutableList()
        val fromIdx = ordered.indexOfFirst { it.id == spotId }
        val toIdx = fromIdx + delta
        if (fromIdx < 0 || toIdx !in ordered.indices) return
        val moved = ordered.removeAt(fromIdx)
        ordered.add(toIdx, moved)

        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.reorderSpots(planId, ordered)
                if (res.isFailure) {
                    _snackbarMessage.value = res.exceptionOrNull()?.message ?: "Could not reorder stops."
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun resetOrderByCourseMile() {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || current.isFinished) return
        val sortedByMile = current.schedule
            .map { it.spot }
            .sortedWith(compareBy<ViewingSpot> { it.distanceKm }.thenBy { it.orderIndex })
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.reorderSpots(planId, sortedByMile)
                _snackbarMessage.value = res.fold(
                    onSuccess = { "Itinerary sorted by course mile." },
                    onFailure = { it.message ?: "Could not reset stop order." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun refreshAddressPinLocations(context: Context) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || current.isFinished) return
        val syncableItems = current.schedule.filter { !it.isBreakStop }
        if (syncableItems.isEmpty()) {
            _snackbarMessage.value = "No stops to re-sync."
            return
        }

        _isBusy.value = true
        viewModelScope.launch {
            try {
                val appContext = context.applicationContext
                val addressRegex = Regex("^\\d+[a-zA-Z]?\\s+")
                val needsGeocode = syncableItems.any { item ->
                    item.spot.address.isNotBlank() || addressRegex.containsMatchIn(item.spot.name.trim())
                }
                val regionHint = if (needsGeocode) {
                    AddressGeocoder.resolveCourseRegionHint(
                        context = appContext,
                        presetCourseId = current.plan.presetCourseId,
                        routePoints = current.routePoints
                    )
                } else {
                    ""
                }
                val maxKm = current.plan.totalDistanceKm.coerceAtLeast(1.0)
                val updates = mutableListOf<MilepostRepository.SpotLocationUpdate>()

                for (item in syncableItems) {
                    val spot = item.spot
                    val hasLeadingHouseNum = addressRegex.containsMatchIn(spot.name.trim())
                    val isAddressStop = spot.address.isNotBlank() || hasLeadingHouseNum

                    if (isAddressStop) {
                        val query = if (hasLeadingHouseNum) spot.name.trim() else spot.address.trim()
                        val res = AddressGeocoder.geocodeSingle(
                            context = appContext,
                            rawInput = query,
                            routePoints = current.routePoints,
                            regionHint = regionHint,
                            bypassCache = true
                        )
                        res.fold(
                            onSuccess = { match ->
                                if (!match.isFarFromCourse) {
                                    updates.add(
                                        MilepostRepository.SpotLocationUpdate(
                                            spotId = spot.id,
                                            latitude = match.latitude,
                                            longitude = match.longitude,
                                            distanceKm = match.snappedDistanceKm.coerceIn(0.05, maxKm),
                                            address = match.displayAddress
                                        )
                                    )
                                }
                            },
                            onFailure = {
                                // Offline/geocoder fallback: preserve exact coordinates and re-snap course mile
                                val snap = AddressImportEngine.snapPointToRoute(
                                    lat = spot.latitude,
                                    lng = spot.longitude,
                                    routePoints = current.routePoints
                                )
                                if (!snap.isFarFromCourse) {
                                    updates.add(
                                        MilepostRepository.SpotLocationUpdate(
                                            spotId = spot.id,
                                            latitude = spot.latitude,
                                            longitude = spot.longitude,
                                            distanceKm = snap.snappedDistanceKm.coerceIn(0.05, maxKm),
                                            address = spot.address
                                        )
                                    )
                                }
                            }
                        )
                    } else if (item.isParkingStop) {
                        // Keep exact parking pin coordinates; re-snap ETA course mile
                        val snap = AddressImportEngine.snapPointToRoute(
                            lat = spot.latitude,
                            lng = spot.longitude,
                            routePoints = current.routePoints
                        )
                        if (!snap.isFarFromCourse) {
                            updates.add(
                                MilepostRepository.SpotLocationUpdate(
                                    spotId = spot.id,
                                    latitude = spot.latitude,
                                    longitude = spot.longitude,
                                    distanceKm = snap.snappedDistanceKm.coerceIn(0.05, maxKm),
                                    address = spot.address
                                )
                            )
                        }
                    } else if (current.routePoints.size >= 2) {
                        // Course-mile cheer stop (e.g. "Mile 2.8"): re-pin onto updated route geometry
                        val safeKm = spot.distanceKm.coerceIn(0.05, maxKm)
                        val pt = ViewingSpotOptimizer.interpolatePointAtKm(current.routePoints, safeKm)
                        updates.add(
                            MilepostRepository.SpotLocationUpdate(
                                spotId = spot.id,
                                latitude = pt.lat,
                                longitude = pt.lng,
                                distanceKm = safeKm,
                                address = ""
                            )
                        )
                    }
                }

                if (updates.isEmpty()) {
                    _snackbarMessage.value = "Could not refresh pin locations right now. Check connection."
                } else {
                    val saveRes = repository.updateSpotLocationsBatch(planId, updates)
                    _snackbarMessage.value = saveRes.fold(
                        onSuccess = {
                            "Re-synced ${updates.size} stop pin${if (updates.size == 1) "" else "s"} to the updated course streets."
                        },
                        onFailure = { it.message ?: "Could not save refreshed pin locations." }
                    )
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun replaceCourseWithImportedRoute(parsedCourse: ParsedGpxCourse) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || current.isFinished || !current.isOrganizer) return
        if (parsedCourse.routePoints.size < 2) {
            _snackbarMessage.value = "Imported route must contain at least 2 points."
            return
        }

        _isBusy.value = true
        viewModelScope.launch {
            try {
                val newRoute = parsedCourse.routePoints
                val maxKm = parsedCourse.totalDistanceKm.coerceAtLeast(1.0)
                val addressRegex = Regex("^\\d+[a-zA-Z]?\\s+")
                val updates = mutableListOf<MilepostRepository.SpotLocationUpdate>()

                for (item in current.schedule) {
                    if (item.isBreakStop) continue
                    val spot = item.spot
                    val isAddressOrParking = item.isParkingStop ||
                        spot.address.isNotBlank() ||
                        addressRegex.containsMatchIn(spot.name.trim())

                    if (isAddressOrParking) {
                        val snap = AddressImportEngine.snapPointToRoute(
                            lat = spot.latitude,
                            lng = spot.longitude,
                            routePoints = newRoute
                        )
                        if (!snap.isFarFromCourse) {
                            updates.add(
                                MilepostRepository.SpotLocationUpdate(
                                    spotId = spot.id,
                                    latitude = spot.latitude,
                                    longitude = spot.longitude,
                                    distanceKm = snap.snappedDistanceKm.coerceIn(0.05, maxKm),
                                    address = spot.address
                                )
                            )
                        }
                    } else {
                        val safeKm = spot.distanceKm.coerceIn(0.05, maxKm)
                        val pt = ViewingSpotOptimizer.interpolatePointAtKm(newRoute, safeKm)
                        updates.add(
                            MilepostRepository.SpotLocationUpdate(
                                spotId = spot.id,
                                latitude = pt.lat,
                                longitude = pt.lng,
                                distanceKm = safeKm,
                                address = ""
                            )
                        )
                    }
                }

                val routeRes = repository.updatePlanCourseRoute(
                    planId = planId,
                    routePoints = newRoute,
                    totalDistanceKm = parsedCourse.totalDistanceKm,
                    spotUpdates = updates
                )
                if (routeRes.isFailure) {
                    _snackbarMessage.value = routeRes.exceptionOrNull()?.message
                        ?: "Could not save the imported route and its stop pins."
                    return@launch
                }

                _snackbarMessage.value = if (updates.isNotEmpty()) {
                    "Loaded official route (${newRoute.size} pts) and re-synced ${updates.size} stop pin${if (updates.size == 1) "" else "s"}!"
                } else {
                    "Loaded official route (${newRoute.size} pts)!"
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun importBulkStops(
        items: List<BulkAddressPreviewItem>,
        replaceExistingCheerAndParking: Boolean
    ) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value) return
        val ready = items.filter { it.selected && it.isResolved }
        if (ready.isEmpty()) {
            _snackbarMessage.value = "Select at least one located stop to import."
            return
        }

        val maxKm = current.plan.totalDistanceKm.coerceAtLeast(1.0)
        val existingKept = if (replaceExistingCheerAndParking) {
            current.schedule.filter { it.isBreakStop }.map { it.spot }
        } else {
            current.schedule.map { it.spot }
        }
        val builtSpots = ready.map { item ->
            val rawKm = (item.snappedDistanceKm ?: 0.5).coerceIn(0.05, maxKm)
            val offMeters = item.offCourseMeters ?: 0.0
            val offRouteTip = if (offMeters >= 120.0) {
                val distLabel = com.example.domain.RaceFormatters.formatDistanceValue(offMeters / 1000.0, current.plan.useMiles)
                if (item.spotType == SpotType.PARKING) {
                    "~$distLabel from course · Tap Drive for parking directions."
                } else {
                    "~$distLabel off course · Tap Maps for walking directions."
                }
            } else if (item.spotType == SpotType.PARKING) {
                "Tap Drive for turn-by-turn parking directions."
            } else {
                "Tap Maps for live directions."
            }
            ViewingSpot(
                name = item.name.trim().take(80).ifBlank { item.queryAddress.take(80) },
                distanceKm = rawKm,
                latitude = (item.latitude ?: 0.0).coerceIn(-90.0, 90.0),
                longitude = (item.longitude ?: 0.0).coerceIn(-180.0, 180.0),
                crowdNote = item.note.trim().take(200),
                transitTip = offRouteTip.take(200),
                locked = true,
                transitMinutes = 0,
                congestionMinutes = 0,
                spotType = item.spotType.name,
                address = item.address.trim().take(160)
            )
        }

        val replaceIds = if (replaceExistingCheerAndParking) {
            current.schedule.filterNot { it.isBreakStop }.map { it.spot.id }
        } else {
            emptyList()
        }

        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.saveItineraryStops(
                    planId = planId,
                    orderedSpots = existingKept + builtSpots,
                    replaceSpotIds = replaceIds
                )
                val cheerAdded = builtSpots.count { it.isCheerStop() }
                val parkingAdded = builtSpots.count { it.isParkingStop() }
                _snackbarMessage.value = res.fold(
                    onSuccess = {
                        when {
                            cheerAdded > 0 && parkingAdded > 0 ->
                                "Imported $cheerAdded cheer spot${if (cheerAdded == 1) "" else "s"} & $parkingAdded parking pin${if (parkingAdded == 1) "" else "s"}!"
                            parkingAdded > 0 ->
                                "Imported $parkingAdded parking pin${if (parkingAdded == 1) "" else "s"}!"
                            else ->
                                "Imported $cheerAdded cheer spot${if (cheerAdded == 1) "" else "s"}!"
                        }
                    },
                    onFailure = { it.message ?: "Could not import stops." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun addSuggestedSpot(candidate: CandidateSpot) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val safeKm = candidate.distanceKm.coerceIn(0.1, current.plan.totalDistanceKm)
                val existingOrdered = current.schedule.map { it.spot }
                val targetIndex = autoInsertIndexForDistance(current.schedule, safeKm)
                    .coerceIn(0, existingOrdered.size.coerceAtMost(50))
                val newSpot = ViewingSpot(
                    orderIndex = targetIndex,
                    name = candidate.name,
                    distanceKm = safeKm,
                    latitude = candidate.latitude,
                    longitude = candidate.longitude,
                    crowdNote = candidate.crowdNote,
                    transitTip = candidate.transitTip,
                    locked = true,
                    transitMinutes = 0,
                    congestionMinutes = 0,
                    spotType = SpotType.CHEER.name,
                    address = candidate.address
                )
                val res = repository.insertSpotAt(planId, newSpot, existingOrdered, targetIndex)
                _snackbarMessage.value = res.fold(
                    onSuccess = { "Added ${candidate.name} to your cheer plan." },
                    onFailure = { it.message ?: "Could not add suggested spot." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun addBreakStop(
        name: String,
        category: BreakCategory,
        afterSpotId: String?,
        latitude: Double?,
        longitude: Double?,
        plannedStayMinutes: Int,
        plannedStartEpochMillis: Long,
        note: String
    ) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value) return
        val cheerSpots = current.schedule
            .filter { it.spot.isCheerStop() }
            .map { it.spot }

        val afterIndex = if (afterSpotId.isNullOrBlank()) -1 else cheerSpots.indexOfFirst { it.id == afterSpotId }
        val prevCheer = cheerSpots.getOrNull(afterIndex)
        val nextCheer = cheerSpots.getOrNull(afterIndex + 1)

        val anchorKm = when {
            prevCheer == null && nextCheer != null ->
                (nextCheer.distanceKm * 0.5).coerceIn(0.1, (nextCheer.distanceKm - 0.05).coerceAtLeast(0.1))
            prevCheer != null && nextCheer != null -> {
                val gap = (nextCheer.distanceKm - prevCheer.distanceKm).coerceAtLeast(0.05)
                (prevCheer.distanceKm + (gap * 0.35).coerceIn(0.05, 0.5))
                    .coerceAtMost((nextCheer.distanceKm - 0.05).coerceAtLeast(prevCheer.distanceKm))
            }
            prevCheer != null && nextCheer == null ->
                (prevCheer.distanceKm + 0.15).coerceAtMost(99.9)
            else -> (current.plan.totalDistanceKm * 0.5).coerceIn(0.5, 99.5)
        }

        val defaultPoint = when {
            prevCheer != null && nextCheer != null -> RoutePoint(
                lat = (prevCheer.latitude + nextCheer.latitude) / 2.0,
                lng = (prevCheer.longitude + nextCheer.longitude) / 2.0,
                km = anchorKm
            )
            prevCheer != null -> RoutePoint(prevCheer.latitude, prevCheer.longitude, anchorKm)
            else -> ViewingSpotOptimizer.interpolatePointAtKm(current.routePoints, anchorKm)
        }

        val resolvedLat = latitude ?: defaultPoint.lat
        val resolvedLng = longitude ?: defaultPoint.lng
        val existingOrdered = current.schedule.map { it.spot }
        val targetIndex = if (afterSpotId.isNullOrBlank()) {
            0
        } else {
            val schedIdx = existingOrdered.indexOfFirst { it.id == afterSpotId }
            if (schedIdx >= 0) schedIdx + 1 else existingOrdered.size
        }.coerceIn(0, existingOrdered.size.coerceAtMost(50))

        val breakSpot = ViewingSpot(
            orderIndex = targetIndex,
            name = name.trim().take(80).ifBlank { category.label },
            distanceKm = anchorKm.coerceIn(0.0, 100.0),
            latitude = resolvedLat.coerceIn(-90.0, 90.0),
            longitude = resolvedLng.coerceIn(-180.0, 180.0),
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

        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.insertSpotAt(
                    planId = planId,
                    spot = breakSpot,
                    existingOrderedSpots = existingOrdered,
                    insertIndex = targetIndex
                )
                _snackbarMessage.value = res.fold(
                    onSuccess = { "Added ${breakSpot.name} break at stop #${targetIndex + 1}." },
                    onFailure = { it.message ?: "Could not add break stop." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun updateBreakStartTime(spotId: String, plannedStartEpochMillis: Long) {
        if (rehearsing || _isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.updateBreakStartTime(
                    planId = planId,
                    spotId = spotId,
                    plannedStartEpochMillis = plannedStartEpochMillis
                )
                _snackbarMessage.value = res.fold(
                    onSuccess = { "Break meetup time updated for the crew." },
                    onFailure = { it.message ?: "Could not update break time." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun toggleSkipSpot(spotId: String) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || current.isFinished || _isBusy.value) return
        val currentlySkipped = current.myCrewEntry?.isSkipping(spotId) == true
        val skip = !currentlySkipped
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.toggleSkipSpot(
                    planId = planId,
                    spotId = spotId,
                    skip = skip,
                    isOrganizer = current.isOrganizer
                )
                _snackbarMessage.value = res.fold(
                    onSuccess = { skippedNow ->
                        if (skippedNow) {
                            "Spot skipped — your personal route updated."
                        } else {
                            "Rejoined stop — your route recalculated."
                        }
                    },
                    onFailure = { it.message ?: "Could not update spot skip status." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun removeSpot(spotId: String) {
        if (rehearsing) return
        viewModelScope.launch {
            val res = repository.deleteSpot(planId, spotId)
            res.fold(
                onSuccess = {
                    if (_selectedSpotId.value == spotId) _selectedSpotId.value = null
                    _snackbarMessage.value = "Removed viewing spot from itinerary."
                },
                onFailure = { _snackbarMessage.value = it.message ?: "Could not remove viewing spot." }
            )
        }
    }

    fun logSplit(distanceKm: Double, elapsedSeconds: Int, note: String) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        val start = current.raceStartEpochMillis.takeIf {
            current.plan.parsedRaceStatus() == RaceStatus.LIVE || current.provisionalStart
        }
        val observed = RaceTiming.manualObservationMillis(start, elapsedSeconds, System.currentTimeMillis())
        queueSplit(distanceKm, elapsedSeconds, note, observed)
    }

    fun logRunnerPassedSpot(spot: ViewingSpot) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        val now = System.currentTimeMillis()
        val distance = spot.distanceKm.coerceAtLeast(0.1)
        val elapsed = if (current.plan.parsedRaceStatus() == RaceStatus.LIVE || current.provisionalStart) {
            ((now - current.raceStartEpochMillis) / 1000L).coerceIn(1L, 43200L).toInt()
        } else {
            (distance * current.plan.targetPaceSecPerKm).roundToInt()
        }
        queueSplit(distance, elapsed, "Spotted passing ${spot.name}", now)
    }

    private fun queueSplit(distanceKm: Double, elapsedSeconds: Int, note: String, observedAt: Long) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || current.isFinished) return
        if (distanceKm !in 0.1..100.0) {
            _snackbarMessage.value = "Split distance must be between 0.1 and 100 km."
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                splitQueue.add(PendingSplit(
                    id = UUID.randomUUID().toString(),
                    userId = currentUserId,
                    planId = planId,
                    distanceKm = distanceKm,
                    elapsedSeconds = elapsedSeconds.coerceIn(1, 43200),
                    note = note.trim().take(160),
                    observedAtEpochMillis = observedAt
                ))
                _previewElapsedSeconds.value = null
                _snackbarMessage.value = "Split saved on this phone. ETAs updated."
                scheduleSplitSync()
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalStateException) {
                _snackbarMessage.value = "Could not save or schedule this split."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun dismissRejectedSplit(splitId: String) {
        if (rehearsing) return
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (current.rejectedSplits.none { it.id == splitId }) return
        viewModelScope.launch { splitQueue.remove(setOf(splitId)) }
    }

    fun deleteSplit(splitId: String) {
        if (rehearsing) return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.deleteSplitCheckIn(planId, splitId)
            _isBusy.value = false
            res.fold(
                onSuccess = { _snackbarMessage.value = "Split removed. Downstream ETAs updated." },
                onFailure = { _snackbarMessage.value = it.message ?: "Could not delete split." }
            )
        }
    }

    fun managePlanPreview(publish: Boolean, onResult: (String?) -> Unit) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || _isBusy.value || !current.isOrganizer || (publish && current.isFinished)) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                repository.managePlanPreview(planId, publish).fold(
                    onSuccess = { token ->
                        onResult(token?.let { "https://milepost.web.app/#preview=" + it })
                        _snackbarMessage.value = if (publish) "Preview ready for seven days." else "Preview access turned off."
                    },
                    onFailure = { _snackbarMessage.value = "Could not update the preview. Check your connection and try again." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun rotateCrewCode() = manageCrew("Crew code replaced.", "Could not replace the crew code.") {
        repository.rotateCrewCode(planId)
    }

    fun removeCrewMember(memberUid: String) = manageCrew("Crew member removed.", "Could not remove the crew member.") {
        repository.removeCrewMember(planId, memberUid)
    }

    private fun manageCrew(successMessage: String, errorMessage: String, operation: suspend () -> Result<Unit>) {
        if (rehearsing) return
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (!current.isOrganizer || _isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val result = operation()
                _snackbarMessage.value = result.fold(
                    onSuccess = { successMessage },
                    onFailure = { it.message ?: errorMessage }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun checkInToSpot(spotId: String, spotName: String, status: CrewStatus, note: String) {
        if (rehearsing) return
        val current = (uiState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            saveCrewStatus(spotId, spotName, status, note, current.isOrganizer)
        }
    }

    fun toggleItineraryCheckIn(spotId: String, spotName: String, undo: Boolean) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (rehearsing || current.isFinished || _isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                if (undo) {
                    _snackbarMessage.value = repository.undoSpotCheckIn(planId, spotId).fold(
                        onSuccess = { undone ->
                            if (undone) "Check-in undone." else "Your check-in has already changed."
                        },
                        onFailure = { it.message ?: "Could not undo your check-in." }
                    )
                } else {
                    saveCrewStatus(spotId, spotName, CrewStatus.AT_SPOT, "Ready at $spotName!", current.isOrganizer)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    private suspend fun saveCrewStatus(
        spotId: String,
        spotName: String,
        status: CrewStatus,
        note: String,
        isOrganizer: Boolean
    ) {
        _snackbarMessage.value = repository.updateMyCrewStatus(planId, spotId, status, note, isOrganizer).fold(
            onSuccess = {
                val label = if (spotName.isNotBlank()) " at $spotName" else ""
                "Status updated: ${status.label}$label"
            },
            onFailure = { it.message ?: "Could not update your status." }
        )
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    private fun buildFallbackCandidates(routePoints: List<RoutePoint>): List<CandidateSpot> {
        val totalKm = routePoints.lastOrNull()?.km ?: 42.195
        val fractions = listOf(0.14, 0.27, 0.40, 0.52, 0.65, 0.78, 0.89, 0.96)
        return fractions.mapIndexed { idx, frac ->
            val km = totalKm * frac
            val pt = ViewingSpotOptimizer.interpolatePointAtKm(routePoints, km)
            CandidateSpot(
                name = "Course Milepost ${idx + 1}",
                distanceKm = km,
                latitude = pt.lat,
                longitude = pt.lng,
                crowdNote = "Route sighting point along course.",
                transitTip = "Use Maps handoff for walking or transit directions.",
                priorityScore = 1.15
            )
        }
    }
}
