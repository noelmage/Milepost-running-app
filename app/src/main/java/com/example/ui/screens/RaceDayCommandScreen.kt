package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.alerts.AlertsSyncSummary
import com.example.alerts.SpottingAlertsManager
import com.example.data.MajorRoadsRepository
import com.example.data.OfflineReadinessManager
import com.example.domain.ComputedSpotSchedule
import com.example.domain.CrewMember
import com.example.domain.CrewRole
import com.example.domain.CrewStatus
import com.example.domain.RaceFormatters
import com.example.domain.RaceStatus
import com.example.domain.RoutePoint
import com.example.domain.SplitCheckIn
import com.example.domain.UiState
import com.example.domain.ViewingSpot
import com.example.ui.components.EditorialCourseMap
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.components.FeasibilityBadge
import com.example.ui.components.MapSpotPin
import com.example.ui.components.MapsNavigationHelper
import com.example.ui.components.MilepostMedallion
import com.example.ui.theme.MilepostTextStyles
import com.example.viewmodel.RaceDayBundle
import com.example.viewmodel.RaceDayViewModel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class RaceDayTab(val label: String, val icon: ImageVector) {
    ITINERARY("Itinerary", Icons.Filled.FormatListNumbered),
    MAP("Course Map", Icons.Filled.Map),
    CREW("Crew & Splits", Icons.Filled.Groups)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceDayCommandScreen(
    viewModel: RaceDayViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selectedSpotId by viewModel.selectedSpotId.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = androidx.compose.runtime.rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }

    var showSplitSheet by remember { mutableStateOf(false) }
    var splitSheetDefaultKm by remember { mutableStateOf<Double?>(null) }
    var splitSheetDefaultElapsedSeconds by remember { mutableStateOf<Int?>(null) }
    var showReoptimizeSheet by remember { mutableStateOf(false) }
    var showAddSpotSheet by remember { mutableStateOf(false) }
    var droppedSpotDistanceKm by remember { mutableStateOf<Double?>(null) }
    var showEditDetailsSheet by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showReadinessSheet by remember { mutableStateOf(false) }

    val isOnline by remember(context) {
        OfflineReadinessManager.observeIsOnline(context)
    }.collectAsStateWithLifecycle(initialValue = OfflineReadinessManager.isCurrentlyOnline(context))

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val bundle = (state as? UiState.Success)?.data
    val planId = bundle?.plan?.id.orEmpty()
    var alertsSummary by remember(planId) {
        mutableStateOf(AlertsSyncSummary(enabled = false, scheduledCount = 0, nextTriggerEpochMillis = null))
    }
    LaunchedEffect(planId) {
        if (planId.isBlank()) return@LaunchedEffect
        val enabled = withContext(Dispatchers.IO) {
            SpottingAlertsManager.isEnabledForPlan(context, planId) &&
                SpottingAlertsManager.hasNotificationPermission(context)
        }
        alertsSummary = alertsSummary.copy(enabled = enabled)
    }

    // Keep local spotting alarms aligned whenever live splits or edits shift ETAs
    val scheduleAlertSignature = remember(bundle?.plan?.id, bundle?.plan?.waveStartEpochMillis, bundle?.schedule) {
        bundle?.schedule?.joinToString("|") { "${it.spot.id}:${it.runnerEtaEpochMillis}:${it.passedByRunner}" }.orEmpty()
    }
    LaunchedEffect(bundle?.plan?.id, scheduleAlertSignature, alertsSummary.enabled) {
        val data = bundle ?: return@LaunchedEffect
        if (alertsSummary.enabled && !data.isFinished) {
            alertsSummary = withContext(Dispatchers.IO) {
                SpottingAlertsManager.syncAlertsForPlan(context, data.plan, data.schedule)
            }
        } else if (data.isFinished && alertsSummary.enabled) {
            withContext(Dispatchers.IO) {
                SpottingAlertsManager.cancelAlertsForPlan(context, data.plan.id)
            }
            alertsSummary = alertsSummary.copy(scheduledCount = 0, nextTriggerEpochMillis = null)
        }
    }

    val spotCoordSignature = remember(bundle?.schedule) {
        bundle?.schedule?.joinToString("|") { "${it.spot.id}:${it.spot.latitude}:${it.spot.longitude}" }.orEmpty()
    }
    val roadBbox = remember(bundle?.routePoints, spotCoordSignature) {
        val data = bundle ?: return@remember null
        MajorRoadsRepository.computeBoundingBox(
            routePoints = data.routePoints,
            extraPoints = data.schedule.map { RoutePoint(it.spot.latitude, it.spot.longitude) }
        )
    }
    var roadsCachedOnDisk by remember(roadBbox?.cacheKey) { mutableStateOf(false) }
    LaunchedEffect(roadBbox?.cacheKey, isOnline) {
        val bbox = roadBbox
        roadsCachedOnDisk = if (bbox == null) {
            false
        } else {
            withContext(Dispatchers.IO) {
                MajorRoadsRepository.isCachedOnDisk(context, bbox)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 780.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("race_day_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to plans")
                        }
                    },
                    title = {
                        if (bundle != null) {
                            val bibPart = if (bundle.plan.runnerBib.isNotBlank()) " · #${bundle.plan.runnerBib}" else ""
                            Column {
                                EditorialSectionKicker(
                                    text = "${bundle.plan.runnerName}$bibPart · ${bundle.plan.parsedRaceStatus().label}",
                                    color = if (bundle.plan.parsedRaceStatus() == RaceStatus.LIVE) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    }
                                )
                                Text(
                                    text = bundle.plan.raceName,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            Text("Race Guidebook", style = MaterialTheme.typography.titleLarge)
                        }
                    },
                    actions = {
                        if (bundle != null) {
                            if (!bundle.isFinished) {
                                IconButton(
                                    onClick = { showReadinessSheet = true },
                                    modifier = Modifier.testTag("readiness_alerts_toolbar_button")
                                ) {
                                    Icon(
                                        imageVector = if (alertsSummary.enabled) {
                                            Icons.Filled.NotificationsActive
                                        } else {
                                            Icons.Filled.NotificationsNone
                                        },
                                        contentDescription = stringResource(R.string.readiness_toolbar_cd),
                                        tint = if (alertsSummary.enabled) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                                IconButton(
                                    onClick = { showEditDetailsSheet = true },
                                    modifier = Modifier.testTag("edit_plan_details_button")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit runner and race details")
                                }
                            }
                            IconButton(
                                onClick = { showShareSheet = true },
                                modifier = Modifier.testTag("share_itinerary_action")
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = "Share cheer plan")
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (!isExpanded && bundle != null) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        RaceDayTab.entries.forEachIndexed { idx, tab ->
                            NavigationBarItem(
                                selected = activeTab == idx,
                                onClick = { activeTab = idx },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            when (val current = state) {
                is UiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                is UiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Unable to sync race plan",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = current.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
                is UiState.Success -> {
                    val data = current.data
                    val mapPins = remember(data.schedule) {
                        data.schedule.mapIndexed { idx, item ->
                            MapSpotPin(
                                id = item.spot.id,
                                number = idx + 1,
                                name = item.spot.name,
                                latitude = item.spot.latitude,
                                longitude = item.spot.longitude,
                                feasibility = item.feasibility,
                                passed = item.passedByRunner
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                    ) {
                        if (isExpanded) {
                            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                RaceDayTab.entries.forEachIndexed { idx, tab ->
                                    NavigationRailItem(
                                        selected = activeTab == idx,
                                        onClick = { activeTab = idx },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label) }
                                    )
                                }
                            }
                        }

                        val clockRunning = data.plan.parsedRaceStatus() == RaceStatus.LIVE || data.provisionalStart
                        val onQuickJustPassed: (ComputedSpotSchedule) -> Unit = { spotSchedule ->
                            viewModel.logRunnerPassedSpot(spotSchedule.spot)
                        }
                        val onDropSpotOnMap: ((RoutePoint) -> Unit)? = if (!data.isFinished) {
                            { snapped ->
                                droppedSpotDistanceKm = snapped.km.coerceIn(0.5, data.plan.totalDistanceKm)
                                showAddSpotSheet = true
                            }
                        } else {
                            null
                        }

                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            if (!isOnline) {
                                OfflineRaceDayBanner(
                                    roadsCachedOnDisk = roadsCachedOnDisk,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                )
                            }
                            if (data.pendingSplitIds.isNotEmpty()) {
                                Text(
                                    "Split estimates updated on this phone. Waiting to sync with your crew.",
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (data.rejectedSplits.isNotEmpty() && activeTab != RaceDayTab.CREW.ordinal) {
                                Text(
                                    "Some splits could not be shared. See the crew tab.",
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                when (RaceDayTab.entries[activeTab]) {
                                    RaceDayTab.ITINERARY -> {
                                        if (isExpanded) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = 16.dp),
                                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                                            ) {
                                                Box(modifier = Modifier.weight(1.15f)) {
                                                    ItineraryPane(
                                                        bundle = data,
                                                        mapPins = mapPins,
                                                        selectedSpotId = selectedSpotId,
                                                        includeInlineMap = false,
                                                        clockRunning = clockRunning,
                                                        isBusy = isBusy,
                                                        onSelectSpot = viewModel::selectSpot,
                                                        onDropSpotOnMap = onDropSpotOnMap,
                                                        onStartRace = viewModel::startRaceNow,
                                                        onFinishRace = viewModel::markRaceFinished,
                                                        onReopenRace = viewModel::reopenRace,
                                                        onScrubPreview = viewModel::setPreviewElapsedSeconds,
                                                        onOpenSplitSheet = {
                                                            splitSheetDefaultKm = null
                                                            splitSheetDefaultElapsedSeconds = null
                                                            showSplitSheet = true
                                                        },
                                                        onOpenReoptimize = { showReoptimizeSheet = true },
                                                        onOpenAddSpot = {
                                                            droppedSpotDistanceKm = null
                                                            showAddSpotSheet = true
                                                        },
                                                        onRemoveSpot = viewModel::removeSpot,
                                                        onCheckInSpot = viewModel::toggleItineraryCheckIn,
                                                        onJustPassedSpot = onQuickJustPassed,
                                                        onDeleteSplit = viewModel::deleteSplit
                                                    )
                                                }
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .fillMaxHeight()
                                                        .padding(vertical = 8.dp)
                                                ) {
                                                    EditorialCourseMap(
                                                        routePoints = data.routePoints,
                                                        spots = mapPins,
                                                        runnerPosition = data.telemetry.runnerPosition,
                                                        selectedSpotId = selectedSpotId,
                                                        interactive = true,
                                                        allowUnzoomedPan = true,
                                                        onSpotSelected = viewModel::selectSpot,
                                                        onCourseLongPress = onDropSpotOnMap,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            }
                                        } else {
                                            ItineraryPane(
                                                bundle = data,
                                                mapPins = mapPins,
                                                selectedSpotId = selectedSpotId,
                                                includeInlineMap = true,
                                                clockRunning = clockRunning,
                                                isBusy = isBusy,
                                                onSelectSpot = viewModel::selectSpot,
                                                onDropSpotOnMap = onDropSpotOnMap,
                                                onStartRace = viewModel::startRaceNow,
                                                onFinishRace = viewModel::markRaceFinished,
                                                onReopenRace = viewModel::reopenRace,
                                                onScrubPreview = viewModel::setPreviewElapsedSeconds,
                                                onOpenSplitSheet = {
                                                    splitSheetDefaultKm = null
                                                    splitSheetDefaultElapsedSeconds = null
                                                    showSplitSheet = true
                                                },
                                                onOpenReoptimize = { showReoptimizeSheet = true },
                                                onOpenAddSpot = {
                                                    droppedSpotDistanceKm = null
                                                    showAddSpotSheet = true
                                                },
                                                onRemoveSpot = viewModel::removeSpot,
                                                onCheckInSpot = viewModel::toggleItineraryCheckIn,
                                                onJustPassedSpot = onQuickJustPassed,
                                                onDeleteSplit = viewModel::deleteSplit
                                            )
                                        }
                                    }
                                    RaceDayTab.MAP -> {
                                        FullMapTabPane(
                                            bundle = data,
                                            mapPins = mapPins,
                                            selectedSpotId = selectedSpotId,
                                            clockRunning = clockRunning,
                                            isBusy = isBusy,
                                            onSelectSpot = viewModel::selectSpot,
                                            onOpenReoptimize = { showReoptimizeSheet = true },
                                            onOpenAddSpot = {
                                                droppedSpotDistanceKm = null
                                                showAddSpotSheet = true
                                            },
                                            onDropSpotOnMap = onDropSpotOnMap,
                                            onJustPassedSpot = onQuickJustPassed,
                                            onDeleteSplit = viewModel::deleteSplit,
                                            onCheckInSpot = viewModel::toggleItineraryCheckIn
                                        )
                                    }
                                    RaceDayTab.CREW -> {
                                        CrewAndSplitsPane(
                                            bundle = data,
                                            isBusy = isBusy,
                                            onRotateCrewCode = viewModel::rotateCrewCode,
                                            onRemoveCrewMember = viewModel::removeCrewMember,
                                            onOpenSplitSheet = {
                                                splitSheetDefaultKm = null
                                                splitSheetDefaultElapsedSeconds = null
                                                showSplitSheet = true
                                            },
                                            onDeleteSplit = viewModel::deleteSplit,
                                            onDismissRejectedSplit = viewModel::dismissRejectedSplit,
                                            onUpdateMyCrew = { spotId, status, note ->
                                                val spotName = data.schedule.firstOrNull { it.spot.id == spotId }?.spot?.name.orEmpty()
                                                viewModel.checkInToSpot(spotId, spotName, status, note)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSplitSheet && bundle != null) {
        LogSplitSheet(
            plan = bundle.plan,
            defaultDistanceKm = splitSheetDefaultKm ?: bundle.telemetry.estimatedDistanceKm.coerceAtLeast(5.0),
            defaultElapsedSeconds = splitSheetDefaultElapsedSeconds ?: bundle.telemetry.effectiveElapsedSeconds,
            onDismiss = {
                showSplitSheet = false
                splitSheetDefaultKm = null
                splitSheetDefaultElapsedSeconds = null
            },
            onSubmit = { km, elapsed, note ->
                showSplitSheet = false
                splitSheetDefaultKm = null
                splitSheetDefaultElapsedSeconds = null
                viewModel.logSplit(km, elapsed, note)
            }
        )
    }

    if (showReoptimizeSheet && bundle != null) {
        ReoptimizeTrafficSheet(
            currentTravelMode = bundle.plan.parsedTravelMode(),
            currentTrafficLevel = bundle.plan.parsedTrafficLevel(),
            currentBufferMinutes = bundle.plan.arrivalBufferMinutes,
            onDismiss = { showReoptimizeSheet = false },
            onApply = { mode, traffic, buffer ->
                showReoptimizeSheet = false
                viewModel.reoptimizeItinerary(mode, traffic, buffer)
            }
        )
    }

    if (showAddSpotSheet && bundle != null) {
        AddCustomSpotSheet(
            plan = bundle.plan,
            initialDistanceKm = droppedSpotDistanceKm,
            onDismiss = {
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
            },
            onAdd = { name, km, crowd, transit ->
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                viewModel.addCustomSpot(name, km, crowd, transit)
            }
        )
    }

    if (showEditDetailsSheet && bundle != null) {
        EditPlanDetailsSheet(
            plan = bundle.plan,
            isOrganizer = bundle.isOrganizer,
            onDismiss = { showEditDetailsSheet = false },
            onSave = { raceName, runnerName, runnerBib, waveStartEpochMillis, targetPaceSecPerKm, useMiles ->
                showEditDetailsSheet = false
                viewModel.updatePlanDetails(
                    raceName = raceName,
                    runnerName = runnerName,
                    runnerBib = runnerBib,
                    waveStartEpochMillis = waveStartEpochMillis,
                    targetPaceSecPerKm = targetPaceSecPerKm,
                    useMiles = useMiles
                )
            }
        )
    }

    if (showShareSheet && bundle != null) {
        ShareCheeringCardSheet(
            bundle = bundle,
            onDismiss = { showShareSheet = false },
            onNotify = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }

    if (showReadinessSheet && bundle != null) {
        RaceDayReadinessSheet(
            bundle = bundle,
            isOnline = isOnline,
            alertsSummary = alertsSummary,
            onAlertsChanged = { alertsSummary = it },
            onDismiss = { showReadinessSheet = false },
            onNotify = { msg -> uiScope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }
}

@Composable
private fun ItineraryPane(
    bundle: RaceDayBundle,
    mapPins: List<MapSpotPin>,
    selectedSpotId: String?,
    includeInlineMap: Boolean,
    clockRunning: Boolean,
    isBusy: Boolean,
    onSelectSpot: (String?) -> Unit,
    onDropSpotOnMap: ((RoutePoint) -> Unit)?,
    onStartRace: () -> Unit,
    onFinishRace: () -> Unit,
    onReopenRace: () -> Unit,
    onScrubPreview: (Int?) -> Unit,
    onOpenSplitSheet: () -> Unit,
    onOpenReoptimize: () -> Unit,
    onOpenAddSpot: () -> Unit,
    onRemoveSpot: (String) -> Unit,
    onCheckInSpot: (spotId: String, spotName: String, undo: Boolean) -> Unit,
    onJustPassedSpot: (ComputedSpotSchedule) -> Unit,
    onDeleteSplit: (String) -> Unit
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            LiveTelemetryHeaderCard(
                bundle = bundle,
                isBusy = isBusy,
                onStartRace = onStartRace,
                onFinishRace = onFinishRace,
                onReopenRace = onReopenRace,
                onScrubPreview = onScrubPreview,
                onOpenSplitSheet = onOpenSplitSheet
            )
        }

        if (includeInlineMap) {
            item {
                EditorialCourseMap(
                    routePoints = bundle.routePoints,
                    spots = mapPins,
                    runnerPosition = bundle.telemetry.runnerPosition,
                    selectedSpotId = selectedSpotId,
                    interactive = true,
                    allowUnzoomedPan = false,
                    onSpotSelected = onSelectSpot,
                    onCourseLongPress = onDropSpotOnMap,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    EditorialSectionKicker("Viewing Itinerary")
                    Text(
                        text = "${bundle.schedule.size} Stations · ${bundle.plan.parsedTravelMode().shortLabel} / ${bundle.plan.parsedTrafficLevel().label}",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (!bundle.isFinished) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = onOpenAddSpot,
                            modifier = Modifier.testTag("add_custom_spot_button")
                        ) {
                            Icon(Icons.Filled.AddLocationAlt, contentDescription = "Add custom viewing spot")
                        }
                        IconButton(onClick = onOpenReoptimize) {
                            Icon(Icons.Filled.Tune, contentDescription = "Re-optimize viewing spots")
                        }
                    }
                }
            }
        }

        itemsIndexed(bundle.schedule, key = { _, item -> item.spot.id }) { idx, item ->
            val assignedCrew = bundle.crew.filter { it.assignedSpotId == item.spot.id }
            val checkedInHere = bundle.myCrewEntry?.isCheckedInAt(item.spot.id) == true
            val matchingSplit = bundle.splits.lastOrNull { split ->
                abs(split.distanceKm - item.spot.distanceKm) < 0.08
            }
            val canUndoSplit = matchingSplit != null &&
                matchingSplit.id !in bundle.pendingSplitIds &&
                (bundle.isOrganizer || matchingSplit.recordedByUid == bundle.currentUserId)
            ViewingSpotGuidebookCard(
                index = idx,
                item = item,
                useMiles = bundle.plan.useMiles,
                selected = item.spot.id == selectedSpotId,
                assignedCrew = assignedCrew,
                canModify = !bundle.isFinished,
                checkedInHere = checkedInHere,
                checkInEnabled = !isBusy,
                clockRunning = clockRunning,
                matchingSplit = matchingSplit,
                canUndoSplit = canUndoSplit,
                onSelect = { onSelectSpot(if (selectedSpotId == item.spot.id) null else item.spot.id) },
                onNavigateMaps = {
                    MapsNavigationHelper.openInMaps(
                        context = context,
                        latitude = item.spot.latitude,
                        longitude = item.spot.longitude,
                        label = item.spot.name
                    )
                },
                onCheckInHere = { onCheckInSpot(item.spot.id, item.spot.name, checkedInHere) },
                onJustPassed = { onJustPassedSpot(item) },
                onUndoSplit = { matchingSplit?.let { onDeleteSplit(it.id) } },
                onRemove = { onRemoveSpot(item.spot.id) }
            )
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun LiveTelemetryHeaderCard(
    bundle: RaceDayBundle,
    isBusy: Boolean,
    onStartRace: () -> Unit,
    onFinishRace: () -> Unit,
    onReopenRace: () -> Unit,
    onScrubPreview: (Int?) -> Unit,
    onOpenSplitSheet: () -> Unit
) {
    val t = bundle.telemetry
    val status = bundle.plan.parsedRaceStatus()

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    EditorialSectionKicker(
                        text = if (t.previewModeActive) "Dry-Run Clock Preview" else "Race Telemetry",
                        color = if (t.previewModeActive) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = RaceFormatters.formatDurationHms(t.effectiveElapsedSeconds),
                        style = MilepostTextStyles.ClockLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                            text = "Wave ${RaceFormatters.formatClockTime(bundle.raceStartEpochMillis)} · Est. ${RaceFormatters.formatDistanceValue(t.estimatedDistanceKm, bundle.plan.useMiles)} / ${RaceFormatters.formatDistanceValue(bundle.plan.totalDistanceKm, bundle.plan.useMiles)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Pace Delta Stamp
                Surface(
                    color = when {
                        t.paceDeltaSecPerKm <= 2 -> MaterialTheme.colorScheme.secondaryContainer
                        t.paceDeltaSecPerKm <= 15 -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.errorContainer
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = RaceFormatters.formatPace(t.projectedPaceSecPerKm, bundle.plan.useMiles),
                            style = MilepostTextStyles.TelemetryMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = RaceFormatters.formatPaceDelta(t.paceDeltaSecPerKm, bundle.plan.useMiles),
                            style = MilepostTextStyles.TelemetrySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (t.nextSpot != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("NEXT VIEWING WINDOW", style = MilepostTextStyles.EditorialKicker, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(t.nextSpot.spot.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = RaceFormatters.formatClockTime(t.nextSpot.runnerEtaEpochMillis),
                                style = MilepostTextStyles.TelemetryMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "in ${t.minutesUntilNextSpot ?: 0} min",
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            // Dry-Run Preview Scrubber when Planned
            if (status == RaceStatus.PLANNED) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dry-Run Timeline Scrubber",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (t.previewModeActive) {
                            TextButton(onClick = { onScrubPreview(null) }) {
                                Text("Reset", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    Slider(
                        value = t.effectiveElapsedSeconds.toFloat(),
                        onValueChange = { onScrubPreview(it.roundToInt()) },
                        valueRange = 0f..t.projectedFinishSeconds.coerceAtLeast(3600).toFloat(),
                        modifier = Modifier.testTag("dry_run_scrubber")
                    )
                }
            }

            // Primary Race-Day Action Row
            if (!bundle.isFinished) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onOpenSplitSheet,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("log_split_button")
                    ) {
                        Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Log Split")
                    }

                    if (status == RaceStatus.PLANNED && !bundle.provisionalStart) {
                        OutlinedButton(
                            onClick = onStartRace,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("start_race_button")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(4.dp))
                            Text("Start Gun", color = MaterialTheme.colorScheme.secondary)
                        }
                    } else if (status == RaceStatus.LIVE) {
                        OutlinedButton(
                            onClick = onFinishRace,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("finish_race_button")
                        ) {
                            Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Finish Race")
                        }
                    }
                }
            } else {
                OutlinedButton(
                    onClick = onReopenRace,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("reopen_race_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Reopen Race (Undo Finish)")
                }
            }
        }
    }
}

@Composable
private fun ViewingSpotGuidebookCard(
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
    onJustPassed: () -> Unit,
    onUndoSplit: () -> Unit,
    onRemove: () -> Unit
) {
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

            // Feasibility & transfer timing breakdown
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FeasibilityBadge(
                    rating = item.feasibility,
                    marginMinutes = item.marginMinutes
                )
                if (index > 0) {
                    Text(
                        text = "${item.baseTransitMinutes}m move + ${item.congestionDelayMinutes}m crowd",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (item.recommendedLeavePrevEpochMillis != null) {
                    Text(
                        text = "Arrive by ${RaceFormatters.formatClockTime(item.recommendedLeavePrevEpochMillis)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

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

            if (assignedCrew.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    assignedCrew.forEach { member ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "${member.displayName.substringBefore(" ")} · ${member.parsedStatus().label}",
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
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
                    Spacer(Modifier.width(5.dp))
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
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        if (checkedInHere) "Undo" else "I'm Here",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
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
private fun JustPassedSpotActionButton(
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
            Icon(Icons.Filled.DirectionsRun, contentDescription = null, modifier = Modifier.size(18.dp))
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

@Composable
private fun FullMapTabPane(
    bundle: RaceDayBundle,
    mapPins: List<MapSpotPin>,
    selectedSpotId: String?,
    clockRunning: Boolean,
    isBusy: Boolean,
    onSelectSpot: (String?) -> Unit,
    onOpenReoptimize: () -> Unit,
    onOpenAddSpot: () -> Unit,
    onDropSpotOnMap: ((RoutePoint) -> Unit)?,
    onJustPassedSpot: (ComputedSpotSchedule) -> Unit,
    onDeleteSplit: (String) -> Unit,
    onCheckInSpot: (spotId: String, spotName: String, undo: Boolean) -> Unit
) {
    val context = LocalContext.current
    val activeSpot = bundle.schedule.firstOrNull { it.spot.id == selectedSpotId }
        ?: bundle.telemetry.nextSpot
        ?: bundle.schedule.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        EditorialCourseMap(
            routePoints = bundle.routePoints,
            spots = mapPins,
            runnerPosition = bundle.telemetry.runnerPosition,
            selectedSpotId = activeSpot?.spot?.id,
            interactive = true,
            allowUnzoomedPan = true,
            onSpotSelected = onSelectSpot,
            onCourseLongPress = onDropSpotOnMap,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        if (!bundle.isFinished) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenReoptimize,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Traffic Solver")
                }
                OutlinedButton(
                    onClick = onOpenAddSpot,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pin Spot")
                }
            }
        }

        if (activeSpot != null) {
            val checkedInHere = bundle.myCrewEntry?.isCheckedInAt(activeSpot.spot.id) == true
            val matchingSplit = bundle.splits.lastOrNull { split ->
                abs(split.distanceKm - activeSpot.spot.distanceKm) < 0.08
            }
            val canUndoSplit = matchingSplit != null &&
                matchingSplit.id !in bundle.pendingSplitIds &&
                (bundle.isOrganizer || matchingSplit.recordedByUid == bundle.currentUserId)

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(activeSpot.spot.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${RaceFormatters.formatDistance(activeSpot.spot.distanceKm, bundle.plan.useMiles)} · ETA ${RaceFormatters.formatClockTime(activeSpot.runnerEtaEpochMillis)}",
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        FeasibilityBadge(activeSpot.feasibility, activeSpot.marginMinutes)
                    }
                    if (activeSpot.spot.transitTip.isNotBlank()) {
                        Text(
                            text = activeSpot.spot.transitTip,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                MapsNavigationHelper.openInMaps(
                                    context,
                                    activeSpot.spot.latitude,
                                    activeSpot.spot.longitude,
                                    activeSpot.spot.name
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Icon(Icons.Filled.Navigation, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Maps")
                        }
                        OutlinedButton(
                            onClick = { onCheckInSpot(activeSpot.spot.id, activeSpot.spot.name, checkedInHere) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("map_check_in_spot_${activeSpot.spot.id}")
                        ) {
                            if (!checkedInHere) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(if (checkedInHere) "Undo" else "I'm Here", maxLines = 1)
                        }
                    }
                    JustPassedSpotActionButton(
                        canModify = !bundle.isFinished,
                        passedByRunner = activeSpot.passedByRunner,
                        clockRunning = clockRunning,
                        matchingSplit = matchingSplit,
                        canUndoSplit = canUndoSplit,
                        enabled = !isBusy,
                        onJustPassed = { onJustPassedSpot(activeSpot) },
                        onUndoSplit = { matchingSplit?.let { onDeleteSplit(it.id) } },
                        testTag = "map_just_passed_button"
                    )
                }
            }
        }
    }
}

@Composable
private fun CrewAndSplitsPane(
    bundle: RaceDayBundle,
    isBusy: Boolean,
    onRotateCrewCode: () -> Unit,
    onRemoveCrewMember: (String) -> Unit,
    onOpenSplitSheet: () -> Unit,
    onDeleteSplit: (String) -> Unit,
    onDismissRejectedSplit: (String) -> Unit,
    onUpdateMyCrew: (spotId: String, status: CrewStatus, note: String) -> Unit
) {
    val context = LocalContext.current
    val myCrew = bundle.myCrewEntry
    val crew = bundle.crew.filter { it.id in bundle.plan.memberUids } +
        bundle.plan.memberUids.filter { uid -> bundle.crew.none { it.id == uid } }
            .map { uid ->
                val owner = uid == bundle.plan.ownerId
                CrewMember(
                    id = uid,
                    displayName = if (owner) "Organizer" else "Crew member",
                    role = if (owner) CrewRole.ORGANIZER.name else CrewRole.SUPPORTER.name
                )
            }
    var confirmRotate by remember(bundle.plan.id) { mutableStateOf(false) }
    var memberToRemove by remember(bundle.plan.id) { mutableStateOf<CrewMember?>(null) }
    var selectedStatus by remember(myCrew?.status) {
        mutableStateOf(myCrew?.parsedStatus() ?: CrewStatus.PLANNING)
    }
    var selectedSpotId by remember(myCrew?.assignedSpotId) {
        mutableStateOf(myCrew?.assignedSpotId ?: bundle.schedule.firstOrNull()?.spot?.id.orEmpty())
    }
    var statusNote by remember(myCrew?.statusNote) {
        mutableStateOf(myCrew?.statusNote.orEmpty())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Crew Invite Code Card
        item {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EditorialSectionKicker("Share With Friends", color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = bundle.plan.shareCode,
                            style = MilepostTextStyles.ClockLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    MapsNavigationHelper.copyToClipboard(
                                        context,
                                        "Milepost Crew Code",
                                        bundle.plan.shareCode
                                    )
                                },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("copy_share_code_button")
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy")
                            }
                            Button(
                                onClick = {
                                    val body = RaceFormatters.buildShareableItineraryText(bundle.plan, bundle.schedule)
                                    MapsNavigationHelper.shareItineraryText(context, "Milepost: ${bundle.plan.raceName}", body)
                                },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("share_plan_button")
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share")
                            }
                        }
                    }
                    Text(
                        text = "Friends enter this 6-character code in Milepost to view the live itinerary, claim stations, and sync split updates.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (bundle.isOrganizer && !bundle.isFinished) {
                        OutlinedButton(onClick = { confirmRotate = true }, enabled = !isBusy) {
                            Text("Replace crew code")
                        }
                    }
                }
            }
        }

        // My Live Station Check-In Card
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    EditorialSectionKicker("Your Check-In")
                    Text("Broadcast Your Station & Status", style = MaterialTheme.typography.titleMedium)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CrewStatus.entries.forEach { st ->
                            FilterChip(
                                selected = selectedStatus == st,
                                onClick = { selectedStatus = st },
                                label = { Text(st.label) }
                            )
                        }
                    }

                    if (bundle.schedule.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            bundle.schedule.forEachIndexed { idx, item ->
                                FilterChip(
                                    selected = selectedSpotId == item.spot.id,
                                    onClick = { selectedSpotId = item.spot.id },
                                    label = { Text("#${idx + 1} ${item.spot.name.take(18)}") }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = statusNote,
                        onValueChange = { statusNote = it.take(140) },
                        label = { Text("Note for friends") },
                        placeholder = { Text("e.g. Saving space with extra cowbells!") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("crew_status_note_input")
                    )

                    Button(
                        onClick = { onUpdateMyCrew(selectedSpotId, selectedStatus, statusNote) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("update_crew_status_button")
                    ) {
                        Text("Update My Crew Status")
                    }
                }
            }
        }

        // Active Crew Roster
        item {
            EditorialSectionKicker("Cheer Crew (${crew.size})")
        }
        itemsIndexed(crew, key = { _, m -> m.id }) { _, member ->
            val spotName = bundle.schedule.firstOrNull { it.spot.id == member.assignedSpotId }?.spot?.name
                ?: "Unassigned station"
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${member.displayName} (${member.parsedRole().label})",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = spotName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (member.statusNote.isNotBlank()) {
                            Text(
                                text = member.statusNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = member.parsedStatus().label,
                                style = MilepostTextStyles.TelemetrySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        if (bundle.isOrganizer && member.id != bundle.plan.ownerId) {
                            TextButton(onClick = { memberToRemove = member }, enabled = !isBusy) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }

        // Live Split Check-Ins Log
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    EditorialSectionKicker("Live Runner Splits")
                    Text("${bundle.splits.size} Recorded Check-Ins", style = MaterialTheme.typography.titleMedium)
                }
                if (!bundle.isFinished) {
                    Button(
                        onClick = onOpenSplitSheet,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("crew_tab_log_split_button")
                    ) {
                        Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Log Split")
                    }
                }
            }
        }

        itemsIndexed(bundle.rejectedSplits, key = { _, split -> split.id }) { _, split ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${RaceFormatters.formatDistance(split.distanceKm, bundle.plan.useMiles)} split · Could not share",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = { onDismissRejectedSplit(split.id) }) { Text("Dismiss") }
            }
        }

        if (bundle.splits.isEmpty() && bundle.rejectedSplits.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No split check-ins logged yet. Tap Log Split when anyone in your crew spots ${bundle.plan.runnerName} or receives an official timing-mat alert.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            itemsIndexed(bundle.splits, key = { _, s -> s.id }) { _, split ->
                val isPending = split.id in bundle.pendingSplitIds
                val splitPace = if (split.distanceKm > 0.1) {
                    (split.elapsedSeconds / split.distanceKm).roundToInt()
                } else {
                    bundle.plan.targetPaceSecPerKm
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${RaceFormatters.formatDistance(split.distanceKm, bundle.plan.useMiles)} · ${RaceFormatters.formatDurationHms(split.elapsedSeconds)}",
                                style = MilepostTextStyles.TelemetryMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (isPending) "Saved on this phone · waiting to sync" else
                                    "Avg ${RaceFormatters.formatPace(splitPace, bundle.plan.useMiles)} · " +
                                        "Logged by ${split.verifiedAuthorName.ifBlank { "Unverified crew member" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (split.note.isNotBlank()) {
                                Text(split.note, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (!isPending && (split.recordedByUid == bundle.currentUserId || bundle.isOrganizer)) {
                            IconButton(onClick = { onDeleteSplit(split.id) }) {
                                Icon(
                                    Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete split check-in",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmRotate) {
        AlertDialog(
            onDismissRequest = { confirmRotate = false },
            title = { Text("Replace crew code?") },
            text = { Text("Anyone who still needs to join will need the new code. Current crew members keep access.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRotate = false
                        onRotateCrewCode()
                    },
                    enabled = !isBusy
                ) { Text("Replace code") }
            },
            dismissButton = { TextButton(onClick = { confirmRotate = false }) { Text("Cancel") } }
        )
    }

    memberToRemove?.let { member ->
        AlertDialog(
            onDismissRequest = { memberToRemove = null },
            title = { Text("Remove ${member.displayName}?") },
            text = { Text("This account will lose access to the plan and will not be able to rejoin with a crew code. Its split history will stay in the plan.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        memberToRemove = null
                        onRemoveCrewMember(member.id)
                    },
                    enabled = !isBusy
                ) { Text("Remove member") }
            },
            dismissButton = { TextButton(onClick = { memberToRemove = null }) { Text("Cancel") } }
        )
    }
}
