package com.example.alerts

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.example.MainActivity
import com.example.R
import com.example.domain.CheerPlan
import com.example.domain.ComputedSpotSchedule
import com.example.domain.RaceFormatters
import kotlin.math.abs

data class AlertsSyncSummary(
    val enabled: Boolean,
    val scheduledCount: Int,
    val nextTriggerEpochMillis: Long?
)

/**
 * Manages Play-policy-compliant local spotting reminders ("Leave Now" 10 min before departure
 * and "Runner Approaching" 5 min before ETA) using AlarmManager.setAndAllowWhileIdle.
 */
object SpottingAlertsManager {
    const val CHANNEL_ID = "milepost_spotting_alerts"
    private const val PREFS_NAME = "milepost_spotting_alerts_prefs"
    private const val KEY_ENABLED_PREFIX = "alerts_enabled_"
    private const val KEY_IDS_PREFIX = "alert_request_codes_"
    private const val LEAVE_LEAD_MILLIS = 10L * 60_000L
    private const val APPROACH_LEAD_MILLIS = 5L * 60_000L

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun isEnabledForPlan(context: Context, planId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("$KEY_ENABLED_PREFIX$planId", false)
    }

    fun setEnabledForPlan(context: Context, planId: String, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putBoolean("$KEY_ENABLED_PREFIX$planId", enabled) }
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.alerts_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.alerts_channel_description)
                    enableVibration(true)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun cancelAlertsForPlan(context: Context, planId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedCodes = prefs.getStringSet("$KEY_IDS_PREFIX$planId", emptySet()).orEmpty()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        storedCodes.forEach { codeStr ->
            val requestCode = codeStr.toIntOrNull() ?: return@forEach
            val intent = Intent(context, SpottingAlertReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager?.cancel(pi)
                pi.cancel()
            }
        }
        prefs.edit { remove("$KEY_IDS_PREFIX$planId") }
    }

    fun syncAlertsForPlan(
        context: Context,
        plan: CheerPlan,
        schedule: List<ComputedSpotSchedule>,
        nowMillis: Long = System.currentTimeMillis()
    ): AlertsSyncSummary {
        cancelAlertsForPlan(context, plan.id)
        if (!isEnabledForPlan(context, plan.id) || !hasNotificationPermission(context)) {
            return AlertsSyncSummary(enabled = false, scheduledCount = 0, nextTriggerEpochMillis = null)
        }

        ensureNotificationChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return AlertsSyncSummary(enabled = true, scheduledCount = 0, nextTriggerEpochMillis = null)

        val bibSuffix = if (plan.runnerBib.isNotBlank()) " (#${plan.runnerBib})" else ""
        val runnerLabel = "${plan.runnerName.ifBlank { "Your runner" }}$bibSuffix"
        val scheduledCodes = mutableSetOf<String>()
        var earliestTrigger: Long? = null

        schedule.forEachIndexed { idx, item ->
            if (item.isSkippedByMe) return@forEachIndexed
            if (item.isBreakStop) {
                val leaveBreakEpoch = item.recommendedLeavePrevEpochMillis
                if (leaveBreakEpoch != null && item.nextAttendedCheerSpotName != null) {
                    val leaveTrigger = leaveBreakEpoch - LEAVE_LEAD_MILLIS
                    if (leaveTrigger > nowMillis + 15_000L) {
                        val code = makeRequestCode(plan.id, item.spot.id, typeOffset = 1)
                        val title = "Wrap up at ${item.spot.name} in 10 min"
                        val detail = "Leave by ${RaceFormatters.formatClockTime(leaveBreakEpoch)} to reach ${item.nextAttendedCheerSpotName} before $runnerLabel arrives."
                        scheduleAlarm(context, alarmManager, code, leaveTrigger, title, detail)
                        scheduledCodes.add(code.toString())
                        earliestTrigger = minOfNullable(earliestTrigger, leaveTrigger)
                    }
                }
                return@forEachIndexed
            }

            if (item.isParkingStop) {
                val leaveForParkingEpoch = item.recommendedLeavePrevEpochMillis
                val parkBy = item.parkByEpochMillis
                if (leaveForParkingEpoch != null) {
                    val leaveTrigger = leaveForParkingEpoch - LEAVE_LEAD_MILLIS
                    if (leaveTrigger > nowMillis + 15_000L) {
                        val code = makeRequestCode(plan.id, item.spot.id, typeOffset = 1)
                        val title = "Head to parking: ${item.spot.name}"
                        val parkPart = parkBy?.let { "Park by ${RaceFormatters.formatClockTime(it)}" } ?: "Allow time to park"
                        val walkMins = item.parkingWalkMinutes ?: 0
                        val walkPart = if (walkMins > 0 && item.nextAttendedCheerSpotName != null) {
                            " (~${walkMins}m walk to ${item.nextAttendedCheerSpotName})."
                        } else {
                            "."
                        }
                        scheduleAlarm(context, alarmManager, code, leaveTrigger, title, "$parkPart$walkPart")
                        scheduledCodes.add(code.toString())
                        earliestTrigger = minOfNullable(earliestTrigger, leaveTrigger)
                    }
                }
                return@forEachIndexed
            }

            if (item.passedByRunner) return@forEachIndexed
            val distLabel = RaceFormatters.formatDistance(item.spot.distanceKm, plan.useMiles)
            val etaClock = RaceFormatters.formatClockTime(item.runnerEtaEpochMillis)

            // 1. "Leave Now" reminder 10 minutes before recommended departure
            val leaveEpoch = item.recommendedLeavePrevEpochMillis
            if (leaveEpoch != null) {
                val leaveTrigger = leaveEpoch - LEAVE_LEAD_MILLIS
                if (leaveTrigger > nowMillis + 15_000L) {
                    val code = makeRequestCode(plan.id, item.spot.id, typeOffset = 1)
                    val title = if (idx == 0) {
                        "Head to ${item.spot.name} soon"
                    } else {
                        "Leave for ${item.spot.name} in 10 min"
                    }
                    val detail = if (item.estimatedTransferMinutes > 0) {
                        "Allow ${item.baseTransitMinutes}m transit + ${item.congestionDelayMinutes}m crowd buffer. $runnerLabel ETA at $distLabel is $etaClock."
                    } else {
                        "Arrive early to grab a curb spot. $runnerLabel ETA at $distLabel is $etaClock."
                    }
                    scheduleAlarm(context, alarmManager, code, leaveTrigger, title, detail)
                    scheduledCodes.add(code.toString())
                    earliestTrigger = minOfNullable(earliestTrigger, leaveTrigger)
                }
            }

            // 2. "Runner Approaching" reminder 5 minutes before projected pass
            val approachTrigger = item.runnerEtaEpochMillis - APPROACH_LEAD_MILLIS
            if (approachTrigger > nowMillis + 15_000L) {
                val code = makeRequestCode(plan.id, item.spot.id, typeOffset = 2)
                val title = "$runnerLabel ~5 min from ${item.spot.name}"
                val body = "Eyes up at $distLabel! Projected pass at $etaClock. Tap Milepost to log a one-tap split when they pass."
                scheduleAlarm(context, alarmManager, code, approachTrigger, title, body)
                scheduledCodes.add(code.toString())
                earliestTrigger = minOfNullable(earliestTrigger, approachTrigger)
            }
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putStringSet("$KEY_IDS_PREFIX${plan.id}", scheduledCodes) }

        return AlertsSyncSummary(
            enabled = true,
            scheduledCount = scheduledCodes.size,
            nextTriggerEpochMillis = earliestTrigger
        )
    }

    fun sendTestAlert(context: Context, plan: CheerPlan, nextSpot: ComputedSpotSchedule?): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureNotificationChannel(context)
        val spotLabel = nextSpot?.spot?.name ?: "your next cheering station"
        val etaText = nextSpot?.let { RaceFormatters.formatClockTime(it.runnerEtaEpochMillis) } ?: "race time"
        val bibSuffix = if (plan.runnerBib.isNotBlank()) " (#${plan.runnerBib})" else ""

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            9991,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome_art)
            .setContentTitle("Milepost alerts ready for ${plan.raceName}")
            .setContentText("You'll be alerted before leaving and 5 min before ${plan.runnerName}$bibSuffix reaches $spotLabel ($etaText).")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "You'll receive Leave-Now reminders and 5-minute Runner-Approaching alerts before ${plan.runnerName}$bibSuffix reaches $spotLabel (ETA $etaText)."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(9991, notification)
            true
        } catch (_: SecurityException) {
            // Permission can be revoked between the initial check and posting.
            false
        }
    }

    private fun scheduleAlarm(
        context: Context,
        alarmManager: AlarmManager,
        requestCode: Int,
        triggerAtMillis: Long,
        title: String,
        body: String
    ) {
        val intent = Intent(context, SpottingAlertReceiver::class.java).apply {
            putExtra(SpottingAlertReceiver.EXTRA_TITLE, title)
            putExtra(SpottingAlertReceiver.EXTRA_BODY, body)
            putExtra(SpottingAlertReceiver.EXTRA_NOTIFICATION_ID, requestCode)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
    }

    private fun makeRequestCode(planId: String, spotId: String, typeOffset: Int): Int {
        val raw = "${planId}_${spotId}_$typeOffset".hashCode()
        return abs(if (raw == Int.MIN_VALUE) 1 else raw) % 2_000_000 + 100
    }

    private fun minOfNullable(a: Long?, b: Long): Long = if (a == null || b < a) b else a
}
