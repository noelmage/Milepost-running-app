package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.CheerPlan
import com.example.domain.CourseSource
import com.example.domain.FinishTimePaceResult
import com.example.domain.PaceGoalCalculator
import com.example.domain.ParsedGpxCourse
import com.example.domain.RaceFormatters
import com.example.domain.RouteImportEngine
import com.example.ui.components.DistanceUnitToggle
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.theme.MilepostTextStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditPlanDetailsSheet(
    plan: CheerPlan,
    isOrganizer: Boolean,
    currentRoutePointCount: Int = 0,
    onDismiss: () -> Unit,
    onCorrectStart: (Long, Long) -> Unit,
    onReplaceCourseRoute: ((ParsedGpxCourse) -> Unit)? = null,
    onSave: (
        raceName: String,
        runnerName: String,
        runnerBib: String,
        waveStartEpochMillis: Long?,
        targetPaceSecPerKm: Int,
        useMiles: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importingRoute by remember { mutableStateOf(false) }
    var routeImportError by remember { mutableStateOf<String?>(null) }
    var pendingImportedCourse by remember { mutableStateOf<ParsedGpxCourse?>(null) }
    var showMyMapsInput by remember { mutableStateOf(false) }
    var myMapsUrl by remember { mutableStateOf("") }

    val routeFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importingRoute = true
        routeImportError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure<ParsedGpxCourse>(
                            IllegalArgumentException("Could not open the selected route file.")
                        )
                    stream.use {
                        RouteImportEngine.parseStream(
                            inputStream = it,
                            cacheDirectory = context.cacheDir,
                            fallbackName = plan.raceName.ifBlank { "Imported Course" },
                            maxPoints = 240
                        )
                    }
                } catch (e: Exception) {
                    Result.failure(IllegalArgumentException(e.localizedMessage ?: "Could not read route file."))
                }
            }
            importingRoute = false
            result.fold(
                onSuccess = { parsed ->
                    pendingImportedCourse = parsed
                    routeImportError = null
                },
                onFailure = { err ->
                    routeImportError = err.message ?: "Could not parse the selected GPX/KML file."
                }
            )
        }
    }

    val expectedStart = remember(plan.id) { plan.waveStartEpochMillis }
    val canCorrect = plan.startTimeSetBySplit && isOrganizer && plan.raceStatus == "LIVE"
    val canEditStartTime = !plan.startTimeSetBySplit || canCorrect
    val initialCalendar = remember(plan.waveStartEpochMillis) {
        Calendar.getInstance().apply {
            if (plan.waveStartEpochMillis > 0L) {
                timeInMillis = plan.waveStartEpochMillis
            } else {
                set(Calendar.HOUR_OF_DAY, 8)
                set(Calendar.MINUTE, 0)
            }
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    var raceName by remember(plan.id) { mutableStateOf(plan.raceName) }
    var runnerName by remember(plan.id) { mutableStateOf(plan.runnerName) }
    var runnerBib by remember(plan.id) { mutableStateOf(plan.runnerBib) }
    var waveHour by remember(plan.id) { mutableIntStateOf(initialCalendar.get(Calendar.HOUR_OF_DAY)) }
    var waveMinute by remember(plan.id) { mutableIntStateOf(initialCalendar.get(Calendar.MINUTE)) }
    var targetPaceSecPerKm by remember(plan.id) {
        mutableIntStateOf(
            plan.targetPaceSecPerKm.coerceIn(
                PaceGoalCalculator.MIN_PACE_SEC_PER_KM,
                PaceGoalCalculator.MAX_PACE_SEC_PER_KM
            )
        )
    }
    var useMiles by remember(plan.id) { mutableStateOf(plan.useMiles) }
    var useFinishTimeInput by remember(plan.id) { mutableStateOf(false) }
    val initialProjectedFinish = remember(plan.id) {
        PaceGoalCalculator.projectedFinishClockTime(
            startHour = initialCalendar.get(Calendar.HOUR_OF_DAY),
            startMinute = initialCalendar.get(Calendar.MINUTE),
            projectedDurationSeconds = (plan.totalDistanceKm * plan.targetPaceSecPerKm).roundToInt()
        )
    }
    var finishHour by remember(plan.id) { mutableIntStateOf(initialProjectedFinish.first) }
    var finishMinute by remember(plan.id) { mutableIntStateOf(initialProjectedFinish.second) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showFinishTimePicker by remember { mutableStateOf(false) }

    val computedWaveEpochMillis = remember(initialCalendar, waveHour, waveMinute) {
        (initialCalendar.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, waveHour)
            set(Calendar.MINUTE, waveMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    val correctionPending = canCorrect && computedWaveEpochMillis / 60000L != expectedStart / 60000L
    val activeStartHour = if (canEditStartTime) waveHour else initialCalendar.get(Calendar.HOUR_OF_DAY)
    val activeStartMinute = if (canEditStartTime) waveMinute else initialCalendar.get(Calendar.MINUTE)
    val activeStartEpochMillis = if (canEditStartTime) computedWaveEpochMillis else plan.waveStartEpochMillis

    val finishTimeResult = remember(
        useFinishTimeInput,
        activeStartEpochMillis,
        activeStartHour,
        activeStartMinute,
        finishHour,
        finishMinute,
        plan.totalDistanceKm
    ) {
        if (!useFinishTimeInput) {
            null
        } else {
            PaceGoalCalculator.computePaceFromStartAndFinish(
                startEpochMillis = activeStartEpochMillis,
                startHour = activeStartHour,
                startMinute = activeStartMinute,
                finishHour = finishHour,
                finishMinute = finishMinute,
                totalDistanceKm = plan.totalDistanceKm
            )
        }
    }

    val effectivePaceSecPerKm = when (finishTimeResult) {
        is FinishTimePaceResult.Valid -> finishTimeResult.paceSecPerKm
        else -> targetPaceSecPerKm
    }

    val projectedFinishSeconds = remember(plan.totalDistanceKm, effectivePaceSecPerKm, finishTimeResult) {
        if (finishTimeResult is FinishTimePaceResult.Valid) {
            finishTimeResult.durationSeconds
        } else {
            (plan.totalDistanceKm * effectivePaceSecPerKm).roundToInt()
        }
    }

    val finishClockPreviewEpochMillis = remember(
        activeStartEpochMillis,
        finishHour,
        finishMinute,
        finishTimeResult
    ) {
        if (finishTimeResult is FinishTimePaceResult.Valid) {
            finishTimeResult.finishEpochMillis
        } else {
            (initialCalendar.clone() as Calendar).apply {
                timeInMillis = activeStartEpochMillis
                set(Calendar.HOUR_OF_DAY, finishHour)
                set(Calendar.MINUTE, finishMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }

    fun nudgeWaveMinutes(delta: Int) {
        val total = (waveHour * 60 + waveMinute + delta).coerceIn(0, 23 * 60 + 59)
        waveHour = total / 60
        waveMinute = total % 60
    }

    fun nudgeFinishMinutes(delta: Int) {
        val total = (finishHour * 60 + finishMinute + delta + 1440) % 1440
        finishHour = total / 60
        finishMinute = total % 60
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                EditorialSectionKicker("Race & Runner Details")
                Text("Edit Cheer Plan", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = if (isOrganizer) {
                        "Update runner details, bib number, wave start time, or goal pace. All crew viewing ETAs recalculate immediately."
                    } else {
                        "You can adjust the wave start time for race-morning delays. Only the plan organizer can edit runner and pace details."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = raceName,
                onValueChange = { raceName = it.take(100) },
                enabled = isOrganizer,
                label = { Text("Race Title") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_race_name_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = runnerName,
                    onValueChange = { runnerName = it.take(60) },
                    enabled = isOrganizer,
                    label = { Text("Runner Name") },
                    placeholder = { Text("e.g. Jordan") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1.5f)
                        .testTag("edit_runner_name_input")
                )
                OutlinedTextField(
                    value = runnerBib,
                    onValueChange = { runnerBib = it.take(20) },
                    enabled = isOrganizer,
                    label = { Text("Bib #") },
                    placeholder = { Text("4182") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("edit_runner_bib_input")
                )
            }

            // Wave Start Time editor with exact clock picker + quick nudge buttons
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text("Wave Start Time", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    text = RaceFormatters.formatClockTime(
                                        if (canEditStartTime) computedWaveEpochMillis else plan.waveStartEpochMillis
                                    ),
                                    style = MilepostTextStyles.TelemetryMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { showTimePicker = true },
                            enabled = canEditStartTime,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("edit_pick_wave_time_button")
                        ) {
                            Text("Pick Time")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(-15 to "-15m", -5 to "-5m", 5 to "+5m", 15 to "+15m").forEach { (delta, label) ->
                            OutlinedButton(
                                onClick = { nudgeWaveMinutes(delta) },
                                enabled = canEditStartTime,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text(label, style = MilepostTextStyles.TelemetrySmall)
                            }
                        }
                    }
                    if (plan.startTimeSetBySplit) {
                        Text(
                            if (plan.startTimeCorrected) "Start corrected by organizer." else "Start inferred from first sighting.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (correctionPending) {
                            Text("Existing split records stay unchanged.", style = MaterialTheme.typography.bodySmall)
                            Button(onClick = { onCorrectStart(expectedStart, computedWaveEpochMillis) }) {
                                Text("Save clock only")
                            }
                        }
                    }
                }
            }

            if (isOrganizer) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Runner Goal & Units",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        DistanceUnitToggle(
                            useMiles = useMiles,
                            onToggle = { useMiles = it }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !useFinishTimeInput,
                            onClick = {
                                if (finishTimeResult is FinishTimePaceResult.Valid) {
                                    targetPaceSecPerKm = finishTimeResult.paceSecPerKm
                                }
                                useFinishTimeInput = false
                            },
                            label = { Text("By Pace") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("edit_pace_mode_by_pace")
                        )
                        FilterChip(
                            selected = useFinishTimeInput,
                            onClick = {
                                if (!useFinishTimeInput) {
                                    val (projH, projM) = PaceGoalCalculator.projectedFinishClockTime(
                                        startHour = activeStartHour,
                                        startMinute = activeStartMinute,
                                        projectedDurationSeconds = (plan.totalDistanceKm * targetPaceSecPerKm).roundToInt()
                                    )
                                    finishHour = projH
                                    finishMinute = projM
                                    useFinishTimeInput = true
                                }
                            },
                            label = { Text("By Finish Time") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("edit_pace_mode_by_finish_time")
                        )
                    }

                    if (!useFinishTimeInput) {
                        Text(
                            text = "${RaceFormatters.formatPace(effectivePaceSecPerKm, useMiles)} · Projected finish ${RaceFormatters.formatDurationHms(projectedFinishSeconds)}",
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Slider(
                            value = targetPaceSecPerKm.coerceIn(180, 600).toFloat(),
                            onValueChange = { targetPaceSecPerKm = it.roundToInt() },
                            valueRange = 180f..600f,
                            modifier = Modifier.testTag("edit_target_pace_slider")
                        )
                    } else {
                        val finishError = (finishTimeResult as? FinishTimePaceResult.Invalid)?.message
                        val crossesMidnight = (finishTimeResult as? FinishTimePaceResult.Valid)?.crossesMidnight == true
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (finishError != null) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text("Expected Finish Time", style = MaterialTheme.typography.labelMedium)
                                        Text(
                                            text = RaceFormatters.formatClockTime(finishClockPreviewEpochMillis) +
                                                if (crossesMidnight) " (+1 day)" else "",
                                            style = MilepostTextStyles.TelemetryMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.testTag("edit_expected_finish_time_value")
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { showFinishTimePicker = true },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("edit_pick_finish_time_button")
                                    ) {
                                        Text("Pick Time")
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(-15 to "-15m", -5 to "-5m", 5 to "+5m", 15 to "+15m").forEach { (delta, label) ->
                                        OutlinedButton(
                                            onClick = { nudgeFinishMinutes(delta) },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Text(label, style = MilepostTextStyles.TelemetrySmall)
                                        }
                                    }
                                }

                                if (finishError != null) {
                                    Text(
                                        text = finishError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                } else {
                                    Text(
                                        text = "Calculated pace: ${RaceFormatters.formatPace(effectivePaceSecPerKm, useMiles)} · Race time ${RaceFormatters.formatDurationHms(projectedFinishSeconds)}",
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                        }
                    }
                }

                if (onReplaceCourseRoute != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Route,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    EditorialSectionKicker("Official Course Route")
                                    val sourceLabel = if (plan.parsedCourseSource() == CourseSource.GPX) {
                                        "Custom GPX/KML"
                                    } else {
                                        "Built-in Preset"
                                    }
                                    val ptsLabel = if (currentRoutePointCount > 0) " · $currentRoutePointCount pts" else ""
                                    Text(
                                        text = "$sourceLabel · ${RaceFormatters.formatDistance(plan.totalDistanceKm, useMiles)}$ptsLabel",
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Text(
                                text = "Import your race's official .gpx, .kml, .kmz file or public Google My Maps link for exact certified mile markers. Existing stops auto re-sync.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { routeFileLauncher.launch(arrayOf("*/*")) },
                                    enabled = !importingRoute,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("edit_import_gpx_file_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.UploadFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text("GPX / KML")
                                }
                                OutlinedButton(
                                    onClick = { showMyMapsInput = !showMyMapsInput },
                                    enabled = !importingRoute,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("edit_toggle_mymaps_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Link,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text("My Maps URL")
                                }
                            }

                            if (showMyMapsInput) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = myMapsUrl,
                                        onValueChange = { myMapsUrl = it },
                                        enabled = !importingRoute,
                                        label = { Text("Google My Maps link") },
                                        placeholder = { Text("https://www.google.com/maps/d/...") },
                                        singleLine = true,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("edit_mymaps_url_input")
                                    )
                                    Button(
                                        onClick = {
                                            if (myMapsUrl.isBlank()) return@Button
                                            importingRoute = true
                                            routeImportError = null
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    RouteImportEngine.fetchGoogleMyMaps(
                                                        rawUrl = myMapsUrl,
                                                        cacheDirectory = context.cacheDir,
                                                        maxPoints = 240
                                                    )
                                                }
                                                importingRoute = false
                                                res.fold(
                                                    onSuccess = { parsed ->
                                                        pendingImportedCourse = parsed
                                                        routeImportError = null
                                                    },
                                                    onFailure = { err ->
                                                        routeImportError = err.message ?: "Could not load Google My Maps link."
                                                    }
                                                )
                                            }
                                        },
                                        enabled = !importingRoute && myMapsUrl.isNotBlank(),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .height(52.dp)
                                            .testTag("edit_fetch_mymaps_button")
                                    ) {
                                        Text("Load")
                                    }
                                }
                            }

                            if (importingRoute) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = "Parsing official route geometry…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            routeImportError?.let { errMsg ->
                                Text(
                                    text = errMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            pendingImportedCourse?.let { parsed ->
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = parsed.name,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                                Text(
                                                    text = "${RaceFormatters.formatDistance(parsed.totalDistanceKm, useMiles)} · ${parsed.routePoints.size} street points ready",
                                                    style = MilepostTextStyles.TelemetrySmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                            }
                                        }
                                        Button(
                                            onClick = { onReplaceCourseRoute(parsed) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("apply_official_route_button")
                                        ) {
                                            Text("Apply Official Route & Re-sync Pins")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val hasValidPace = !useFinishTimeInput || finishTimeResult is FinishTimePaceResult.Valid
            val canSave = if (isOrganizer) {
                raceName.isNotBlank() && runnerName.isNotBlank() && hasValidPace
            } else {
                canEditStartTime
            }
            Button(
                onClick = {
                    onSave(
                        raceName,
                        runnerName,
                        runnerBib,
                        computedWaveEpochMillis.takeIf { !plan.startTimeSetBySplit },
                        effectivePaceSecPerKm,
                        useMiles
                    )
                },
                enabled = canSave && !correctionPending,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_plan_details_button")
            ) {
                Text(if (isOrganizer) "Save Plan Details" else "Save Start Time")
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    if (showTimePicker && canEditStartTime) {
        val timePickerState = rememberTimePickerState(
            initialHour = waveHour,
            initialMinute = waveMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Select Wave Start Time") },
            text = {
                TimePicker(state = timePickerState)
            },
            confirmButton = {
                Button(
                    onClick = {
                        waveHour = timePickerState.hour
                        waveMinute = timePickerState.minute
                        showTimePicker = false
                    },
                    modifier = Modifier.testTag("confirm_wave_time_picker_button")
                ) {
                    Text("Set Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showFinishTimePicker && isOrganizer) {
        val timePickerState = rememberTimePickerState(
            initialHour = finishHour,
            initialMinute = finishMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showFinishTimePicker = false },
            title = { Text("Select Expected Finish Time") },
            text = {
                TimePicker(state = timePickerState)
            },
            confirmButton = {
                Button(
                    onClick = {
                        finishHour = timePickerState.hour
                        finishMinute = timePickerState.minute
                        showFinishTimePicker = false
                    },
                    modifier = Modifier.testTag("confirm_edit_finish_time_picker_button")
                ) {
                    Text("Set Finish Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showFinishTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
