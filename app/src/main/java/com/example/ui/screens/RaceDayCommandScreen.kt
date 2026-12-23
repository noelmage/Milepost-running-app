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
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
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
import com.example.domain.AddressImportEngine
import com.example.domain.ComputedSpotSchedule
import com.example.domain.CrewMember
import com.example.domain.CrewRole
import com.example.domain.CrewStatus
import com.example.domain.RaceFormatters
import com.example.domain.RaceStatus
import com.example.domain.RoutePoint
import com.example.domain.SplitCheckIn
import com.example.domain.SpotType
import com.example.domain.UiState
import com.example.ui.components.EditorialCourseMap
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.components.FeasibilityBadge
import com.example.ui.components.MapSpotPin
import com.example.ui.components.MapsNavigationHelper
import com.example.ui.theme.MilepostTextStyles
import com.example.ui.theme.ParkingBlueDark
import com.example.ui.theme.ParkingBlueLight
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

    var showSplitSheet by rememberSaveable { mutableStateOf(false) }
    var splitSheetDefaultKm by rememberSaveable { mutableStateOf<Double?>(null) }
    var splitSheetDefaultElapsedSeconds by rememberSaveable { mutableStateOf<Int?>(null) }
    var showReoptimizeSheet by remember { mutableStateOf(false) }
    var showAddSpotSheet by remember { mutableStateOf(false) }
    var addStopInitialTab by remember { mutableIntStateOf(0) }
    var addStopInitialSpotType by remember { mutableStateOf(SpotType.CHEER) }
    var droppedSpotDistanceKm by remember { mutableStateOf<Double?>(null) }
    var droppedSpotPinPoint by remember { mutableStateOf<RoutePoint?>(null) }
    var showEditDetailsSheet by remember { mutableStateOf(false) }
    var editingBreakTimeItem by remember { mutableStateOf<ComputedSpotSchedule?>(null) }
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
    val rehearsing = bundle?.telemetry?.previewModeActive == true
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

    // Keep local spotting alarms aligned whenever live splits, skips, or edits shift ETAs
    val scheduleAlertSignature = remember(bundle?.plan?.id, bundle?.plan?.waveStartEpochMillis, bundle?.schedule) {
        bundle?.schedule?.joinToString("|") {
            "${it.spot.id}:${it.runnerEtaEpochMillis}:${it.passedByRunner}:${it.isSkippedByMe}:${it.isBreakStop}:${it.isParkingStop}:${it.parkByEpochMillis}:${it.recommendedLeavePrevEpochMillis}"
        }.orEmpty()
    }
    LaunchedEffect(bundle?.plan?.id, scheduleAlertSignature, alertsSummary.enabled, rehearsing) {
        if (rehearsing) return@LaunchedEffect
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
                        if (rehearsing) {
                            TextButton(onClick = { viewModel.setPreviewElapsedSeconds(null) }) { Text("Exit Dry-Run") }
                        } else if (bundle != null) {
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
                if (!isExpanded && !rehearsing && bundle != null) {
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
                        var cheerNumber = 0
                        data.schedule.map { item ->
                            val pinNumber = if (item.isBreakStop || item.isParkingStop) 0 else ++cheerNumber
                            MapSpotPin(
                                id = item.spot.id,
                                number = pinNumber,
                                name = item.spot.name,
                                latitude = item.spot.latitude,
                                longitude = item.spot.longitude,
                                feasibility = item.feasibility,
                                passed = item.passedByRunner,
                                isSkipped = item.isSkippedByMe,
                                isBreakStop = item.isBreakStop,
                                isParkingStop = item.isParkingStop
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
                        if (isExpanded && !rehearsing) {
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
                        val onDropSpotOnMap: ((RoutePoint) -> Unit)? = if (!data.isFinished && !rehearsing) {
                            { snapped ->
                                droppedSpotDistanceKm = snapped.km.coerceIn(0.5, data.plan.totalDistanceKm)
                                droppedSpotPinPoint = snapped
                                addStopInitialTab = 1
                                addStopInitialSpotType = SpotType.CHEER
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
                                when (if (rehearsing) RaceDayTab.ITINERARY else RaceDayTab.entries[activeTab]) {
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
                                                            droppedSpotPinPoint = null
                                                            addStopInitialTab = 0
                                                            addStopInitialSpotType = SpotType.CHEER
                                                            showAddSpotSheet = true
                                                        },
                                                        onOpenAddParking = {
                                                            droppedSpotDistanceKm = null
                                                            droppedSpotPinPoint = null
                                                            addStopInitialTab = 1
                                                            addStopInitialSpotType = SpotType.PARKING
                                                            showAddSpotSheet = true
                                                        },
                                                        onOpenAddBreak = {
                                                            droppedSpotDistanceKm = null
                                                            droppedSpotPinPoint = null
                                                            addStopInitialTab = 3
                                                            addStopInitialSpotType = SpotType.CHEER
                                                            showAddSpotSheet = true
                                                        },
                                                        onRemoveSpot = viewModel::removeSpot,
                                                        onMoveSpot = viewModel::moveSpot,
                                                        onResetOrderByMile = viewModel::resetOrderByCourseMile,
                                                        onRefreshAddressPins = { viewModel.refreshAddressPinLocations(context) },
                                                        onOpenEditDetails = { showEditDetailsSheet = true },
                                                        onEditBreakTime = { editingBreakTimeItem = it },
                                                        onCheckInSpot = viewModel::toggleItineraryCheckIn,
                                                        onToggleSkipSpot = viewModel::toggleSkipSpot,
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
                                                        runnerPosition = data.telemetry.runnerPosition.takeUnless { data.isFinished },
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
                                                    droppedSpotPinPoint = null
                                                    addStopInitialTab = 0
                                                    addStopInitialSpotType = SpotType.CHEER
                                                    showAddSpotSheet = true
                                                },
                                                onOpenAddParking = {
                                                    droppedSpotDistanceKm = null
                                                    droppedSpotPinPoint = null
                                                    addStopInitialTab = 1
                                                    addStopInitialSpotType = SpotType.PARKING
                                                    showAddSpotSheet = true
                                                },
                                                onOpenAddBreak = {
                                                    droppedSpotDistanceKm = null
                                                    droppedSpotPinPoint = null
                                                    addStopInitialTab = 3
                                                    addStopInitialSpotType = SpotType.CHEER
                                                    showAddSpotSheet = true
                                                },
                                                onRemoveSpot = viewModel::removeSpot,
                                                onMoveSpot = viewModel::moveSpot,
                                                onResetOrderByMile = viewModel::resetOrderByCourseMile,
                                                onRefreshAddressPins = { viewModel.refreshAddressPinLocations(context) },
                                                onOpenEditDetails = { showEditDetailsSheet = true },
                                                onEditBreakTime = { editingBreakTimeItem = it },
                                                onCheckInSpot = viewModel::toggleItineraryCheckIn,
                                                onToggleSkipSpot = viewModel::toggleSkipSpot,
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
                                                droppedSpotPinPoint = null
                                                addStopInitialTab = 0
                                                addStopInitialSpotType = SpotType.CHEER
                                                showAddSpotSheet = true
                                            },
                                            onDropSpotOnMap = onDropSpotOnMap,
                                            onJustPassedSpot = onQuickJustPassed,
                                            onDeleteSplit = viewModel::deleteSplit,
                                            onCheckInSpot = viewModel::toggleItineraryCheckIn,
                                            onToggleSkipSpot = viewModel::toggleSkipSpot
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

    if (rehearsing) return

    if (showSplitSheet && bundle != null) {
        LogSplitSheet(
            plan = bundle.plan,
            clockKnown = bundle.plan.parsedRaceStatus() == RaceStatus.LIVE || bundle.provisionalStart,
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
        AddStopHubSheet(
            plan = bundle.plan,
            routePoints = bundle.routePoints,
            schedule = bundle.schedule,
            suggestions = bundle.suggestedSpots,
            initialTab = addStopInitialTab,
            initialSpotType = addStopInitialSpotType,
            initialDistanceKm = droppedSpotDistanceKm,
            initialPinPoint = droppedSpotPinPoint,
            onDismiss = {
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                droppedSpotPinPoint = null
            },
            onAddSuggestedSpot = { candidate ->
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                droppedSpotPinPoint = null
                viewModel.addSuggestedSpot(candidate)
            },
            onAddCustomSpot = { name, km, crowd, transit, insertIndex ->
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                droppedSpotPinPoint = null
                viewModel.addCustomSpot(name, km, crowd, transit, insertIndex)
            },
            onAddAddressSpot = { name, address, km, lat, lng, type, note, tip, insertIndex ->
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                droppedSpotPinPoint = null
                viewModel.addAddressSpot(name, address, km, lat, lng, type, note, tip, insertIndex)
            },
            onImportBulkStops = { items, replaceExisting ->
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                droppedSpotPinPoint = null
                viewModel.importBulkStops(items, replaceExisting)
            },
            onAddBreakStop = { name, category, afterSpotId, lat, lng, stayMins, startEpochMillis, note ->
                showAddSpotSheet = false
                droppedSpotDistanceKm = null
                droppedSpotPinPoint = null
                viewModel.addBreakStop(name, category, afterSpotId, lat, lng, stayMins, startEpochMillis, note)
            }
        )
    }

    editingBreakTimeItem?.let { breakItem ->
        val initialEpoch = breakItem.spot.plannedStartEpochMillis.takeIf { it > 0L }
            ?: breakItem.breakArriveEpochMillis
            ?: bundle?.plan?.waveStartEpochMillis
            ?: System.currentTimeMillis()
        EditBreakTimeDialog(
            spotName = breakItem.spot.name,
            currentEpochMillis = initialEpoch,
            stayMinutes = breakItem.spot.plannedStayMinutes.coerceAtLeast(5),
            onDismiss = { editingBreakTimeItem = null },
            onConfirm = { newEpoch ->
                editingBreakTimeItem = null
                viewModel.updateBreakStartTime(breakItem.spot.id, newEpoch)
            }
        )
    }

    if (showEditDetailsSheet && bundle != null) {
        EditPlanDetailsSheet(
            plan = bundle.plan,
            isOrganizer = bundle.isOrganizer,
            currentRoutePointCount = bundle.routePoints.size,
            onDismiss = { showEditDetailsSheet = false },
            onCorrectStart = { expected, corrected ->
                showEditDetailsSheet = false
                viewModel.correctInferredStart(expected, corrected)
            },
            onReplaceCourseRoute = if (bundle.isOrganizer && !bundle.isFinished) {
                { parsedCourse ->
                    showEditDetailsSheet = false
                    viewModel.replaceCourseWithImportedRoute(parsedCourse)
                }
            } else {
                null
            },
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
    onOpenAddParking: () -> Unit,
    onOpenAddBreak: () -> Unit,
    onRemoveSpot: (String) -> Unit,
    onMoveSpot: (spotId: String, delta: Int) -> Unit,
    onResetOrderByMile: () -> Unit,
    onRefreshAddressPins: () -> Unit,
    onOpenEditDetails: () -> Unit,
    onEditBreakTime: (ComputedSpotSchedule) -> Unit,
    onCheckInSpot: (spotId: String, spotName: String, undo: Boolean) -> Unit,
    onToggleSkipSpot: (String) -> Unit,
    onJustPassedSpot: (ComputedSpotSchedule) -> Unit,
    onDeleteSplit: (String) -> Unit
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.3f
    val parkingAccent = if (isDark) ParkingBlueDark else ParkingBlueLight
    var isReordering by remember { mutableStateOf(false) }
    LaunchedEffect(bundle.isFinished, bundle.schedule.size) {
        if (bundle.isFinished || bundle.schedule.size < 2) {
            isReordering = false
        }
    }
    val cheerCount = remember(bundle.schedule) { bundle.schedule.count { it.spot.isCheerStop() } }
    val parkingCount = remember(bundle.schedule) { bundle.schedule.count { it.isParkingStop } }
    val breakCount = remember(bundle.schedule) { bundle.schedule.count { it.isBreakStop } }
    val stalePinCount = remember(bundle.schedule, bundle.routePoints) {
        AddressImportEngine.countStalePins(
            spots = bundle.schedule.map { it.spot },
            routePoints = bundle.routePoints
        )
    }
    val cheerIndexById = remember(bundle.schedule) {
        var idx = 0
        bundle.schedule.associate { item ->
            item.spot.id to if (item.isBreakStop || item.isParkingStop) -1 else idx++
        }
    }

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
                    runnerPosition = bundle.telemetry.runnerPosition.takeUnless { bundle.isFinished },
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

        if (bundle.telemetry.previewModeActive) {
            itemsIndexed(bundle.schedule, key = { _, item -> item.spot.id }) { _, item ->
                val label = when {
                    item.isSkippedByMe -> "Skipped"
                    item.passedByRunner -> "Passed"
                    item.spot.id == bundle.telemetry.nextSpot?.spot?.id -> "Next stop"
                    else -> "Upcoming"
                }
                Column {
                    Text(item.spot.name, style = MaterialTheme.typography.titleSmall)
                    Text("${RaceFormatters.formatClockTime(item.runnerEtaEpochMillis)} · $label")
                }
            }
            return@LazyColumn
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    EditorialSectionKicker("Viewing Itinerary")
                    val parkingSuffix = if (parkingCount > 0) " + $parkingCount Park" else ""
                    val breakSuffix = if (breakCount > 0) " + $breakCount Break${if (breakCount == 1) "" else "s"}" else ""
                    Text(
                        text = "$cheerCount Stations$parkingSuffix$breakSuffix · ${bundle.plan.parsedTravelMode().shortLabel}",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!bundle.isFinished) {
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        if (bundle.schedule.isNotEmpty()) {
                            IconButton(
                                onClick = { isReordering = !isReordering },
                                modifier = Modifier.testTag("toggle_reorder_spots_button")
                            ) {
                                Icon(
                                    imageVector = if (isReordering) Icons.Filled.Check else Icons.Filled.SwapVert,
                                    contentDescription = if (isReordering) "Done reordering stops" else "Reorder itinerary stops",
                                    tint = if (isReordering) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        IconButton(
                            onClick = onOpenAddParking,
                            modifier = Modifier.testTag("add_parking_stop_button")
                        ) {
                            Icon(
                                Icons.Filled.LocalParking,
                                contentDescription = "Add parking pin by address",
                                tint = parkingAccent
                            )
                        }
                        IconButton(
                            onClick = onOpenAddBreak,
                            modifier = Modifier.testTag("add_break_stop_button")
                        ) {
                            Icon(
                                Icons.Filled.LocalCafe,
                                contentDescription = "Add food or regroup break stop",
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        IconButton(
                            onClick = onOpenAddSpot,
                            modifier = Modifier.testTag("add_custom_spot_button")
                        ) {
                            Icon(Icons.Filled.AddLocationAlt, contentDescription = "Add suggested, address, or bulk stops")
                        }
                        IconButton(onClick = onOpenReoptimize) {
                            Icon(Icons.Filled.Tune, contentDescription = "Re-optimize viewing spots")
                        }
                    }
                }
            }
        }

        if (isReordering && !bundle.isFinished) {
            val hasSyncableStops = bundle.schedule.any { !it.isBreakStop }
            item(key = "reorder_mode_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "REORDER ITINERARY",
                                    style = MilepostTextStyles.EditorialKicker,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "Use arrows on any card to move it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            TextButton(
                                onClick = { isReordering = false },
                                modifier = Modifier.testTag("done_reordering_button")
                            ) {
                                Text("Done")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TextButton(
                                onClick = onResetOrderByMile,
                                enabled = !isBusy,
                                modifier = Modifier.testTag("sort_by_mile_button")
                            ) {
                                Text("Sort by ${if (bundle.plan.useMiles) "Mile" else "Km"}")
                            }
                            if (hasSyncableStops) {
                                TextButton(
                                    onClick = onRefreshAddressPins,
                                    enabled = !isBusy,
                                    modifier = Modifier.testTag("refresh_address_pins_button")
                                ) {
                                    Text("Re-sync Pins")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (stalePinCount > 0 && !bundle.isFinished) {
            item(key = "stale_pins_sync_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "COURSE PINS OUT OF SYNC",
                                    style = MilepostTextStyles.EditorialKicker,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "$stalePinCount saved stop pin${if (stalePinCount == 1) "" else "s"} still use older coordinates from before the course update.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onRefreshAddressPins,
                                enabled = !isBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("stale_pins_resync_now_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (isBusy) "Re-syncing…" else "Re-sync Pins Now")
                            }
                            if (bundle.isOrganizer) {
                                OutlinedButton(
                                    onClick = onOpenEditDetails,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("stale_pins_import_gpx_button")
                                ) {
                                    Text("Import GPX/KML")
                                }
                            }
                        }
                    }
                }
            }
        }

        itemsIndexed(bundle.schedule, key = { _, item -> item.spot.id }) { idx, item ->
            val assignedCrew = bundle.crew.filter { it.assignedSpotId == item.spot.id }
            val checkedInHere = bundle.myCrewEntry?.isCheckedInAt(item.spot.id) == true
            val matchingSplit = if (item.isBreakStop || item.isParkingStop) {
                null
            } else {
                bundle.splits.lastOrNull { split ->
                    abs(split.distanceKm - item.spot.distanceKm) < 0.08
                }
            }
            val canUndoSplit = matchingSplit != null &&
                matchingSplit.id !in bundle.pendingSplitIds &&
                (bundle.isOrganizer || matchingSplit.recordedByUid == bundle.currentUserId)
            ViewingSpotGuidebookCard(
                index = cheerIndexById[item.spot.id]?.takeIf { it >= 0 } ?: idx,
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
                        label = item.spot.name,
                        drivingMode = item.isParkingStop,
                        address = bundle.plan.resolveSpotAddress(item.spot)
                    )
                },
                onCheckInHere = { onCheckInSpot(item.spot.id, item.spot.name, checkedInHere) },
                onToggleSkip = { onToggleSkipSpot(item.spot.id) },
                onJustPassed = { onJustPassedSpot(item) },
                onUndoSplit = { matchingSplit?.let { onDeleteSplit(it.id) } },
                onEditBreakTime = { onEditBreakTime(item) },
                onRemove = { onRemoveSpot(item.spot.id) },
                reorderMode = isReordering && !bundle.isFinished,
                schedulePosition = idx,
                totalStopsCount = bundle.schedule.size,
                onMoveUp = { onMoveSpot(item.spot.id, -1) },
                onMoveDown = { onMoveSpot(item.spot.id, 1) },
                displayAddress = bundle.plan.resolveSpotAddress(item.spot)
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
            if (bundle.isFinished && !t.previewModeActive) {
                EditorialSectionKicker("Race finished")
                val finish = bundle.confirmedFinish
                if (finish != null) {
                    Text("Finish sighting · " + RaceFormatters.formatDurationHms(finish))
                } else {
                    Text("Finish time unknown", style = MaterialTheme.typography.titleLarge)
                    val last = bundle.splits.filterNot { it.id in bundle.pendingSplitIds }.maxByOrNull { it.elapsedSeconds }
                    if (last != null) {
                        Text("Last sighting · " + RaceFormatters.formatDistance(last.distanceKm, bundle.plan.useMiles) +
                            " · " + RaceFormatters.formatDurationHms(last.elapsedSeconds))
                    }
                }
            } else {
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
                            text = (if (bundle.plan.startTimeCorrected) "Corrected start " else if (bundle.plan.startTimeSetBySplit || bundle.provisionalStart) "Inferred start " else "Wave ") + "${RaceFormatters.formatClockTime(bundle.raceStartEpochMillis)} · Est. ${RaceFormatters.formatDistanceValue(t.estimatedDistanceKm, bundle.plan.useMiles)} / ${RaceFormatters.formatDistanceValue(bundle.plan.totalDistanceKm, bundle.plan.useMiles)}",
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
            }

            // Dry-Run Preview Scrubber when Planned
            if (status == RaceStatus.PLANNED || t.previewModeActive) {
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
                                Text("Exit Dry-Run", style = MaterialTheme.typography.labelMedium)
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
            if (t.previewModeActive) {
                Text("Read-only rehearsal. Your crew won’t see this preview.")
            } else if (!bundle.isFinished) {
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
    onCheckInSpot: (spotId: String, spotName: String, undo: Boolean) -> Unit,
    onToggleSkipSpot: (String) -> Unit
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
            runnerPosition = bundle.telemetry.runnerPosition.takeUnless { bundle.isFinished },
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
                    Text("Add Stop")
                }
            }
        }

        if (activeSpot != null) {
            val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.3f
            val parkingAccent = if (isDark) ParkingBlueDark else ParkingBlueLight
            val checkedInHere = bundle.myCrewEntry?.isCheckedInAt(activeSpot.spot.id) == true
            val matchingSplit = if (activeSpot.isBreakStop || activeSpot.isParkingStop) {
                null
            } else {
                bundle.splits.lastOrNull { split ->
                    abs(split.distanceKm - activeSpot.spot.distanceKm) < 0.08
                }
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
                            val subtitle = when {
                                activeSpot.isBreakStop -> {
                                    val leaveBy = activeSpot.recommendedLeavePrevEpochMillis
                                    if (leaveBy != null && activeSpot.nextAttendedCheerSpotName != null) {
                                        "Break (${activeSpot.spot.plannedStayMinutes}m) · Leave by ${RaceFormatters.formatClockTime(leaveBy)}"
                                    } else {
                                        "Break (${activeSpot.spot.plannedStayMinutes}m) · Post-race hangout"
                                    }
                                }
                                activeSpot.isParkingStop -> {
                                    val parkBy = activeSpot.parkByEpochMillis ?: activeSpot.runnerEtaEpochMillis
                                    val walkMins = activeSpot.parkingWalkMinutes ?: 0
                                    val walkPart = if (walkMins > 0) " · ${walkMins}m walk" else ""
                                    "Parking · Park by ${RaceFormatters.formatClockTime(parkBy)}$walkPart"
                                }
                                else -> {
                                    "${RaceFormatters.formatDistance(activeSpot.spot.distanceKm, bundle.plan.useMiles)} · ETA ${RaceFormatters.formatClockTime(activeSpot.runnerEtaEpochMillis)}"
                                }
                            }
                            Text(
                                text = subtitle,
                                style = MilepostTextStyles.TelemetrySmall,
                                color = when {
                                    activeSpot.isBreakStop -> MaterialTheme.colorScheme.tertiary
                                    activeSpot.isParkingStop -> parkingAccent
                                    else -> MaterialTheme.colorScheme.primary
                                }
                            )
                        }
                        if (!activeSpot.isBreakStop && !activeSpot.isSkippedByMe) {
                            FeasibilityBadge(activeSpot.feasibility, activeSpot.marginMinutes)
                        }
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                MapsNavigationHelper.openInMaps(
                                    context = context,
                                    latitude = activeSpot.spot.latitude,
                                    longitude = activeSpot.spot.longitude,
                                    label = activeSpot.spot.name,
                                    drivingMode = activeSpot.isParkingStop,
                                    address = bundle.plan.resolveSpotAddress(activeSpot.spot)
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Icon(Icons.Filled.Navigation, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (activeSpot.isParkingStop) "Drive" else "Maps")
                        }
                        if (!activeSpot.isBreakStop && !activeSpot.isSkippedByMe) {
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
                                Text(
                                    when {
                                        checkedInHere -> "Undo"
                                        activeSpot.isParkingStop -> "Parked"
                                        else -> "I'm Here"
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                        IconButton(
                            onClick = { onToggleSkipSpot(activeSpot.spot.id) },
                            enabled = !isBusy,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("map_skip_spot_${activeSpot.spot.id}")
                        ) {
                            Icon(
                                imageVector = if (activeSpot.isSkippedByMe) Icons.Filled.AddCircleOutline else Icons.Filled.VisibilityOff,
                                contentDescription = if (activeSpot.isSkippedByMe) "Attend ${activeSpot.spot.name}" else "Skip ${activeSpot.spot.name}",
                                tint = if (activeSpot.isSkippedByMe) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (activeSpot.spot.isCheerStop() && !activeSpot.isSkippedByMe) {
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
