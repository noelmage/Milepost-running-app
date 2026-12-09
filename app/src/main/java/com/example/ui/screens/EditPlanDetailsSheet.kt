package com.example.ui.screens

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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.CheerPlan
import com.example.domain.RaceFormatters
import com.example.ui.components.DistanceUnitToggle
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.theme.MilepostTextStyles
import java.util.Calendar
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditPlanDetailsSheet(
    plan: CheerPlan,
    isOrganizer: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        raceName: String,
        runnerName: String,
        runnerBib: String,
        waveStartEpochMillis: Long?,
        targetPaceSecPerKm: Int,
        useMiles: Boolean
    ) -> Unit
) {
    val canEditStartTime = !plan.startTimeSetBySplit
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
        mutableIntStateOf(plan.targetPaceSecPerKm.coerceIn(200, 510))
    }
    var useMiles by remember(plan.id) { mutableStateOf(plan.useMiles) }
    var showTimePicker by remember { mutableStateOf(false) }

    val computedWaveEpochMillis = remember(initialCalendar, waveHour, waveMinute) {
        (initialCalendar.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, waveHour)
            set(Calendar.MINUTE, waveMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    val projectedFinishSeconds = remember(plan.totalDistanceKm, targetPaceSecPerKm) {
        (plan.totalDistanceKm * targetPaceSecPerKm).roundToInt()
    }

    fun nudgeWaveMinutes(delta: Int) {
        val total = (waveHour * 60 + waveMinute + delta).coerceIn(0, 23 * 60 + 59)
        waveHour = total / 60
        waveMinute = total % 60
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
                    if (!canEditStartTime) {
                        Text("The race clock started with the first split.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (isOrganizer) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Target Pace & Units",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        DistanceUnitToggle(
                            useMiles = useMiles,
                            onToggle = { useMiles = it }
                        )
                    }

                    Text(
                        text = "${RaceFormatters.formatPace(targetPaceSecPerKm, useMiles)} · Projected finish ${RaceFormatters.formatDurationHms(projectedFinishSeconds)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Slider(
                        value = targetPaceSecPerKm.toFloat(),
                        onValueChange = { targetPaceSecPerKm = it.roundToInt() },
                        valueRange = 200f..510f,
                        modifier = Modifier.testTag("edit_target_pace_slider")
                    )
                }
            }

            val canSave = if (isOrganizer) raceName.isNotBlank() && runnerName.isNotBlank() else canEditStartTime
            Button(
                onClick = {
                    onSave(
                        raceName,
                        runnerName,
                        runnerBib,
                        computedWaveEpochMillis.takeIf { canEditStartTime },
                        targetPaceSecPerKm,
                        useMiles
                    )
                },
                enabled = canSave,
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
}
