package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.alerts.AlertsSyncSummary
import com.example.alerts.SpottingAlertsManager
import com.example.data.MajorRoadsRepository
import com.example.domain.RaceFormatters
import com.example.domain.RoutePoint
import com.example.export.CheerCardExporter
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.components.MapsNavigationHelper
import com.example.ui.theme.MilepostTextStyles
import com.example.viewmodel.RaceDayBundle
import kotlinx.coroutines.launch

@Composable
fun OfflineRaceDayBanner(
    roadsCachedOnDisk: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("offline_race_day_banner")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.offline_banner_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    text = if (roadsCachedOnDisk) {
                        stringResource(R.string.offline_banner_subtitle)
                    } else {
                        "Showing cached plan & spots. Major roads will appear once signal returns."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.88f)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareCheeringCardSheet(
    bundle: RaceDayBundle,
    onDismiss: () -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportingPdf by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                EditorialSectionKicker("Crew & Family Export")
                Text(
                    text = stringResource(R.string.share_card_title),
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "Share ${bundle.plan.runnerName}'s viewing stations, leave-by times, transit tips, and crew code (${bundle.plan.shareCode}) — even with family members who don't install Milepost.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = {
                    if (exportingPdf) return@Button
                    exportingPdf = true
                    scope.launch {
                        val res = CheerCardExporter.exportAndSharePdf(
                            context = context,
                            plan = bundle.plan,
                            schedule = bundle.schedule
                        )
                        exportingPdf = false
                        res.fold(
                            onSuccess = { onDismiss() },
                            onFailure = { onNotify(it.message ?: "Could not export PDF cheering card.") }
                        )
                    }
                },
                enabled = !exportingPdf,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("share_pdf_card_button")
            ) {
                if (exportingPdf) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Generating PDF…")
                } else {
                    Icon(Icons.Filled.PictureAsPdf, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.share_card_pdf))
                }
            }

            OutlinedButton(
                onClick = {
                    val shareBody = RaceFormatters.buildShareableItineraryText(
                        bundle.plan,
                        bundle.schedule
                    )
                    MapsNavigationHelper.shareItineraryText(
                        context,
                        "Milepost: ${bundle.plan.raceName}",
                        shareBody
                    )
                    onDismiss()
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("share_text_card_button")
            ) {
                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.share_card_text))
            }

            OutlinedButton(
                onClick = {
                    val shareBody = RaceFormatters.buildShareableItineraryText(
                        bundle.plan,
                        bundle.schedule
                    )
                    MapsNavigationHelper.copyToClipboard(context, "Milepost Cheer Plan", shareBody)
                    onNotify("Itinerary copied to clipboard.")
                    onDismiss()
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("copy_text_card_button")
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.share_card_copy))
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceDayReadinessSheet(
    bundle: RaceDayBundle,
    isOnline: Boolean,
    alertsSummary: AlertsSyncSummary,
    onAlertsChanged: (AlertsSyncSummary) -> Unit,
    onDismiss: () -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val roadBbox = remember(bundle.routePoints, bundle.schedule) {
        MajorRoadsRepository.computeBoundingBox(
            routePoints = bundle.routePoints,
            extraPoints = bundle.schedule.map { RoutePoint(it.spot.latitude, it.spot.longitude) }
        )
    }

    var roadsCached by remember(roadBbox?.cacheKey) {
        mutableStateOf(roadBbox?.let { MajorRoadsRepository.isCachedOnDisk(context, it) } == true)
    }
    var cachedRoadCount by remember(roadBbox?.cacheKey) {
        mutableStateOf(roadBbox?.let { MajorRoadsRepository.getCachedInMemory(it)?.size })
    }
    var cachingRoads by remember { mutableStateOf(false) }
    var permissionDeniedNote by remember { mutableStateOf(false) }

    LaunchedEffect(roadBbox?.cacheKey) {
        val bbox = roadBbox ?: return@LaunchedEffect
        roadsCached = MajorRoadsRepository.isCachedOnDisk(context, bbox)
        cachedRoadCount = MajorRoadsRepository.getCachedInMemory(bbox)?.size
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedNote = false
            SpottingAlertsManager.setEnabledForPlan(context, bundle.plan.id, true)
            val summary = SpottingAlertsManager.syncAlertsForPlan(context, bundle.plan, bundle.schedule)
            onAlertsChanged(summary)
            onNotify(
                if (summary.scheduledCount > 0) {
                    "Armed ${summary.scheduledCount} race-day reminders!"
                } else {
                    "Spotting alerts enabled. Reminders arm automatically for upcoming ETAs."
                }
            )
        } else {
            permissionDeniedNote = true
            SpottingAlertsManager.setEnabledForPlan(context, bundle.plan.id, false)
            onAlertsChanged(AlertsSyncSummary(enabled = false, scheduledCount = 0, nextTriggerEpochMillis = null))
        }
    }

    fun enableAlertsWithPermissionCheck() {
        if (SpottingAlertsManager.hasNotificationPermission(context)) {
            permissionDeniedNote = false
            SpottingAlertsManager.setEnabledForPlan(context, bundle.plan.id, true)
            val summary = SpottingAlertsManager.syncAlertsForPlan(context, bundle.plan, bundle.schedule)
            onAlertsChanged(summary)
            onNotify(
                if (summary.scheduledCount > 0) {
                    "Armed ${summary.scheduledCount} race-day reminders!"
                } else {
                    "Spotting alerts enabled for upcoming stations."
                }
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            permissionDeniedNote = true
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                EditorialSectionKicker("Race-Morning Readiness")
                Text("Spotting Alerts & Offline Prep", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "Stay hands-free in race crowds and warm your local cache before cell towers get congested.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Section 1: Spotting Alerts
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(16.dp),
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
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = if (alertsSummary.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column {
                                Text("Leave-Now & Spotting Alerts", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "10 min before leaving + 5 min before runner ETA",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = alertsSummary.enabled,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    enableAlertsWithPermissionCheck()
                                } else {
                                    SpottingAlertsManager.setEnabledForPlan(context, bundle.plan.id, false)
                                    SpottingAlertsManager.cancelAlertsForPlan(context, bundle.plan.id)
                                    onAlertsChanged(AlertsSyncSummary(false, 0, null))
                                    onNotify("Spotting alerts paused for this plan.")
                                }
                            },
                            modifier = Modifier.testTag("spotting_alerts_switch")
                        )
                    }

                    if (permissionDeniedNote) {
                        Text(
                            text = "Notifications are blocked in Android settings. Allow notifications for Milepost to receive race-day alerts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (alertsSummary.enabled) {
                        val statusLine = if (alertsSummary.scheduledCount > 0) {
                            val nextText = alertsSummary.nextTriggerEpochMillis?.let {
                                " · Next at ${RaceFormatters.formatDateTime(it)}"
                            }.orEmpty()
                            "${alertsSummary.scheduledCount} upcoming reminders armed$nextText"
                        } else {
                            "Enabled — update your wave start time to a future race time to arm alerts."
                        }
                        Text(
                            text = statusLine,
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                if (!SpottingAlertsManager.hasNotificationPermission(context)) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        permissionDeniedNote = true
                                    }
                                } else {
                                    val sent = SpottingAlertsManager.sendTestAlert(
                                        context = context,
                                        plan = bundle.plan,
                                        nextSpot = bundle.telemetry.nextSpot
                                    )
                                    onNotify(if (sent) "Test spotting alert sent!" else "Enable notifications in system settings first.")
                                }
                            },
                            modifier = Modifier.testTag("send_test_alert_button")
                        ) {
                            Text("Send Test Alert")
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Section 2: Offline Race-Day Prep
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(16.dp),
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
                        Text("Offline Race-Day Checklist", style = MaterialTheme.typography.titleSmall)
                        Surface(
                            color = if (isOnline) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isOnline) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = if (isOnline) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = if (isOnline) "Online" else "Offline",
                                    style = MilepostTextStyles.TelemetrySmall,
                                    color = if (isOnline) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                    }

                    ReadinessCheckRow(
                        title = "Course, Spots & Splits",
                        subtitle = "Cached locally in Firestore (${bundle.schedule.size} stations ready offline)",
                        ready = true
                    )

                    ReadinessCheckRow(
                        title = "Major Roads Map Layer",
                        subtitle = when {
                            roadsCached && cachedRoadCount != null -> "Saved on device ($cachedRoadCount road segments cached)"
                            roadsCached -> "Saved on device for instant offline map display"
                            else -> "Not yet cached on this phone"
                        },
                        ready = roadsCached
                    )

                    Button(
                        onClick = {
                            val bbox = roadBbox ?: return@Button
                            if (cachingRoads) return@Button
                            cachingRoads = true
                            scope.launch {
                                val loaded = MajorRoadsRepository.loadMajorRoads(
                                    context = context.applicationContext,
                                    bbox = bbox,
                                    forceRefresh = false
                                )
                                cachingRoads = false
                                if (loaded != null) {
                                    roadsCached = true
                                    cachedRoadCount = loaded.size
                                    onNotify("Offline race map ready (${loaded.size} major road segments cached).")
                                } else {
                                    onNotify("Could not download road map right now. Check connection and try again.")
                                }
                            }
                        },
                        enabled = !cachingRoads && roadBbox != null,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("precache_offline_button")
                    ) {
                        if (cachingRoads) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Pre-Caching Major Roads…")
                        } else {
                            Icon(Icons.Filled.DownloadForOffline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (roadsCached) "Verify Offline Road Cache" else "Pre-Cache for Offline Race Day")
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun ReadinessCheckRow(
    title: String,
    subtitle: String,
    ready: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (ready) Icons.Filled.CheckCircle else Icons.Filled.DownloadForOffline,
            contentDescription = null,
            tint = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.labelLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
