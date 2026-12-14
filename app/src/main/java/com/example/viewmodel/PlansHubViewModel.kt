package com.example.viewmodel

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.MilepostRepository
import com.example.data.unwrapFirestoreError
import com.example.domain.CandidateSpot
import com.example.domain.CheerPlan
import com.example.domain.CourseSource
import com.example.domain.FinishTimePaceResult
import com.example.domain.GpxRouteParser
import com.example.domain.KM_PER_MILE
import com.example.domain.PaceGoalCalculator
import com.example.domain.ParsedGpxCourse
import com.example.domain.PresetMarathonCourses
import com.example.domain.RouteImportEngine
import com.example.domain.RoutePoint
import com.example.domain.SpotType
import com.example.domain.SuggestedSpotOption
import com.example.domain.SuggestedSpotRanker
import com.example.domain.TrafficLevel
import com.example.domain.TravelMode
import com.example.domain.UiState
import com.example.domain.ViewingSpot
import com.example.domain.ViewingSpotOptimizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt

data class PlanBuilderState(
    val courseSource: CourseSource = CourseSource.PRESET,
    val selectedPresetId: String = PresetMarathonCourses.rocketCity.id,
    val parsedGpx: ParsedGpxCourse? = null,
    val importedSourceLabel: String = "Imported Route",
    val gpxError: String? = null,
    val isParsingGpx: Boolean = false,
    val raceName: String = PresetMarathonCourses.rocketCity.name,
    val runnerName: String = "",
    val runnerBib: String = "",
    val raceDateUtcMillis: Long? = null,
    val waveHour: Int = 9,
    val waveMinute: Int = 0,
    val useFinishTimeInput: Boolean = false,
    val expectedFinishHour: Int = 12,
    val expectedFinishMinute: Int = 38,
    val finishTimeCrossesMidnight: Boolean = false,
    val finishTimeError: String? = null,
    val targetPaceSecPerKm: Int = 310, // ~8:19 /mi (3:38 marathon)
    val travelMode: TravelMode = TravelMode.TRANSIT_WALK,
    val trafficLevel: TrafficLevel = TrafficLevel.MODERATE,
    val arrivalBufferMinutes: Int = 15,
    val useMiles: Boolean = true,
    val previewSpots: List<ViewingSpot> = emptyList(),
    val hasCustomSpotEdits: Boolean = false,
    val suggestedOptions: List<SuggestedSpotOption> = emptyList(),
    val isSaving: Boolean = false,
    val saveError: String? = null
) {
    val activeRoutePoints: List<RoutePoint>
        get() = if (courseSource == CourseSource.GPX && parsedGpx != null) {
            parsedGpx.routePoints
        } else {
            PresetMarathonCourses.findById(selectedPresetId)?.routePoints
                ?: PresetMarathonCourses.boston.routePoints
        }

    val activeTotalDistanceKm: Double
        get() = if (courseSource == CourseSource.GPX && parsedGpx != null) {
            parsedGpx.totalDistanceKm
        } else {
            PresetMarathonCourses.findById(selectedPresetId)?.totalDistanceKm ?: 42.195
        }

    val activeCandidates: List<CandidateSpot>
        get() {
            val raw = if (courseSource == CourseSource.GPX && parsedGpx != null) {
                parsedGpx.candidateSpots.ifEmpty {
                    SuggestedSpotRanker.generateRouteCandidates(
                        parsedGpx.routePoints,
                        parsedGpx.totalDistanceKm,
                        useMiles
                    )
                }
            } else {
                PresetMarathonCourses.findById(selectedPresetId)?.candidateSpots
                    ?: PresetMarathonCourses.boston.candidateSpots
            }
            return ViewingSpotOptimizer.filterAndSnapCandidatesToRoute(raw, activeRoutePoints)
        }

    fun projectedFinishSeconds(): Int = (activeTotalDistanceKm * targetPaceSecPerKm).roundToInt()

    fun waveStartEpochMillis(): Long {
        val cal = Calendar.getInstance().apply {
            raceDateUtcMillis?.let { dateMillis ->
                val date = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                date.timeInMillis = dateMillis
                set(date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH))
            }
            set(Calendar.HOUR_OF_DAY, waveHour)
            set(Calendar.MINUTE, waveMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun expectedFinishClockEpochMillis(): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = waveStartEpochMillis()
            if (finishTimeCrossesMidnight) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
            set(Calendar.HOUR_OF_DAY, expectedFinishHour)
            set(Calendar.MINUTE, expectedFinishMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }
}

class PlansHubViewModel(
    private val repository: MilepostRepository,
    private val currentUserId: String,
    private val cacheDirectory: File
) : ViewModel() {

    val plansState: StateFlow<UiState<List<CheerPlan>>> = repository.observeMyPlans(currentUserId)
        .map<List<CheerPlan>, UiState<List<CheerPlan>>> { UiState.Success(it) }
        .catch { error ->
            val root = unwrapFirestoreError(error) ?: throw error
            emit(UiState.Error(root.message ?: "Unable to load your cheer plans."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    private val _builderState = MutableStateFlow(recomputePreview(PlanBuilderState()))
    val builderState: StateFlow<PlanBuilderState> = _builderState.asStateFlow()

    private val _joinMessage = MutableStateFlow<String?>(null)
    val joinMessage: StateFlow<String?> = _joinMessage.asStateFlow()

    private val _isJoining = MutableStateFlow(false)
    val isJoining: StateFlow<Boolean> = _isJoining.asStateFlow()

    fun selectPresetCourse(presetId: String) {
        val preset = PresetMarathonCourses.findById(presetId) ?: return
        _builderState.update { state ->
            val updated = state.copy(
                courseSource = CourseSource.PRESET,
                selectedPresetId = preset.id,
                raceName = preset.name,
                hasCustomSpotEdits = false,
                gpxError = null,
                saveError = null
            )
            recomputePreview(applyFinishTimeIfActive(updated))
        }
    }

    fun importGpxUri(contentResolver: ContentResolver, uri: Uri, displayName: String) {
        viewModelScope.launch {
            _builderState.update { it.copy(isParsingGpx = true, gpxError = null) }
            val result = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        RouteImportEngine.parseStream(
                            stream,
                            cacheDirectory,
                            fallbackName = displayName.substringBeforeLast(".")
                        )
                    } ?: Result.failure(IllegalArgumentException("Unable to read selected route file."))
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            result.fold(
                onSuccess = { parsed ->
                    _builderState.update { state ->
                        val updated = state.copy(
                            courseSource = CourseSource.GPX,
                            parsedGpx = parsed,
                            importedSourceLabel = "Route File",
                            raceName = parsed.name,
                            hasCustomSpotEdits = false,
                            isParsingGpx = false,
                            gpxError = null
                        )
                        recomputePreview(applyFinishTimeIfActive(updated))
                    }
                },
                onFailure = { err ->
                    _builderState.update {
                        it.copy(
                            isParsingGpx = false,
                            gpxError = err.message ?: "Could not parse route file (GPX, KML, or KMZ)."
                        )
                    }
                }
            )
        }
    }

    fun importGoogleMyMapsUrl(rawUrl: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _builderState.update { it.copy(isParsingGpx = true, gpxError = null) }
            val result = withContext(Dispatchers.IO) {
                RouteImportEngine.fetchGoogleMyMaps(rawUrl, cacheDirectory)
            }
            result.fold(
                onSuccess = { parsed ->
                    _builderState.update { state ->
                        val updated = state.copy(
                            courseSource = CourseSource.GPX,
                            parsedGpx = parsed,
                            importedSourceLabel = "Google My Maps",
                            raceName = parsed.name,
                            hasCustomSpotEdits = false,
                            isParsingGpx = false,
                            gpxError = null
                        )
                        recomputePreview(applyFinishTimeIfActive(updated))
                    }
                    onSuccess()
                },
                onFailure = { err ->
                    _builderState.update {
                        it.copy(
                            isParsingGpx = false,
                            gpxError = err.message ?: "Could not load Google My Maps link."
                        )
                    }
                }
            )
        }
    }

    fun updateRaceName(value: String) {
        _builderState.update { it.copy(raceName = value.take(100), saveError = null) }
    }

    fun updateRunnerName(value: String) {
        _builderState.update { it.copy(runnerName = value.take(60), saveError = null) }
    }

    fun updateRunnerBib(value: String) {
        _builderState.update { it.copy(runnerBib = value.take(20)) }
    }

    fun updateWaveTime(hour: Int, minute: Int) {
        _builderState.update { state ->
            val updated = state.copy(
                waveHour = hour.coerceIn(0, 23),
                waveMinute = minute.coerceIn(0, 59),
                saveError = null
            )
            recomputePreview(applyFinishTimeIfActive(updated))
        }
    }

    fun setUseFinishTimeInput(useFinishTime: Boolean) {
        _builderState.update { state ->
            if (!useFinishTime) {
                state.copy(
                    useFinishTimeInput = false,
                    finishTimeError = null,
                    saveError = null
                )
            } else {
                val (projHour, projMin) = PaceGoalCalculator.projectedFinishClockTime(
                    startHour = state.waveHour,
                    startMinute = state.waveMinute,
                    projectedDurationSeconds = state.projectedFinishSeconds()
                )
                val updated = state.copy(
                    useFinishTimeInput = true,
                    expectedFinishHour = projHour,
                    expectedFinishMinute = projMin,
                    finishTimeError = null,
                    saveError = null
                )
                recomputePreview(applyFinishTimeIfActive(updated))
            }
        }
    }

    fun updateExpectedFinishTime(hour: Int, minute: Int) {
        _builderState.update { state ->
            val updated = state.copy(
                useFinishTimeInput = true,
                expectedFinishHour = hour.coerceIn(0, 23),
                expectedFinishMinute = minute.coerceIn(0, 59),
                saveError = null
            )
            recomputePreview(applyFinishTimeIfActive(updated))
        }
    }

    private fun applyFinishTimeIfActive(state: PlanBuilderState): PlanBuilderState {
        if (!state.useFinishTimeInput) return state
        return when (
            val result = PaceGoalCalculator.computePaceFromStartAndFinish(
                startEpochMillis = state.waveStartEpochMillis(),
                startHour = state.waveHour,
                startMinute = state.waveMinute,
                finishHour = state.expectedFinishHour,
                finishMinute = state.expectedFinishMinute,
                totalDistanceKm = state.activeTotalDistanceKm
            )
        ) {
            is FinishTimePaceResult.Valid -> state.copy(
                targetPaceSecPerKm = result.paceSecPerKm,
                finishTimeCrossesMidnight = result.crossesMidnight,
                finishTimeError = null
            )
            is FinishTimePaceResult.Invalid -> state.copy(
                finishTimeCrossesMidnight = false,
                finishTimeError = result.message
            )
        }
    }

    fun updateRaceDate(utcMillis: Long) {
        _builderState.update { it.copy(raceDateUtcMillis = utcMillis, saveError = null) }
    }

    fun updateTargetPaceSecPerKm(secPerKm: Int) {
        _builderState.update { state ->
            recomputePreview(
                state.copy(
                    targetPaceSecPerKm = secPerKm.coerceIn(
                        PaceGoalCalculator.MIN_PACE_SEC_PER_KM,
                        PaceGoalCalculator.MAX_PACE_SEC_PER_KM
                    ),
                    finishTimeError = null
                )
            )
        }
    }

    fun updateTravelMode(mode: TravelMode) {
        _builderState.update { state -> recomputePreview(state.copy(travelMode = mode)) }
    }

    fun updateTrafficLevel(level: TrafficLevel) {
        _builderState.update { state -> recomputePreview(state.copy(trafficLevel = level)) }
    }

    fun updateArrivalBuffer(minutes: Int) {
        _builderState.update { state ->
            recomputePreview(state.copy(arrivalBufferMinutes = minutes.coerceIn(5, 35)))
        }
    }

    fun toggleUnits(useMiles: Boolean) {
        _builderState.update { state -> recomputePreview(state.copy(useMiles = useMiles)) }
    }

    fun toggleBuilderSuggestedSpot(candidate: CandidateSpot) {
        _builderState.update { state ->
            val existingIdx = state.previewSpots.indexOfFirst { spot ->
                spot.name.equals(candidate.name, ignoreCase = true) ||
                    kotlin.math.abs(spot.distanceKm - candidate.distanceKm) < 0.45
            }
            val nextSpots = if (existingIdx >= 0) {
                if (state.previewSpots.size <= 1) {
                    state.previewSpots
                } else {
                    state.previewSpots.filterIndexed { idx, _ -> idx != existingIdx }
                }
            } else {
                if (state.previewSpots.size >= 12) {
                    state.previewSpots
                } else {
                    state.previewSpots + ViewingSpot(
                        orderIndex = state.previewSpots.size,
                        name = candidate.name,
                        distanceKm = candidate.distanceKm,
                        latitude = candidate.latitude,
                        longitude = candidate.longitude,
                        crowdNote = candidate.crowdNote,
                        transitTip = candidate.transitTip,
                        locked = true,
                        transitMinutes = 0,
                        congestionMinutes = 0,
                        spotType = SpotType.CHEER.name
                    )
                }
            }
            recomputePreview(
                state.copy(
                    previewSpots = nextSpots,
                    hasCustomSpotEdits = true
                )
            )
        }
    }

    fun removeBuilderPreviewSpot(spot: ViewingSpot) {
        _builderState.update { state ->
            if (state.previewSpots.size <= 1) return@update state
            val nextSpots = state.previewSpots.filterNot {
                it.name == spot.name && kotlin.math.abs(it.distanceKm - spot.distanceKm) < 0.01
            }
            recomputePreview(
                state.copy(
                    previewSpots = nextSpots,
                    hasCustomSpotEdits = true
                )
            )
        }
    }

    fun resetBuilderSpotsToAuto() {
        _builderState.update { state ->
            recomputePreview(state.copy(hasCustomSpotEdits = false))
        }
    }

    fun resetBuilder() {
        _builderState.value = recomputePreview(PlanBuilderState())
    }

    fun savePlan(onCreated: (String) -> Unit) {
        val current = _builderState.value
        if (current.raceName.trim().isEmpty()) {
            _builderState.update { it.copy(saveError = "Please enter a marathon or route title.") }
            return
        }
        if (current.runnerName.trim().isEmpty()) {
            _builderState.update { it.copy(saveError = "Please enter your runner's name.") }
            return
        }
        if (current.raceDateUtcMillis == null) {
            _builderState.update { it.copy(saveError = "Please choose the race date.") }
            return
        }
        if (current.useFinishTimeInput && current.finishTimeError != null) {
            _builderState.update { it.copy(saveError = current.finishTimeError) }
            return
        }
        viewModelScope.launch {
            _builderState.update { it.copy(isSaving = true, saveError = null) }
            val result = repository.createCheerPlan(
                raceName = current.raceName,
                courseSource = current.courseSource,
                presetCourseId = if (current.courseSource == CourseSource.PRESET) current.selectedPresetId else "",
                totalDistanceKm = current.activeTotalDistanceKm,
                runnerName = current.runnerName,
                runnerBib = current.runnerBib,
                waveStartEpochMillis = current.waveStartEpochMillis(),
                targetPaceSecPerKm = current.targetPaceSecPerKm,
                travelMode = current.travelMode,
                trafficLevel = current.trafficLevel,
                arrivalBufferMinutes = current.arrivalBufferMinutes,
                useMiles = current.useMiles,
                customRoutePoints = if (current.courseSource == CourseSource.GPX) current.activeRoutePoints else emptyList(),
                initialSpots = current.previewSpots
            )
            result.fold(
                onSuccess = { planId ->
                    _builderState.value = recomputePreview(PlanBuilderState())
                    onCreated(planId)
                },
                onFailure = { err ->
                    _builderState.update {
                        it.copy(
                            isSaving = false,
                            saveError = err.message ?: "Unable to save cheer plan. Please try again."
                        )
                    }
                }
            )
        }
    }

    fun joinByShareCode(code: String, onJoined: (String) -> Unit) {
        viewModelScope.launch {
            _isJoining.value = true
            _joinMessage.value = null
            val res = repository.joinPlanByCode(code)
            _isJoining.value = false
            res.fold(
                onSuccess = { planId ->
                    onJoined(planId)
                },
                onFailure = { err ->
                    _joinMessage.value = err.message ?: "Could not join crew with that code."
                }
            )
        }
    }

    fun deleteOrLeavePlan(plan: CheerPlan) {
        viewModelScope.launch {
            val res = repository.deleteOrLeavePlan(plan)
            res.onFailure { err ->
                _joinMessage.value = err.message ?: "Could not remove plan."
            }
        }
    }

    fun clearJoinMessage() {
        _joinMessage.value = null
    }

    private fun recomputePreview(state: PlanBuilderState): PlanBuilderState {
        val spots = if (!state.hasCustomSpotEdits || state.previewSpots.isEmpty()) {
            ViewingSpotOptimizer.optimizeSpots(
                candidates = state.activeCandidates,
                targetPaceSecPerKm = state.targetPaceSecPerKm,
                travelMode = state.travelMode,
                trafficLevel = state.trafficLevel,
                arrivalBufferMinutes = state.arrivalBufferMinutes,
                maxSpots = 5,
                routePoints = state.activeRoutePoints
            )
        } else {
            val sorted = state.previewSpots.sortedBy { it.distanceKm }
            sorted.mapIndexed { idx, spot ->
                val transfer = if (idx == 0) {
                    null
                } else {
                    val prev = sorted[idx - 1]
                    ViewingSpotOptimizer.estimateTransfer(
                        prev.latitude,
                        prev.longitude,
                        spot.latitude,
                        spot.longitude,
                        state.travelMode,
                        state.trafficLevel
                    )
                }
                spot.copy(
                    orderIndex = idx,
                    transitMinutes = transfer?.baseTransitMinutes ?: 0,
                    congestionMinutes = transfer?.congestionDelayMinutes ?: 0
                )
            }
        }
        val suggestions = SuggestedSpotRanker.rankSuggestions(
            candidates = state.activeCandidates,
            existingSpots = spots,
            skippedSpotIds = emptySet(),
            waveStartEpochMillis = state.waveStartEpochMillis(),
            projectedPaceSecPerKm = state.targetPaceSecPerKm,
            travelMode = state.travelMode,
            trafficLevel = state.trafficLevel,
            arrivalBufferMinutes = state.arrivalBufferMinutes
        )
        return state.copy(
            previewSpots = spots,
            suggestedOptions = suggestions
        )
    }

    fun quickPacePresets(useMiles: Boolean): List<Pair<String, Int>> {
        // Common marathon goal finish targets
        return listOf(
            "3:00" to (10800.0 / 42.195).roundToInt(),
            "3:30" to (12600.0 / 42.195).roundToInt(),
            "4:00" to (14400.0 / 42.195).roundToInt(),
            "4:30" to (16200.0 / 42.195).roundToInt(),
            "5:00" to (18000.0 / 42.195).roundToInt()
        ).map { (finishLabel, secPerKm) ->
            val paceUnit = if (useMiles) (secPerKm * KM_PER_MILE).roundToInt() else secPerKm
            val m = paceUnit / 60
            val s = paceUnit % 60
            "$finishLabel ($m:${s.toString().padStart(2, '0')})" to secPerKm
        }
    }
}
