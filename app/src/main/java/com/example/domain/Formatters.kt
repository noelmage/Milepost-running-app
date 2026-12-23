package com.example.domain

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

object RaceFormatters {

    // SimpleDateFormat is mutable. Reuse it only on its own thread and refresh
    // it when the phone changes locale or time zone during a race.
    private class Formats(val locale: Locale, val zone: TimeZone) {
        val clock = SimpleDateFormat("h:mm a", locale).apply { timeZone = zone }
        val dateTime = SimpleDateFormat("EEE, MMM d · h:mm a", locale).apply { timeZone = zone }
    }

    private val localFormats = ThreadLocal<Formats>()

    private fun formats(): Formats {
        val locale = Locale.getDefault()
        val zone = TimeZone.getDefault()
        val cached = localFormats.get()
        if (cached != null && cached.locale == locale && cached.zone == zone) return cached
        return Formats(locale, zone).also { localFormats.set(it) }
    }

    fun formatClockTime(epochMillis: Long): String = formats().clock.format(Date(epochMillis))

    fun formatRaceDate(epochMillis: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM)
        .format(Date(epochMillis))

    fun formatDateTime(epochMillis: Long): String = formats().dateTime.format(Date(epochMillis))

    fun formatDurationHms(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    }

    fun formatPace(secPerKm: Int, useMiles: Boolean): String {
        val unitSec = if (useMiles) (secPerKm * KM_PER_MILE).roundToInt() else secPerKm
        val mins = unitSec / 60
        val secs = unitSec % 60
        val unit = if (useMiles) "/mi" else "/km"
        return String.format(Locale.US, "%d:%02d%s", mins, secs, unit)
    }

    fun formatPaceDelta(deltaSecPerKm: Int, useMiles: Boolean): String {
        val unitDelta = if (useMiles) (deltaSecPerKm * KM_PER_MILE).roundToInt() else deltaSecPerKm
        if (abs(unitDelta) < 2) return "On Goal Pace"
        val sign = if (unitDelta > 0) "+" else "-"
        val absSec = abs(unitDelta)
        val unit = if (useMiles) "/mi" else "/km"
        return if (absSec >= 60) {
            String.format(Locale.US, "%s%d:%02d%s", sign, absSec / 60, absSec % 60, unit)
        } else {
            String.format(Locale.US, "%s%ds%s", sign, absSec, unit)
        }
    }

    fun formatDistance(km: Double, useMiles: Boolean): String {
        return if (useMiles) {
            val miles = km / KM_PER_MILE
            String.format(Locale.US, "Mi %.1f", miles)
        } else {
            String.format(Locale.US, "%.1f km", km)
        }
    }

    fun formatDistanceValue(km: Double, useMiles: Boolean): String {
        return if (useMiles) {
            String.format(Locale.US, "%.1f mi", km / KM_PER_MILE)
        } else {
            String.format(Locale.US, "%.1f km", km)
        }
    }

    fun buildShareableItineraryText(
        plan: CheerPlan,
        schedule: List<ComputedSpotSchedule>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("MILEPOST CHEER PLAN — ${plan.raceName}")
        val bibPart = if (plan.runnerBib.isNotBlank()) " (Bib #${plan.runnerBib})" else ""
        sb.appendLine("Runner: ${plan.runnerName}$bibPart")
        sb.appendLine("Wave: ${formatDateTime(plan.waveStartEpochMillis)} | Target Pace: ${formatPace(plan.targetPaceSecPerKm, plan.useMiles)}")
        sb.appendLine("Crew Join Code: ${plan.shareCode}")
        sb.appendLine()
        sb.appendLine("Viewing Stations:")
        schedule.forEachIndexed { idx, item ->
            val skipTag = if (item.isSkippedByMe) " [Skipped by me]" else ""
            if (item.isParkingStop) {
                val parkByText = item.parkByEpochMillis?.let { "Park by ${formatClockTime(it)}" } ?: "Parking Stop"
                val walkPart = item.parkingWalkMinutes?.let { mins ->
                    val target = item.nextAttendedCheerSpotName?.let { " to $it" }.orEmpty()
                    " · ${mins}m walk$target"
                }.orEmpty()
                sb.appendLine(
                    "${idx + 1}. [Parking] ${item.spot.name} — $parkByText$walkPart$skipTag"
                )
                if (item.spot.address.isNotBlank()) {
                    sb.appendLine("   Address: ${item.spot.address}")
                }
                if (item.previousAttendedSpotName != null && item.recommendedLeavePrevEpochMillis != null && !item.isSkippedByMe) {
                    sb.appendLine(
                        "   Leave ${item.previousAttendedSpotName} by ${formatClockTime(item.recommendedLeavePrevEpochMillis)} (${item.feasibility.label})"
                    )
                }
            } else if (item.isBreakStop) {
                val catLabel = item.spot.parsedBreakCategory()?.shortLabel ?: "Break"
                val arriveText = item.breakArriveEpochMillis?.let {
                    if (item.spot.hasExplicitBreakTime()) "Meet at ${formatClockTime(it)}"
                    else "Arrive ~${formatClockTime(it)}"
                } ?: "Break Stop"
                sb.appendLine(
                    "${idx + 1}. [$catLabel Break] ${item.spot.name} — $arriveText (Stay ${item.spot.plannedStayMinutes}m)$skipTag"
                )
                item.recommendedLeavePrevEpochMillis?.let { leaveEpoch ->
                    val nextLabel = item.nextAttendedCheerSpotName?.let { " for $it" }.orEmpty()
                    sb.appendLine("   Leave break by ${formatClockTime(leaveEpoch)}$nextLabel")
                }
            } else {
                sb.appendLine(
                    "${idx + 1}. ${item.spot.name} (${formatDistance(item.spot.distanceKm, plan.useMiles)}) — ETA ${formatClockTime(item.runnerEtaEpochMillis)}$skipTag"
                )
                if (item.spot.address.isNotBlank()) {
                    sb.appendLine("   Address: ${item.spot.address}")
                }
                val leaveEpoch = item.recommendedLeavePrevEpochMillis
                if (leaveEpoch != null && !item.isSkippedByMe) {
                    val verb = when {
                        item.inboundFromParking -> "Walk from parking by"
                        item.estimatedTransferMinutes == 0 -> "Arrive by"
                        else -> "Leave by"
                    }
                    val transferPart = if (item.estimatedTransferMinutes > 0) {
                        " (${item.baseTransitMinutes}m move + ${item.congestionDelayMinutes}m crowd · ${item.feasibility.label})"
                    } else {
                        ""
                    }
                    sb.appendLine("   $verb ${formatClockTime(leaveEpoch)}$transferPart")
                }
            }
            if (item.spot.crowdNote.isNotBlank()) {
                sb.appendLine("   Spot: ${item.spot.crowdNote}")
            }
            if (item.spot.transitTip.isNotBlank()) {
                sb.appendLine("   Transit: ${item.spot.transitTip}")
            }
        }
        sb.appendLine()
        sb.append("Open Milepost and enter code ${plan.shareCode} to track live splits and coordinate spots together!")
        return sb.toString()
    }
}
