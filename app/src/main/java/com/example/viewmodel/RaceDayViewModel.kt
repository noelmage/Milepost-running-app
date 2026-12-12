package com.example.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BulkAddressPreviewItem
import com.example.data.MilepostRepository
import com.example.data.PendingSplit
import com.example.data.PendingSplitQueue
import com.example.data.SplitSyncState
import com.example.data.unwrapFirestoreError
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
import com.example.domain.PresetMarathonCourses
import com.example.domain.RaceStatus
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
    val suggestedSpots: List<SuggestedSpotOption> = emptyList()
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
            val liveElapsed = when (status) {
                RaceStatus.LIVE -> ((nowMillis - start) / 1000L).toInt().coerceAtLeast(0)
                RaceStatus.FINISHED -> splits.maxOfOrNull { it.elapsedSeconds }
                    ?: (plan.totalDistanceKm * plan.targetPaceSecPerKm).toInt()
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
            val courseCandidates = SuggestedSpotRanker.courseCandidatesForPlan(
                presetCourseId = plan.presetCourseId,
                routePoints = routePoints,
                totalDistanceKm = plan.totalDistanceKm,
                useMiles = plan.useMiles
            )
            val suggestedSpots = SuggestedSpotRanker.rankSuggestions(
                candidates = courseCandidates,
                existingSpots = spots,
                skippedSpotIds = mySkippedIds,
                waveStartEpochMillis = start,
                projectedPaceSecPerKm = telemetry.projectedPaceSecPerKm,
                travelMode = plan.parsedTravelMode(),
                trafficLevel = plan.parsedTrafficLevel(),
                arrivalBufferMinutes = plan.arrivalBufferMinutes,
                latestSplit = splits.maxByOrNull { it.distanceKm }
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
                    suggestedSpots = suggestedSpots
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

    fun setPreviewElapsedSeconds(seconds: Int?) {
        _previewElapsedSeconds.value = seconds
    }

    fun startRaceNow() {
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
        if (_isBusy.value) return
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

    fun updatePlanDetails(
        raceName: String,
        runnerName: String,
        runnerBib: String,
        waveStartEpochMillis: Long?,
        targetPaceSecPerKm: Int,
        useMiles: Boolean
    ) {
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
                maxSpots = 5
            )
            val replaceRes = repository.replaceSpots(
                planId = planId,
                existingSpotIds = current.schedule.filter { it.spot.isCheerStop() }.map { it.spot.id },
                newSpots = optimized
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

    fun addCustomSpot(name: String, distanceKm: Double, crowdNote: String, transitTip: String) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            val pt = ViewingSpotOptimizer.interpolatePointAtKm(current.routePoints, distanceKm)
            val newSpot = ViewingSpot(
                orderIndex = current.schedule.size,
                name = name.trim().ifBlank { "Milepost Spot" },
                distanceKm = distanceKm.coerceIn(0.2, current.plan.totalDistanceKm),
                latitude = pt.lat,
                longitude = pt.lng,
                crowdNote = crowdNote.trim().ifBlank { "Custom cheer spot added by crew." },
                transitTip = transitTip.trim().ifBlank { "Tap Navigate in Maps for live routing." },
                locked = true,
                transitMinutes = 0,
                congestionMinutes = 0
            )
            val res = repository.addSpot(planId, newSpot)
            res.fold(
                onSuccess = { _snackbarMessage.value = "Added ${newSpot.name} to the cheer plan." },
                onFailure = { _snackbarMessage.value = it.message ?: "Could not add viewing spot." }
            )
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
        transitTip: String
    ) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (_isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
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
                val newSpot = ViewingSpot(
                    orderIndex = current.schedule.size.coerceIn(0, 50),
                    name = cleanName,
                    distanceKm = distanceKm.coerceIn(0.05, current.plan.totalDistanceKm.coerceAtLeast(1.0)),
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
                val res = repository.addSpot(planId, newSpot)
                _snackbarMessage.value = res.fold(
                    onSuccess = {
                        if (spotType == SpotType.PARKING) {
                            "Added $cleanName parking pin to your itinerary."
                        } else {
                            "Added $cleanName to your cheer plan."
                        }
                    },
                    onFailure = { it.message ?: "Could not add stop." }
                )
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
        if (_isBusy.value) return
        val ready = items.filter { it.selected && it.isResolved }
        if (ready.isEmpty()) {
            _snackbarMessage.value = "Select at least one located stop to import."
            return
        }

        val maxKm = current.plan.totalDistanceKm.coerceAtLeast(1.0)
        val baseOrder = if (replaceExistingCheerAndParking) 0 else current.schedule.size
        val builtSpots = ready.mapIndexed { idx, item ->
            val rawKm = (item.snappedDistanceKm ?: 0.5).coerceIn(0.05, maxKm)
            // If a parking pin immediately precedes a cheer stop in the pasted list,
            // keep it ordered ahead of that cheer stop even if it snapped slightly past it.
            val nextCheer = ready.drop(idx + 1).firstOrNull { it.spotType == SpotType.CHEER }
            val adjustedKm = if (item.spotType == SpotType.PARKING && nextCheer?.snappedDistanceKm != null) {
                val nextKm = nextCheer.snappedDistanceKm.coerceIn(0.1, maxKm)
                if (rawKm >= nextKm) (nextKm - 0.03).coerceAtLeast(0.05) else rawKm
            } else {
                rawKm
            }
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
                orderIndex = (baseOrder + idx).coerceIn(0, 50),
                name = item.name.trim().take(80).ifBlank { item.queryAddress.take(80) },
                distanceKm = adjustedKm,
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
                val res = repository.addSpotsBatch(
                    planId = planId,
                    newSpots = builtSpots,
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
        if (_isBusy.value) return
        _isBusy.value = true
        viewModelScope.launch {
            try {
                val newSpot = ViewingSpot(
                    orderIndex = current.schedule.size,
                    name = candidate.name,
                    distanceKm = candidate.distanceKm.coerceIn(0.1, current.plan.totalDistanceKm),
                    latitude = candidate.latitude,
                    longitude = candidate.longitude,
                    crowdNote = candidate.crowdNote,
                    transitTip = candidate.transitTip,
                    locked = true,
                    transitMinutes = 0,
                    congestionMinutes = 0,
                    spotType = SpotType.CHEER.name
                )
                val res = repository.addSpot(planId, newSpot)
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
        if (_isBusy.value) return
        val cheerSpots = current.schedule
            .filter { it.spot.isCheerStop() }
            .map { it.spot }
            .sortedBy { it.distanceKm }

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

        _isBusy.value = true
        viewModelScope.launch {
            try {
                val res = repository.addBreakStop(
                    planId = planId,
                    name = name,
                    category = category,
                    anchorDistanceKm = anchorKm,
                    latitude = resolvedLat,
                    longitude = resolvedLng,
                    plannedStayMinutes = plannedStayMinutes,
                    plannedStartEpochMillis = plannedStartEpochMillis,
                    note = note,
                    orderIndex = current.schedule.size
                )
                _snackbarMessage.value = res.fold(
                    onSuccess = { "Added ${name.trim().ifBlank { category.label }} break to the itinerary." },
                    onFailure = { it.message ?: "Could not add break stop." }
                )
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun updateBreakStartTime(spotId: String, plannedStartEpochMillis: Long) {
        if (_isBusy.value) return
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
        if (_isBusy.value) return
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
        queueSplit(distanceKm, elapsedSeconds, note, System.currentTimeMillis())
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
        if (_isBusy.value || current.isFinished) return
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
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (current.rejectedSplits.none { it.id == splitId }) return
        viewModelScope.launch { splitQueue.remove(setOf(splitId)) }
    }

    fun deleteSplit(splitId: String) {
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

    fun rotateCrewCode() = manageCrew("Crew code replaced.", "Could not replace the crew code.") {
        repository.rotateCrewCode(planId)
    }

    fun removeCrewMember(memberUid: String) = manageCrew("Crew member removed.", "Could not remove the crew member.") {
        repository.removeCrewMember(planId, memberUid)
    }

    private fun manageCrew(successMessage: String, errorMessage: String, operation: suspend () -> Result<Unit>) {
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
        val current = (uiState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            saveCrewStatus(spotId, spotName, status, note, current.isOrganizer)
        }
    }

    fun toggleItineraryCheckIn(spotId: String, spotName: String, undo: Boolean) {
        val current = (uiState.value as? UiState.Success)?.data ?: return
        if (_isBusy.value) return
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
