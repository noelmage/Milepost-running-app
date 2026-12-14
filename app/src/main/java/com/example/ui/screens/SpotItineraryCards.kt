package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.BreakCategory
import com.example.domain.ComputedSpotSchedule
import com.example.domain.CrewMember
import com.example.domain.CrewSpotCoverage
import com.example.domain.RaceFormatters
import com.example.domain.SplitCheckIn
import com.example.ui.components.FeasibilityBadge
import com.example.ui.components.MilepostMedallion
import com.example.ui.theme.MilepostTextStyles
import com.example.ui.theme.OnParkingBlueContainerDark
import com.example.ui.theme.OnParkingBlueContainerLight
import com.example.ui.theme.ParkingBlueContainerDark
import com.example.ui.theme.ParkingBlueContainerLight
import com.example.ui.theme.ParkingBlueDark
import com.example.ui.theme.ParkingBlueLight

@Composable
fun ViewingSpotGuidebookCard(
    index: Int,
    item: ComputedSpotSchedule,
    useMiles: Boolean,
    selected: Boolean,
    assignedCrew: List<CrewMember>,
    canModify: Boolean,
    checkedInHere: Boolean,
    checkInEnabled: Boolean,
    clockRunning: Boolean,
    matchingSplit: SplitCheckIn?,
    canUndoSplit: Boolean,
    onSelect: () -> Unit,
    onNavigateMaps: () -> Unit,
    onCheckInHere: () -> Unit,
    onToggleSkip: () -> Unit,
    onJustPassed: () -> Unit,
    onUndoSplit: () -> Unit,
    onEditBreakTime: () -> Unit = {},
    onRemove: () -> Unit,
    reorderMode: Boolean = false,
    schedulePosition: Int = 0,
    totalStopsCount: Int = 1,
    onMoveUp: () -> Unit = {},
    onMoveDown: () -> Unit = {},
    displayAddress: String = item.spot.address
) {
    if (item.isParkingStop) {
        ParkingStopGuidebookCard(
            item = item,
            useMiles = useMiles,
            selected = selected,
            assignedCrew = assignedCrew,
            canModify = canModify,
            checkedInHere = checkedInHere,
            actionsEnabled = checkInEnabled,
            onSelect = onSelect,
            onNavigateDrive = onNavigateMaps,
            onCheckInHere = onCheckInHere,
            onToggleSkip = onToggleSkip,
            onRemove = onRemove,
            reorderMode = reorderMode,
            schedulePosition = schedulePosition,
            totalStopsCount = totalStopsCount,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown
        )
        return
    }

    if (item.isBreakStop) {
        BreakStopGuidebookCard(
            item = item,
            selected = selected,
            canModify = canModify,
            actionsEnabled = checkInEnabled,
            onSelect = onSelect,
            onNavigateMaps = onNavigateMaps,
            onToggleSkip = onToggleSkip,
            onEditBreakTime = onEditBreakTime,
            onRemove = onRemove,
            reorderMode = reorderMode,
            schedulePosition = schedulePosition,
            totalStopsCount = totalStopsCount,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown
        )
        return
    }

    if (item.isSkippedByMe) {
        SkippedCheerSpotCard(
            index = index,
            item = item,
            useMiles = useMiles,
            selected = selected,
            actionsEnabled = checkInEnabled,
            onSelect = onSelect,
            onAttend = onToggleSkip,
            reorderMode = reorderMode,
            schedulePosition = schedulePosition,
            totalStopsCount = totalStopsCount,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown
        )
        return
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect)
            .testTag("spot_card_${item.spot.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (reorderMode) {
                SpotReorderControlsBar(
                    position = schedulePosition,
                    totalCount = totalStopsCount,
                    enabled = checkInEnabled,
                    spotId = item.spot.id,
                    spotName = item.spot.name,
                    onMoveUp = onMoveUp,
                    onMoveDown = onMoveDown
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                MilepostMedallion(
                    number = index + 1,
                    selected = selected,
                    passed = item.passedByRunner
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.spot.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${RaceFormatters.formatDistance(item.spot.distanceKm, useMiles)} · Split ${RaceFormatters.formatDurationHms(item.runnerElapsedSeconds)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val shownAddress = displayAddress.trim().ifBlank { item.spot.address.trim() }
                    if (shownAddress.isNotBlank() && !shownAddress.equals(item.spot.name, ignoreCase = true)) {
                        Text(
                            text = shownAddress,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = RaceFormatters.formatClockTime(item.runnerEtaEpochMillis),
                        style = MilepostTextStyles.TelemetryMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (item.passedByRunner) "PASSED" else "RUNNER ETA",
                        style = MilepostTextStyles.EditorialKicker,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Feasibility & personal transfer timing breakdown
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FeasibilityBadge(
                    rating = item.feasibility,
                    marginMinutes = item.marginMinutes
                )
                if (item.previousAttendedSpotName != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        val legLabel = if (item.inboundFromParking) {
                            "${item.estimatedTransferMinutes}m walk from parking"
                        } else {
                            "${item.baseTransitMinutes}m move + ${item.congestionDelayMinutes}m crowd"
                        }
                        Text(
                            text = legLabel,
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val leaveAt = item.recommendedLeavePrevEpochMillis
                        if (leaveAt != null) {
                            val leaveVerb = if (item.inboundFromParking) "Walk from" else "Leave"
                            Text(
                                text = "$leaveVerb ${item.previousAttendedSpotName.take(16)} by ${RaceFormatters.formatClockTime(leaveAt)}",
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (item.recommendedLeavePrevEpochMillis != null) {
                    Text(
                        text = "Arrive by ${RaceFormatters.formatClockTime(item.recommendedLeavePrevEpochMillis)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            // Crew coverage row (attending, skipping, or uncovered alert)
            CrewCoverageRow(
                coverage = item.crewCoverage,
                assignedCrew = assignedCrew,
                spotId = item.spot.id,
                isBreakStop = false
            )

            if (item.spot.crowdNote.isNotBlank() || item.spot.transitTip.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (item.spot.crowdNote.isNotBlank()) {
                            Text(
                                text = item.spot.crowdNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (item.spot.transitTip.isNotBlank()) {
                            Text(
                                text = "Transit: ${item.spot.transitTip}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigateMaps,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("navigate_maps_${item.spot.id}")
                ) {
                    Icon(Icons.Filled.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Maps", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }

                OutlinedButton(
                    onClick = onCheckInHere,
                    enabled = checkInEnabled,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("check_in_spot_${item.spot.id}")
                ) {
                    if (!checkedInHere) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        if (checkedInHere) "Undo" else "I'm Here",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }

                IconButton(
                    onClick = onToggleSkip,
                    enabled = checkInEnabled,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("skip_spot_button_${item.spot.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.VisibilityOff,
                        contentDescription = "Skip ${item.spot.name} for my route",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (canModify) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Remove viewing spot",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            JustPassedSpotActionButton(
                canModify = canModify,
                passedByRunner = item.passedByRunner,
                clockRunning = clockRunning,
                matchingSplit = matchingSplit,
                canUndoSplit = canUndoSplit,
                enabled = checkInEnabled,
                onJustPassed = onJustPassed,
                onUndoSplit = onUndoSplit,
                testTag = "just_passed_spot_${item.spot.id}"
            )
        }
    }
}

@Composable
private fun SkippedCheerSpotCard(
    index: Int,
    item: ComputedSpotSchedule,
    useMiles: Boolean,
    selected: Boolean,
    actionsEnabled: Boolean,
    onSelect: () -> Unit,
    onAttend: () -> Unit,
    reorderMode: Boolean,
    schedulePosition: Int,
    totalStopsCount: Int,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect)
            .testTag("spot_card_${item.spot.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (reorderMode) {
                SpotReorderControlsBar(
                    position = schedulePosition,
                    totalCount = totalStopsCount,
                    enabled = actionsEnabled,
                    spotId = item.spot.id,
                    spotName = item.spot.name,
                    onMoveUp = onMoveUp,
                    onMoveDown = onMoveDown
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MilepostMedallion(number = index + 1, selected = false, passed = true)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.spot.name,
                        style = MaterialTheme.typography.titleSmall.copy(textDecoration = TextDecoration.LineThrough),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Skipped by you · ${RaceFormatters.formatDistance(item.spot.distanceKm, useMiles)} · ETA ${RaceFormatters.formatClockTime(item.runnerEtaEpochMillis)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onAttend,
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("skip_spot_button_${item.spot.id}")
                ) {
                    Icon(Icons.Filled.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Attend", style = MaterialTheme.typography.labelLarge)
                }
            }

            CrewCoverageRow(
                coverage = item.crewCoverage,
                assignedCrew = emptyList(),
                spotId = item.spot.id,
                isBreakStop = false
            )
        }
    }
}

@Composable
private fun BreakStopGuidebookCard(
    item: ComputedSpotSchedule,
    selected: Boolean,
    canModify: Boolean,
    actionsEnabled: Boolean,
    onSelect: () -> Unit,
    onNavigateMaps: () -> Unit,
    onToggleSkip: () -> Unit,
    onEditBreakTime: () -> Unit,
    onRemove: () -> Unit,
    reorderMode: Boolean,
    schedulePosition: Int,
    totalStopsCount: Int,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val category = item.spot.parsedBreakCategory() ?: BreakCategory.REGROUP
    val stayMins = item.spot.plannedStayMinutes.coerceAtLeast(5)
    val hasExplicitTime = item.spot.hasExplicitBreakTime()

    if (item.isSkippedByMe) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onSelect)
                .testTag("spot_card_${item.spot.id}")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (reorderMode) {
                    SpotReorderControlsBar(
                        position = schedulePosition,
                        totalCount = totalStopsCount,
                        enabled = actionsEnabled,
                        spotId = item.spot.id,
                        spotName = item.spot.name,
                        onMoveUp = onMoveUp,
                        onMoveDown = onMoveDown
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = breakCategoryIcon(category),
                            contentDescription = category.label,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.spot.name,
                            style = MaterialTheme.typography.titleSmall.copy(textDecoration = TextDecoration.LineThrough),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${category.label} break · Skipped by you",
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleSkip,
                        enabled = actionsEnabled,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("skip_spot_button_${item.spot.id}")
                    ) {
                        Text("Join", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        return
    }

    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.32f),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect)
            .testTag("spot_card_${item.spot.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (reorderMode) {
                SpotReorderControlsBar(
                    position = schedulePosition,
                    totalCount = totalStopsCount,
                    enabled = actionsEnabled,
                    spotId = item.spot.id,
                    spotName = item.spot.name,
                    onMoveUp = onMoveUp,
                    onMoveDown = onMoveDown
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.tertiaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = breakCategoryIcon(category),
                        contentDescription = category.label,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${category.label.uppercase()} BREAK · ${stayMins}M STAY",
                        style = MilepostTextStyles.EditorialKicker,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = item.spot.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                val leaveBy = item.recommendedLeavePrevEpochMillis
                Column(horizontalAlignment = Alignment.End) {
                    if (leaveBy != null) {
                        Text(
                            text = RaceFormatters.formatClockTime(leaveBy),
                            style = MilepostTextStyles.TelemetryMedium,
                            color = if (item.breakExceedsWindow) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = "LEAVE BY",
                            style = MilepostTextStyles.EditorialKicker,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (item.breakArriveEpochMillis != null) {
                        Text(
                            text = RaceFormatters.formatClockTime(item.breakArriveEpochMillis),
                            style = MilepostTextStyles.TelemetryMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = if (hasExplicitTime) "MEET AT" else "ARRIVE",
                            style = MilepostTextStyles.EditorialKicker,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Timing summary pill
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp)
                    )
                    val timingLine = buildString {
                        item.breakArriveEpochMillis?.let {
                            if (hasExplicitTime) {
                                append("Meet at ${RaceFormatters.formatClockTime(it)}")
                            } else {
                                append("Arrive ~${RaceFormatters.formatClockTime(it)}")
                            }
                        } ?: append("Planned ${stayMins}m hangout")
                        if (item.nextAttendedCheerSpotName != null && item.recommendedLeavePrevEpochMillis != null) {
                            append(" · Leave by ${RaceFormatters.formatClockTime(item.recommendedLeavePrevEpochMillis)} for ${item.nextAttendedCheerSpotName}")
                        } else {
                            append(" · Post-race hangout (no next cheer deadline)")
                        }
                    }
                    Text(
                        text = timingLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (item.breakExceedsWindow && item.nextAttendedCheerSpotName != null) {
                val avail = item.breakAvailableMinutes ?: 0
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = "Tight break window warning",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (avail > 0) {
                                "Tight window: ~${avail}m available (shorter than ${stayMins}m planned) before heading to ${item.nextAttendedCheerSpotName}."
                            } else {
                                "Not enough gap for a break before ${item.nextAttendedCheerSpotName} — shorten stay or skip a stop."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (item.spot.crowdNote.isNotBlank()) {
                Text(
                    text = item.spot.crowdNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            CrewCoverageRow(
                coverage = item.crewCoverage,
                assignedCrew = emptyList(),
                spotId = item.spot.id,
                isBreakStop = true
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigateMaps,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("navigate_maps_${item.spot.id}")
                ) {
                    Icon(Icons.Filled.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Navigate", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onToggleSkip,
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("skip_spot_button_${item.spot.id}")
                ) {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Skip", style = MaterialTheme.typography.labelLarge)
                }

                if (canModify) {
                    IconButton(
                        onClick = onEditBreakTime,
                        enabled = actionsEnabled,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("edit_break_time_${item.spot.id}")
                    ) {
                        Icon(
                            Icons.Filled.Schedule,
                            contentDescription = "Adjust meetup time for ${item.spot.name}",
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Remove break stop",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ParkingStopGuidebookCard(
    item: ComputedSpotSchedule,
    useMiles: Boolean,
    selected: Boolean,
    assignedCrew: List<CrewMember>,
    canModify: Boolean,
    checkedInHere: Boolean,
    actionsEnabled: Boolean,
    onSelect: () -> Unit,
    onNavigateDrive: () -> Unit,
    onCheckInHere: () -> Unit,
    onToggleSkip: () -> Unit,
    onRemove: () -> Unit,
    reorderMode: Boolean,
    schedulePosition: Int,
    totalStopsCount: Int,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.3f
    val parkingAccent = if (isDark) ParkingBlueDark else ParkingBlueLight
    val parkingContainer = if (isDark) ParkingBlueContainerDark else ParkingBlueContainerLight
    val onParkingContainer = if (isDark) OnParkingBlueContainerDark else OnParkingBlueContainerLight

    if (item.isSkippedByMe) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onSelect)
                .testTag("spot_card_${item.spot.id}")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (reorderMode) {
                    SpotReorderControlsBar(
                        position = schedulePosition,
                        totalCount = totalStopsCount,
                        enabled = actionsEnabled,
                        spotId = item.spot.id,
                        spotName = item.spot.name,
                        onMoveUp = onMoveUp,
                        onMoveDown = onMoveDown
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "P",
                            style = MilepostTextStyles.TelemetryMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.spot.name,
                            style = MaterialTheme.typography.titleSmall.copy(textDecoration = TextDecoration.LineThrough),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Parking pin · Skipped by you",
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onToggleSkip,
                        enabled = actionsEnabled,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("skip_spot_button_${item.spot.id}")
                    ) {
                        Text("Use", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        return
    }

    Surface(
        color = parkingContainer.copy(alpha = if (isDark) 0.42f else 0.48f),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) parkingAccent else parkingAccent.copy(alpha = 0.42f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onSelect)
            .testTag("spot_card_${item.spot.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (reorderMode) {
                SpotReorderControlsBar(
                    position = schedulePosition,
                    totalCount = totalStopsCount,
                    enabled = actionsEnabled,
                    spotId = item.spot.id,
                    spotName = item.spot.name,
                    onMoveUp = onMoveUp,
                    onMoveDown = onMoveDown
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(parkingAccent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.LocalParking,
                        contentDescription = "Parking stop",
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "PARKING PIN · NEAR ${RaceFormatters.formatDistance(item.spot.distanceKm, useMiles).uppercase()}",
                        style = MilepostTextStyles.EditorialKicker,
                        color = parkingAccent
                    )
                    Text(
                        text = item.spot.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (item.spot.address.isNotBlank() && !item.spot.address.equals(item.spot.name, ignoreCase = true)) {
                        Text(
                            text = item.spot.address,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val parkBy = item.parkByEpochMillis
                if (parkBy != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = RaceFormatters.formatClockTime(parkBy),
                            style = MilepostTextStyles.TelemetryMedium,
                            color = parkingAccent
                        )
                        Text(
                            text = "PARK BY",
                            style = MilepostTextStyles.EditorialKicker,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Feasibility & Leave By with parking walk time folded in
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FeasibilityBadge(
                    rating = item.feasibility,
                    marginMinutes = item.marginMinutes
                )
                val leavePrev = item.recommendedLeavePrevEpochMillis
                if (item.previousAttendedSpotName != null && leavePrev != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${item.estimatedTransferMinutes}m travel + ${item.parkingWalkMinutes ?: 0}m walk",
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Leave ${item.previousAttendedSpotName.take(16)} by ${RaceFormatters.formatClockTime(leavePrev)}",
                            style = MilepostTextStyles.TelemetrySmall,
                            color = parkingAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Walk-to-cheer summary pill
            val walkMins = item.parkingWalkMinutes
            val nextCheerName = item.nextAttendedCheerSpotName
            if (walkMins != null && nextCheerName != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                            contentDescription = null,
                            tint = parkingAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        val distPart = item.parkingWalkDistanceKm?.let { km ->
                            " (${RaceFormatters.formatDistanceValue(km, useMiles)})"
                        }.orEmpty()
                        Text(
                            text = "~${walkMins} min walk$distPart to $nextCheerName · included in Leave By margin",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (item.spot.crowdNote.isNotBlank()) {
                Text(
                    text = item.spot.crowdNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = onParkingContainer
                )
            }

            CrewCoverageRow(
                coverage = item.crewCoverage,
                assignedCrew = assignedCrew,
                spotId = item.spot.id,
                isBreakStop = true
            )

            HorizontalDivider(color = parkingAccent.copy(alpha = 0.22f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigateDrive,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = parkingAccent,
                        contentColor = MaterialTheme.colorScheme.surface
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("navigate_drive_${item.spot.id}")
                ) {
                    Icon(Icons.Filled.DirectionsCar, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Drive", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }

                OutlinedButton(
                    onClick = onCheckInHere,
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("check_in_spot_${item.spot.id}")
                ) {
                    if (!checkedInHere) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = if (checkedInHere) "Undo" else "Parked",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }

                IconButton(
                    onClick = onToggleSkip,
                    enabled = actionsEnabled,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("skip_spot_button_${item.spot.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.VisibilityOff,
                        contentDescription = "Skip ${item.spot.name} parking stop",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (canModify) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Remove parking stop",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotReorderControlsBar(
    position: Int,
    totalCount: Int,
    enabled: Boolean,
    spotId: String,
    spotName: String,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "STOP #${position + 1} OF $totalCount",
                style = MilepostTextStyles.EditorialKicker,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = enabled && position > 0,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("move_spot_up_$spotId")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ArrowUpward,
                        contentDescription = "Move $spotName earlier in itinerary",
                        tint = if (enabled && position > 0) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = enabled && position < totalCount - 1,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("move_spot_down_$spotId")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ArrowDownward,
                        contentDescription = "Move $spotName later in itinerary",
                        tint = if (enabled && position < totalCount - 1) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CrewCoverageRow(
    coverage: CrewSpotCoverage,
    assignedCrew: List<CrewMember>,
    spotId: String,
    isBreakStop: Boolean
) {
    val hasCrewInfo = coverage.isUncovered || coverage.attendingMembers.isNotEmpty() ||
        coverage.skippingMembers.isNotEmpty() || assignedCrew.isNotEmpty()
    if (!hasCrewInfo) return

    // Only clutter with coverage row when there are multiple crew members, someone skipped,
    // someone is explicitly checked in here, or the spot is uncovered.
    val showCoverage = coverage.isUncovered ||
        coverage.skippingMembers.isNotEmpty() ||
        assignedCrew.isNotEmpty() ||
        coverage.attendingMembers.size > 1
    if (!showCoverage) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!isBreakStop && coverage.isUncovered) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.testTag("uncovered_badge_$spotId")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Uncovered · Nobody attending",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }

        val assignedById = assignedCrew.associateBy { it.id }
        coverage.attendingMembers.forEach { member ->
            val checkedIn = assignedById[member.id]
            val firstName = member.displayName.substringBefore(" ").ifBlank { "Crew" }
            val label = if (checkedIn != null) {
                "$firstName · ${checkedIn.parsedStatus().label}"
            } else {
                "$firstName · Going"
            }
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(
                    text = label,
                    style = MilepostTextStyles.TelemetrySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        coverage.skippingMembers.forEach { member ->
            val firstName = member.displayName.substringBefore(" ").ifBlank { "Crew" }
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = "$firstName · Skipping",
                    style = MilepostTextStyles.TelemetrySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
fun JustPassedSpotActionButton(
    canModify: Boolean,
    passedByRunner: Boolean,
    clockRunning: Boolean,
    matchingSplit: SplitCheckIn?,
    canUndoSplit: Boolean,
    enabled: Boolean,
    onJustPassed: () -> Unit,
    onUndoSplit: () -> Unit,
    testTag: String
) {
    if (matchingSplit != null && canModify) {
        val elapsedLabel = RaceFormatters.formatDurationHms(matchingSplit.elapsedSeconds)
        OutlinedButton(
            onClick = onUndoSplit,
            enabled = enabled && canUndoSplit,
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = if (canUndoSplit) Icons.AutoMirrored.Filled.Undo else Icons.Filled.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (canUndoSplit) "Split Logged ($elapsedLabel) · Undo" else "Split Logged ($elapsedLabel)",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    } else if (canModify && !passedByRunner) {
        Button(
            onClick = onJustPassed,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag(testTag)
        ) {
            Icon(Icons.AutoMirrored.Filled.DirectionsRun, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (clockRunning) {
                    "${stringResource(R.string.just_passed_here)} · Log Split Now"
                } else {
                    "${stringResource(R.string.just_passed_here)} · Start Clock & Log"
                },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
