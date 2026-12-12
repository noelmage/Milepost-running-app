package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.CheerPlan
import com.example.domain.ComputedSpotSchedule
import com.example.domain.RaceFormatters
import com.example.ui.theme.MilepostTextStyles
import java.util.Calendar
import kotlin.math.roundToLong

private const val FIVE_MINUTES_MS = 5 * 60_000L

fun suggestBreakStartEpochMillis(
    plan: CheerPlan,
    schedule: List<ComputedSpotSchedule>,
    afterSpotId: String?,
    stayMinutes: Int
): Long {
    val safeStay = stayMinutes.coerceIn(5, 240)
    val rawEpoch = if (afterSpotId.isNullOrBlank()) {
        val firstCheerEta = schedule.firstOrNull { it.spot.isCheerStop() }?.runnerEtaEpochMillis
            ?: plan.waveStartEpochMillis
        val beforeWave = plan.waveStartEpochMillis - (safeStay + 15) * 60_000L
        val beforeFirstCheer = firstCheerEta - (safeStay + plan.arrivalBufferMinutes + 15) * 60_000L
        minOf(beforeWave, beforeFirstCheer)
    } else {
        val anchor = schedule.firstOrNull { it.spot.id == afterSpotId }
        if (anchor != null) {
            anchor.runnerEtaEpochMillis + 10 * 60_000L
        } else {
            plan.waveStartEpochMillis + 30 * 60_000L
        }
    }
    val rounded = (rawEpoch.toDouble() / FIVE_MINUTES_MS).roundToLong() * FIVE_MINUTES_MS
    return rounded.coerceAtLeast(60_000L)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreakMeetupTimeCard(
    timeEpochMillis: Long,
    stayMinutes: Int,
    helperText: String? = null,
    onTimeChanged: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var showClockPicker by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth()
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
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Column {
                        Text("Meetup / Start Time", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = RaceFormatters.formatClockTime(timeEpochMillis),
                            style = MilepostTextStyles.TelemetryMedium,
                            modifier = Modifier.testTag("break_meetup_time_value")
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showClockPicker = true },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("break_pick_time_button")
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
                            onTimeChanged((timeEpochMillis + delta * 60_000L).coerceAtLeast(60_000L))
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("break_time_step_$delta")
                    ) {
                        Text(label, style = MilepostTextStyles.TelemetrySmall, maxLines = 1)
                    }
                }
            }

            val endEpoch = timeEpochMillis + stayMinutes.coerceAtLeast(5) * 60_000L
            Text(
                text = helperText ?: "Planned until ~${RaceFormatters.formatClockTime(endEpoch)} (${stayMinutes}m stay)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showClockPicker) {
        val cal = remember(timeEpochMillis) {
            Calendar.getInstance().apply { timeInMillis = timeEpochMillis }
        }
        val pickerState = rememberTimePickerState(
            initialHour = cal.get(Calendar.HOUR_OF_DAY),
            initialMinute = cal.get(Calendar.MINUTE),
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showClockPicker = false },
            title = { Text("Break Meetup Time") },
            text = { TimePicker(state = pickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updated = Calendar.getInstance().apply {
                            timeInMillis = timeEpochMillis
                            set(Calendar.HOUR_OF_DAY, pickerState.hour)
                            set(Calendar.MINUTE, pickerState.minute)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        onTimeChanged(updated.coerceAtLeast(60_000L))
                        showClockPicker = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Set Time")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClockPicker = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun EditBreakTimeDialog(
    spotName: String,
    currentEpochMillis: Long,
    stayMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    var draftEpoch by remember(currentEpochMillis) { mutableLongStateOf(currentEpochMillis) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adjust Meetup Time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = spotName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                BreakMeetupTimeCard(
                    timeEpochMillis = draftEpoch,
                    stayMinutes = stayMinutes,
                    onTimeChanged = { draftEpoch = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(draftEpoch) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_edit_break_time_button")
            ) {
                Text("Save Time")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}
