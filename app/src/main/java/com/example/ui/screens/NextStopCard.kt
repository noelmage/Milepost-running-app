package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.ComputedSpotSchedule
import com.example.domain.CrewMember
import com.example.domain.DepartureAction
import com.example.domain.RaceFormatters
import com.example.domain.SplitCheckIn
import com.example.domain.TravelMode
import com.example.domain.ViewingSpotOptimizer
import com.example.domain.departure
import com.example.ui.components.MapsNavigationHelper
import com.example.viewmodel.RaceDayBundle

private fun coverage(item: ComputedSpotSchedule, uid: String): String {
    val crew = item.crewCoverage
    val others = crew.checkedInMembers.filterNot { it.id == uid }
    val assigned = crew.attendingMembers.filter {
        it.id != uid && it.assignedSpotId == item.spot.id && !it.isCheckedInAt(item.spot.id) && it.status != "DONE"
    }
    fun names(members: List<CrewMember>) =
        members.take(2).joinToString { it.displayName.ifBlank { "Crew member" } } +
            if (members.size > 2) " +" + (members.size - 2) else ""
    return buildList {
        if (crew.checkedInMembers.any { it.id == uid }) add("You checked in")
        add(if (others.isEmpty()) "No other check-ins" else names(others) + " checked in")
        if (assigned.isNotEmpty()) add(names(assigned) + " assigned")
        if (crew.skippingMembers.isNotEmpty()) add(crew.skippingMembers.size.toString() + " skipping")
    }.joinToString(" · ")
}

private fun evidence(split: SplitCheckIn, bundle: RaceDayBundle): String {
    val time = split.observedAtEpochMillis.takeIf { it > 0 }
        ?: (bundle.raceStartEpochMillis + split.elapsedSeconds * 1000L)
    val age = bundle.decisionNowMillis?.let { (it - time).floorDiv(60_000L) } ?: -1L
    return RaceFormatters.formatDistance(split.distanceKm, bundle.plan.useMiles) +
        " at " + RaceFormatters.formatClockTime(time) + when {
            age < 0 -> ""
            age == 0L -> " · just now"
            else -> " · $age min ago"
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NextStopCard(
    bundle: RaceDayBundle,
    isBusy: Boolean,
    onCheckIn: (String, String, Boolean) -> Unit,
    onSkip: (String) -> Unit
) {
    val target = bundle.telemetry.nextSpot
    if (target == null) {
        Text("No upcoming viewing stops on your route.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    val plan = bundle.plan
    val schedule = bundle.schedule
    val index = schedule.indexOf(target)
    val spot = target.spot
    val preview = bundle.telemetry.previewModeActive
    val checkIn = schedule.find { bundle.myCrewEntry?.isCheckedInAt(it.spot.id) == true }
    val automatic = checkIn ?: schedule.take(index).lastOrNull { !it.isSkippedByMe }
    var choice by rememberSaveable(plan.id, spot.id, checkIn?.spot?.id, preview) { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val origin = if (choice == "") null else schedule.find { it.spot.id == choice } ?: automatic
    val mode = if (origin?.isParkingStop == true) TravelMode.WALK else plan.parsedTravelMode()
    val now = bundle.decisionNowMillis
    val buffer = plan.arrivalBufferMinutes
    fun travelTo(stop: ComputedSpotSchedule): Int? = when {
        origin == null -> null
        origin == stop -> 0
        else -> ViewingSpotOptimizer.estimateTransfer(
            origin.spot.latitude, origin.spot.longitude, stop.spot.latitude, stop.spot.longitude,
            mode, plan.parsedTrafficLevel()
        ).totalMinutes
    }
    val travel = travelTo(target)
    val window = departure(target.runnerEtaEpochMillis, travel, buffer, now)
    val risk = window.action == DepartureAction.TIGHT || window.action == DepartureAction.SKIP
    val alternative = if (risk) schedule.drop(index + 1).firstOrNull {
        !it.isSkippedByMe && it.spot.isCheerStop() && !it.passedByRunner &&
            it.runnerEtaEpochMillis > target.runnerEtaEpochMillis &&
            (it == origin || (departure(it.runnerEtaEpochMillis, travelTo(it), buffer, now).spare ?: -1) >= 0)
    } else null
    val guidance = when (window.action) {
        DepartureAction.UNKNOWN -> "Check travel time"
        DepartureAction.STAY -> "Stay here"
        DepartureAction.PLAN -> "Plan your departure"
        DepartureAction.WAIT -> "Leave in ${window.spare} min"
        DepartureAction.GO -> window.spare?.takeIf { it > 0 }?.let { "Leave now · $it min to spare" } ?: "Leave now"
        DepartureAction.TIGHT -> "Leave now · buffer at risk"
        DepartureAction.SKIP -> "Likely late · consider skipping"
    }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().testTag("next_stop_card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                val title = if (preview) "REHEARSAL" else "NEXT STOP"
                Text(title + " · " + RaceFormatters.formatDistance(spot.distanceKm, plan.useMiles),
                    style = type.labelMedium, color = colors.onSurfaceVariant)
                Text(spot.name, style = type.titleLarge)
            }
            Column {
                Text("Runner ETA", style = type.labelMedium, color = colors.onSurfaceVariant)
                Text(RaceFormatters.formatClockTime(target.runnerEtaEpochMillis), style = type.titleMedium)
            }
        }
        Surface(
            color = if (risk) colors.errorContainer else colors.primaryContainer,
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(guidance, style = type.titleMedium)
                window.leave?.let { deadline ->
                    val late = window.spare?.takeIf { it < 0 }?.let { " · ${-it} min past deadline" }.orEmpty()
                    Text("Leave by ${RaceFormatters.formatClockTime(deadline)} · $travel min travel + $buffer min buffer$late",
                        style = type.bodyMedium)
                }
                if (origin == null) Text("Where are you starting? Choose a stop or check directions.", style = type.bodyMedium)
                if (alternative != null) {
                    val deadline = departure(alternative.runnerEtaEpochMillis, travelTo(alternative), buffer, now).leave
                    val detail = deadline?.let { " · leave by " + RaceFormatters.formatClockTime(it) } ?: " · stay here"
                    Text("Direct option · ${alternative.spot.name} · ETA ${RaceFormatters.formatClockTime(alternative.runnerEtaEpochMillis)}$detail",
                        style = type.labelLarge)
                }
                Box {
                    TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("next_stop_origin")) {
                        val label = when {
                            choice != null -> "From"
                            checkIn != null -> "Check-in"
                            else -> "Planned from"
                        }
                        val name = origin?.spot?.name ?: if (choice == "") "Somewhere else" else "Choose a stop"
                        Text("$label · $name  ▾", color = if (risk) colors.onErrorContainer else colors.onPrimaryContainer)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        schedule.forEach { item ->
                            DropdownMenuItem(text = { Text(item.spot.name) }, onClick = {
                                choice = item.spot.id.takeUnless { item == automatic }
                                expanded = false
                            })
                        }
                        DropdownMenuItem(text = { Text("Somewhere else") }, onClick = {
                            choice = ""
                            expanded = false
                        })
                    }
                }
            }
        }
        if (preview) {
            Text("Simulated clock · read-only", style = type.bodyMedium)
        } else {
            val local = bundle.telemetry.latestSplit?.takeIf { it.id in bundle.pendingSplitIds }
            val last = bundle.splits.filterNot { it.id in bundle.pendingSplitIds }.maxByOrNull { it.elapsedSeconds }
            if (local != null) Text("Awaiting confirmation · " + evidence(local, bundle), style = type.labelLarge)
            if (last != null) {
                Text("Last confirmed · " + evidence(last, bundle), style = type.bodyMedium)
            } else if (local == null) {
                Text("ETA based on target pace · no sightings yet", style = type.bodyMedium)
            }
            Text(coverage(target, bundle.currentUserId), style = type.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    MapsNavigationHelper.openInMaps(
                        context, spot.latitude, spot.longitude, spot.name,
                        address = plan.resolveSpotAddress(spot), travelMode = mode
                    )
                }) { Text("Directions") }
                OutlinedButton(onClick = { onCheckIn(spot.id, spot.name, checkIn == target) }, enabled = !isBusy) {
                    Text(if (checkIn == target) "Undo check-in" else "I'm here")
                }
                TextButton(onClick = { onSkip(spot.id) }, enabled = !isBusy) { Text("Skip for me") }
            }
        }
        HorizontalDivider()
    }
}
