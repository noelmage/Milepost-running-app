package com.example.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsSubway
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.CourseSource
import com.example.domain.PresetCourse
import com.example.domain.PresetMarathonCourses
import com.example.domain.RaceFormatters
import com.example.domain.TrafficLevel
import com.example.domain.TravelMode
import com.example.ui.components.DistanceUnitToggle
import com.example.ui.components.EditorialCourseMap
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.components.MilepostMedallion
import com.example.ui.components.toPreviewPins
import com.example.ui.theme.MilepostTextStyles
import com.example.viewmodel.PlansHubViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreatePlanScreen(
    viewModel: PlansHubViewModel,
    onNavigateBack: () -> Unit,
    onPlanCreated: (String) -> Unit
) {
    val state by viewModel.builderState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showMyMapsDialog by remember { mutableStateOf(false) }
    var showRaceDatePicker by remember { mutableStateOf(false) }
    var showWaveTimePicker by remember { mutableStateOf(false) }
    var showFinishTimePicker by remember { mutableStateOf(false) }
    var showSuggestedSpotsSheet by remember { mutableStateOf(false) }

    val gpxPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            } ?: "Imported Route.gpx"
            viewModel.importGpxUri(context.contentResolver, uri, fileName)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("create_plan_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to plans"
                        )
                    }
                },
                title = {
                    Column {
                        EditorialSectionKicker("Guidebook Builder")
                        Text("New Cheer Plan", style = MaterialTheme.typography.titleLarge)
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 660.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // SECTION 1: Course Selection + Google My Maps Link / GPX / KML Import
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column {
                            EditorialSectionKicker("Step 1 · Course Route")
                            Text("Preset, My Maps Link, or GPX / KML", style = MaterialTheme.typography.titleLarge)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showMyMapsDialog = true },
                                enabled = !state.isParsingGpx,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("import_my_maps_button")
                            ) {
                                if (state.isParsingGpx) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text("My Maps Link")
                            }

                            OutlinedButton(
                                onClick = { gpxPickerLauncher.launch(arrayOf("*/*")) },
                                enabled = !state.isParsingGpx,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("import_gpx_button")
                            ) {
                                Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("GPX / KML")
                            }
                        }

                        if (state.gpxError != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = state.gpxError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        if (state.courseSource == CourseSource.GPX && state.parsedGpx != null) {
                            val gpx = state.parsedGpx!!
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "${state.importedSourceLabel}: ${gpx.name}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Text(
                                            text = "${RaceFormatters.formatDistanceValue(gpx.totalDistanceKm, state.useMiles)} · ${gpx.routePoints.size} plotted route points",
                                            style = MilepostTextStyles.TelemetrySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                            }
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(PresetMarathonCourses.all, key = { it.id }) { preset ->
                                PresetCourseCard(
                                    course = preset,
                                    selected = state.courseSource == CourseSource.PRESET && state.selectedPresetId == preset.id,
                                    onClick = { viewModel.selectPresetCourse(preset.id) }
                                )
                            }
                        }
                    }
                }

                // SECTION 2: Runner & Goal Pace
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    EditorialSectionKicker("Step 2 · Runner & Pace")
                                    Text("Who Are You Cheering For?", style = MaterialTheme.typography.titleLarge)
                                }
                                DistanceUnitToggle(
                                    useMiles = state.useMiles,
                                    onToggle = viewModel::toggleUnits
                                )
                            }

                            OutlinedTextField(
                                value = state.raceName,
                                onValueChange = viewModel::updateRaceName,
                                label = { Text("Race Title") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("race_name_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = state.runnerName,
                                    onValueChange = viewModel::updateRunnerName,
                                    label = { Text("Runner Name") },
                                    placeholder = { Text("e.g. Jordan") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1.5f)
                                        .testTag("runner_name_input")
                                )
                                OutlinedTextField(
                                    value = state.runnerBib,
                                    onValueChange = viewModel::updateRunnerBib,
                                    label = { Text("Bib #") },
                                    placeholder = { Text("4182") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("runner_bib_input")
                                )
                            }

                            OutlinedButton(
                                onClick = { showRaceDatePicker = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val label = if (state.raceDateUtcMillis == null) {
                                    "Choose race date"
                                } else {
                                    "Race date · ${RaceFormatters.formatRaceDate(state.waveStartEpochMillis())}"
                                }
                                Text(label)
                            }
                            Text(
                                "The plan and results are removed 30 days after the race.",
                                style = MaterialTheme.typography.bodySmall
                            )

                            // Wave Start Time picker & quick stepper
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                            Icon(Icons.Filled.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Column {
                                                Text("Wave Gun Time", style = MaterialTheme.typography.labelMedium)
                                                Text(
                                                    text = RaceFormatters.formatClockTime(state.waveStartEpochMillis()),
                                                    style = MilepostTextStyles.TelemetryMedium
                                                )
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { showWaveTimePicker = true },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.testTag("create_pick_wave_time_button")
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
                                                onClick = {
                                                    val totalMins = (state.waveHour * 60 + state.waveMinute + delta).coerceIn(0, 23 * 60 + 59)
                                                    viewModel.updateWaveTime(totalMins / 60, totalMins % 60)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(44.dp)
                                            ) {
                                                Text(label, style = MilepostTextStyles.TelemetrySmall)
                                            }
                                        }
                                    }
                                }
                            }

                            // Target Pace OR Expected Finish Time calculator
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Runner Goal", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${RaceFormatters.formatPace(state.targetPaceSecPerKm, state.useMiles)} · ${RaceFormatters.formatDurationHms(state.projectedFinishSeconds())}",
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = !state.useFinishTimeInput,
                                        onClick = { viewModel.setUseFinishTimeInput(false) },
                                        label = { Text("By Pace") },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("create_pace_mode_by_pace")
                                    )
                                    FilterChip(
                                        selected = state.useFinishTimeInput,
                                        onClick = { viewModel.setUseFinishTimeInput(true) },
                                        label = { Text("By Finish Time") },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("create_pace_mode_by_finish_time")
                                    )
                                }

                                if (!state.useFinishTimeInput) {
                                    Slider(
                                        value = state.targetPaceSecPerKm.coerceIn(180, 600).toFloat(),
                                        onValueChange = { viewModel.updateTargetPaceSecPerKm(it.roundToInt()) },
                                        valueRange = 180f..600f,
                                        modifier = Modifier.testTag("target_pace_slider")
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        viewModel.quickPacePresets(state.useMiles).forEach { (label, secPerKm) ->
                                            FilterChip(
                                                selected = kotlin.math.abs(state.targetPaceSecPerKm - secPerKm) <= 4,
                                                onClick = { viewModel.updateTargetPaceSecPerKm(secPerKm) },
                                                label = { Text(label, style = MilepostTextStyles.TelemetrySmall) }
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (state.finishTimeError != null) MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column {
                                                    Text("Expected Finish Time", style = MaterialTheme.typography.labelMedium)
                                                    val finishLabel = RaceFormatters.formatClockTime(
                                                        state.expectedFinishClockEpochMillis()
                                                    ) + if (state.finishTimeCrossesMidnight) " (+1 day)" else ""
                                                    Text(
                                                        text = finishLabel,
                                                        style = MilepostTextStyles.TelemetryMedium,
                                                        modifier = Modifier.testTag("create_expected_finish_time_value")
                                                    )
                                                }
                                                OutlinedButton(
                                                    onClick = { showFinishTimePicker = true },
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("create_pick_finish_time_button")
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
                                                        onClick = {
                                                            val totalMins = (state.expectedFinishHour * 60 + state.expectedFinishMinute + delta + 1440) % 1440
                                                            viewModel.updateExpectedFinishTime(totalMins / 60, totalMins % 60)
                                                        },
                                                        shape = RoundedCornerShape(10.dp),
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .height(44.dp)
                                                    ) {
                                                        Text(label, style = MilepostTextStyles.TelemetrySmall)
                                                    }
                                                }
                                            }
                                            val finishErr = state.finishTimeError
                                            if (finishErr != null) {
                                                Text(
                                                    text = finishErr,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            } else {
                                                Text(
                                                    text = "Calculated pace: ${RaceFormatters.formatPace(state.targetPaceSecPerKm, state.useMiles)} across ${RaceFormatters.formatDistanceValue(state.activeTotalDistanceKm, state.useMiles)} (${RaceFormatters.formatDurationHms(state.projectedFinishSeconds())})",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.secondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // SECTION 3: Spectator Mobility & Race-Day Traffic
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column {
                                EditorialSectionKicker("Step 3 · Transit & Traffic")
                                Text("Spectator Mobility & Crowd Model", style = MaterialTheme.typography.titleLarge)
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TravelMode.entries.forEach { mode ->
                                    val icon = when (mode) {
                                        TravelMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
                                        TravelMode.TRANSIT_WALK -> Icons.Filled.DirectionsSubway
                                        TravelMode.BIKE_WALK -> Icons.AutoMirrored.Filled.DirectionsBike
                                    }
                                    val selected = state.travelMode == mode
                                    Surface(
                                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { viewModel.updateTravelMode(mode) }
                                            .testTag("travel_mode_${mode.name.lowercase()}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = mode.shortLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Crowd & Road-Closure Traffic", style = MaterialTheme.typography.titleSmall)
                                TrafficLevel.entries.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        pair.forEach { level ->
                                            val selected = state.trafficLevel == level
                                            Surface(
                                                color = if (selected) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { viewModel.updateTrafficLevel(level) }
                                                    .testTag("traffic_level_${level.name.lowercase()}")
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text(
                                                        text = level.label,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (selected) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface
                                                    )
                                                    Text(
                                                        text = level.subtitle,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 2
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Early Arrival Safety Buffer", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${state.arrivalBufferMinutes} min early",
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Slider(
                                    value = state.arrivalBufferMinutes.toFloat(),
                                    onValueChange = { viewModel.updateArrivalBuffer(it.roundToInt()) },
                                    valueRange = 5f..35f,
                                    steps = 5
                                )
                            }
                        }
                    }
                }

                // SECTION 4: Live Optimal Viewing Spots Preview + Editorial Mini Map
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    EditorialSectionKicker(
                                        if (state.hasCustomSpotEdits) "Customized Itinerary" else "Calculated Itinerary"
                                    )
                                    Text(
                                        text = "${state.previewSpots.size} ${if (state.hasCustomSpotEdits) "Selected" else "Optimal"} Viewing Spots",
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                }
                                if (state.hasCustomSpotEdits) {
                                    TextButton(
                                        onClick = viewModel::resetBuilderSpotsToAuto,
                                        modifier = Modifier.testTag("reset_auto_spots_button")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Auto")
                                    }
                                } else {
                                    Text(
                                        text = state.trafficLevel.label,
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }

                            EditorialCourseMap(
                                routePoints = state.activeRoutePoints,
                                spots = state.previewSpots.toPreviewPins(),
                                interactive = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                            )

                            state.previewSpots.forEachIndexed { idx, spot ->
                                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                val etaMillis = state.waveStartEpochMillis() +
                                    (spot.distanceKm * state.targetPaceSecPerKm).roundToInt() * 1000L
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    MilepostMedallion(number = idx + 1, selected = false, passed = false)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = spot.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        val transferLine = if (idx == 0) {
                                            "Start cheering station"
                                        } else {
                                            "~${spot.transitMinutes}m transit + ${spot.congestionMinutes}m crowd buffer"
                                        }
                                        Text(
                                            text = "${RaceFormatters.formatDistance(spot.distanceKm, state.useMiles)} · $transferLine",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = RaceFormatters.formatClockTime(etaMillis),
                                        style = MilepostTextStyles.TelemetryMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (state.previewSpots.size > 1) {
                                        IconButton(
                                            onClick = { viewModel.removeBuilderPreviewSpot(spot) },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("remove_preview_spot_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Remove ${spot.name}",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (state.suggestedOptions.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = { showSuggestedSpotsSheet = true },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("browse_suggested_spots_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Explore,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Browse Suggested Spots (${state.suggestedOptions.size})",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                    Text(
                                        text = "Ranked by reachability (Easy, Tight, or Squad Split) so your crew can pick quieter corners.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Error + Primary Save Button
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.saveError != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = state.saveError!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }

                        Button(
                            onClick = { viewModel.savePlan(onPlanCreated) },
                            enabled = !state.isSaving,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("save_cheer_plan_button")
                        ) {
                            if (state.isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Save & Open Race Guidebook", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRaceDatePicker) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = state.raceDateUtcMillis)
        DatePickerDialog(
            onDismissRequest = { showRaceDatePicker = false },
            confirmButton = {
                TextButton(
                    enabled = picker.selectedDateMillis != null,
                    onClick = {
                        picker.selectedDateMillis?.let(viewModel::updateRaceDate)
                        showRaceDatePicker = false
                    }
                ) { Text("Set date") }
            },
            dismissButton = {
                TextButton(onClick = { showRaceDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = picker)
        }
    }

    if (showWaveTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = state.waveHour,
            initialMinute = state.waveMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showWaveTimePicker = false },
            title = { Text("Select Wave Gun Time") },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateWaveTime(timePickerState.hour, timePickerState.minute)
                        showWaveTimePicker = false
                    },
                    modifier = Modifier.testTag("confirm_create_wave_time_button")
                ) {
                    Text("Set Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWaveTimePicker = false }) { Text("Cancel") }
            }
        )
    }

    if (showFinishTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = state.expectedFinishHour,
            initialMinute = state.expectedFinishMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showFinishTimePicker = false },
            title = { Text("Select Expected Finish Time") },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateExpectedFinishTime(timePickerState.hour, timePickerState.minute)
                        showFinishTimePicker = false
                    },
                    modifier = Modifier.testTag("confirm_create_finish_time_button")
                ) {
                    Text("Set Finish Time")
                }
            },
            dismissButton = {
                TextButton(onClick = { showFinishTimePicker = false }) { Text("Cancel") }
            }
        )
    }

    if (showMyMapsDialog) {
        ImportMyMapsDialog(
            isLoading = state.isParsingGpx,
            onDismiss = { showMyMapsDialog = false },
            onImport = { url ->
                viewModel.importGoogleMyMapsUrl(url) {
                    showMyMapsDialog = false
                }
            }
        )
    }

    if (showSuggestedSpotsSheet) {
        CreatePlanSuggestedSpotsSheet(
            suggestions = state.suggestedOptions,
            selectedCount = state.previewSpots.size,
            hasCustomSpotEdits = state.hasCustomSpotEdits,
            useMiles = state.useMiles,
            onToggleSpot = viewModel::toggleBuilderSuggestedSpot,
            onResetToAuto = viewModel::resetBuilderSpotsToAuto,
            onDismiss = { showSuggestedSpotsSheet = false }
        )
    }
}

@Composable
private fun ImportMyMapsDialog(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onImport: (String) -> Unit
) {
    var mapUrl by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Google My Maps") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paste a race organizer's public Google My Maps link (containing ?mid=...) to pull the exact route line and course markers automatically.",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = mapUrl,
                    onValueChange = { mapUrl = it.take(500) },
                    label = { Text("Google My Maps URL") },
                    placeholder = { Text("https://www.google.com/maps/d/...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_maps_url_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onImport(mapUrl) },
                enabled = mapUrl.trim().isNotEmpty() && !isLoading,
                modifier = Modifier.testTag("confirm_my_maps_import_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Import Course")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun PresetCourseCard(
    course: PresetCourse,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .width(215.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("preset_course_${course.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = course.city.uppercase(),
                style = MilepostTextStyles.EditorialKicker,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = course.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = course.editionNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
