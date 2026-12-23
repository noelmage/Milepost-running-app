package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.domain.RaceTiming
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.CheerPlan
import com.example.domain.KM_PER_MILE
import com.example.domain.RaceFormatters
import com.example.domain.TrafficLevel
import com.example.domain.TravelMode
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.theme.MilepostTextStyles
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogSplitSheet(
    plan: CheerPlan,
    defaultDistanceKm: Double,
    clockKnown: Boolean,
    defaultElapsedSeconds: Int,
    onDismiss: () -> Unit,
    onSubmit: (distanceKm: Double, elapsedSeconds: Int, note: String) -> Unit
) {
    val maxKm = plan.totalDistanceKm.coerceAtLeast(1.0)
    var distanceKm by rememberSaveable { mutableDoubleStateOf(defaultDistanceKm.coerceIn(1.0, maxKm)) }
    val initialSeconds = rememberSaveable {
        RaceTiming.initialSeconds(defaultElapsedSeconds, distanceKm, plan.targetPaceSecPerKm)
    }
    var timeText by rememberSaveable { mutableStateOf(RaceFormatters.formatDurationHms(initialSeconds)) }
    var timeEdited by rememberSaveable { mutableStateOf(false) }
    val elapsedSeconds = RaceTiming.parseSeconds(timeText)
    var note by rememberSaveable { mutableStateOf("") }

    fun changeDistance(km: Double) {
        distanceKm = km
        if (defaultElapsedSeconds <= 0 && !timeEdited) {
            timeText = RaceFormatters.formatDurationHms(
                RaceTiming.initialSeconds(0, km, plan.targetPaceSecPerKm)
            )
        }
    }

    val quickMarkers = remember(plan.useMiles, maxKm) {
        if (plan.useMiles) {
            listOf(5.0, 10.0, 13.1, 16.0, 20.0, 23.0).map { it * KM_PER_MILE }.filter { it <= maxKm }
        } else {
            listOf(5.0, 10.0, 15.0, 21.1, 30.0, 35.0, 40.0).filter { it <= maxKm }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            Column {
                EditorialSectionKicker("Live Pace Recalibration")
                Text("Log Runner Split Check-In", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = if (clockKnown) {
                        "Enter elapsed time at the sighting. Future times use the save time."
                    } else {
                        "Saving records a sighting now and infers the start from the elapsed time."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Quick distance markers
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = distanceKm == plan.totalDistanceKm,
                    onClick = { changeDistance(plan.totalDistanceKm) },
                    label = { Text("Finish line") }
                )
                quickMarkers.forEach { kmMark ->
                    FilterChip(
                        selected = kotlin.math.abs(distanceKm - kmMark) < 0.4,
                        onClick = { changeDistance(kmMark) },
                        label = { Text(RaceFormatters.formatDistance(kmMark, plan.useMiles)) }
                    )
                }
            }

            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Course Distance", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = RaceFormatters.formatDistanceValue(distanceKm, plan.useMiles),
                        style = MilepostTextStyles.TelemetryMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = distanceKm.toFloat(),
                    onValueChange = { changeDistance(it.toDouble()) },
                    valueRange = 1f..maxKm.toFloat()
                )
            }

            Column {
                OutlinedTextField(
                    value = timeText,
                    onValueChange = {
                        timeEdited = true
                        timeText = it.take(8)
                    },
                    label = { Text("Elapsed race time (h:mm:ss)") },
                    isError = elapsedSeconds == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("split_elapsed_input")
                )
                Slider(
                    value = (elapsedSeconds ?: initialSeconds).toFloat(),
                    onValueChange = {
                        timeEdited = true
                        timeText = RaceFormatters.formatDurationHms(it.roundToInt())
                    },
                    valueRange = 1f..RaceTiming.MAX_SECONDS.toFloat()
                )
                if (elapsedSeconds == null) {
                    Text("Enter a time from 0:00:01 to 12:00:00.", color = MaterialTheme.colorScheme.error)
                } else {
                    val pace = (elapsedSeconds / distanceKm.coerceAtLeast(0.5)).roundToInt()
                    Text(
                        text = "Observed pace so far: ${RaceFormatters.formatPace(pace, plan.useMiles)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(140) },
                label = { Text("Sighting Note (Optional)") },
                placeholder = { Text("e.g. Smiling and waving, took water!") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("split_note_input")
            )

            Button(
                enabled = elapsedSeconds != null,
                onClick = { elapsedSeconds?.let { onSubmit(distanceKm, it, note) } },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("submit_split_button")
            ) {
                Text("Save Split & Recalculate ETAs")
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReoptimizeTrafficSheet(
    currentTravelMode: TravelMode,
    currentTrafficLevel: TrafficLevel,
    currentBufferMinutes: Int,
    onDismiss: () -> Unit,
    onApply: (TravelMode, TrafficLevel, Int) -> Unit
) {
    var mode by remember { mutableStateOf(currentTravelMode) }
    var traffic by remember { mutableStateOf(currentTrafficLevel) }
    var buffer by remember { mutableIntStateOf(currentBufferMinutes) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                EditorialSectionKicker("Dynamic Spot Solver")
                Text("Re-Optimize for Traffic & Pace", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "Adjust spectator transit mode or crowd congestion to regenerate feasible viewing spots using your runner's latest projected pace.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TravelMode.entries.forEach { option ->
                    FilterChip(
                        selected = mode == option,
                        onClick = { mode = option },
                        label = { Text(option.shortLabel) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Crowd Congestion Level", style = MaterialTheme.typography.titleSmall)
                TrafficLevel.entries.forEach { level ->
                    val selected = traffic == level
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { traffic = level }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(level.label, style = MaterialTheme.typography.labelLarge)
                                Text(level.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                text = "+${level.crossingPenaltyMinutes}m",
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }
            }

            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Arrival Safety Buffer", style = MaterialTheme.typography.titleSmall)
                    Text("$buffer min early", style = MilepostTextStyles.TelemetrySmall, color = MaterialTheme.colorScheme.secondary)
                }
                Slider(
                    value = buffer.toFloat(),
                    onValueChange = { buffer = it.roundToInt() },
                    valueRange = 5f..35f,
                    steps = 5
                )
            }

            Button(
                onClick = { onApply(mode, traffic, buffer) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("apply_reoptimize_button")
            ) {
                Text("Re-Calculate Optimal Viewing Spots")
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddCustomSpotSheet(
    plan: CheerPlan,
    initialDistanceKm: Double? = null,
    onDismiss: () -> Unit,
    onAdd: (name: String, distanceKm: Double, crowdNote: String, transitTip: String) -> Unit
) {
    val maxKm = plan.totalDistanceKm.coerceAtLeast(1.0)
    var name by remember { mutableStateOf("") }
    var distanceKm by remember(initialDistanceKm) {
        mutableDoubleStateOf((initialDistanceKm ?: (maxKm * 0.5)).coerceIn(0.5, maxKm))
    }
    var crowdNote by remember { mutableStateOf("") }
    var transitTip by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column {
                EditorialSectionKicker("Custom Milepost")
                Text("Pin a Meeting Point", style = MaterialTheme.typography.headlineSmall)
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(75) },
                label = { Text("Spot Name / Intersection") },
                placeholder = { Text("e.g. Coffee Corner by Mile 18") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_spot_name_input")
            )

            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Position Along Course", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = RaceFormatters.formatDistanceValue(distanceKm, plan.useMiles),
                        style = MilepostTextStyles.TelemetryMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = distanceKm.toFloat(),
                    onValueChange = { distanceKm = it.toDouble() },
                    valueRange = 0.5f..maxKm.toFloat()
                )
            }

            OutlinedTextField(
                value = crowdNote,
                onValueChange = { crowdNote = it.take(180) },
                label = { Text("Side of Road / Landmark Note") },
                placeholder = { Text("e.g. Right side in front of the library steps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = transitTip,
                onValueChange = { transitTip = it.take(180) },
                label = { Text("Transit / Walking Tip") },
                placeholder = { Text("e.g. Exit south stairs at Main St Station") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = { onAdd(name, distanceKm, crowdNote, transitTip) },
                enabled = name.trim().isNotEmpty(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("confirm_add_spot_button")
            ) {
                Text("Add Viewing Spot")
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
