package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.NearbyBreakPlacesRepository
import com.example.data.NearbyPlacesState
import com.example.domain.BreakCategory
import com.example.domain.CandidateSpot
import com.example.domain.CheerPlan
import com.example.domain.ComputedSpotSchedule
import com.example.domain.LocationInputResolver
import com.example.domain.RaceFormatters
import com.example.domain.ResolvedBreakLocation
import com.example.domain.RoutePoint
import com.example.domain.SpotDifficulty
import com.example.domain.SuggestedSpotOption
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.theme.MilepostTextStyles
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

fun breakCategoryIcon(category: BreakCategory): ImageVector = when (category) {
    BreakCategory.COFFEE -> Icons.Filled.LocalCafe
    BreakCategory.FOOD -> Icons.Filled.Restaurant
    BreakCategory.REGROUP -> Icons.Filled.Groups
    BreakCategory.REST -> Icons.Filled.Park
}

@Composable
fun SpotDifficultyBadge(
    difficulty: SpotDifficulty,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = when (difficulty) {
        SpotDifficulty.EASY -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        SpotDifficulty.TIGHT -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        SpotDifficulty.STRETCH -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
    ) {
        Text(
            text = difficulty.label,
            style = MilepostTextStyles.TelemetrySmall,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun SuggestedSpotsPickerContent(
    suggestions: List<SuggestedSpotOption>,
    useMiles: Boolean,
    allowToggleRemoval: Boolean,
    canRemoveMore: Boolean = true,
    onActionSpot: (CandidateSpot) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableStateOf<SpotDifficulty?>(null) }

    val easyCount = remember(suggestions) { suggestions.count { it.difficulty == SpotDifficulty.EASY } }
    val tightCount = remember(suggestions) { suggestions.count { it.difficulty == SpotDifficulty.TIGHT } }
    val stretchCount = remember(suggestions) { suggestions.count { it.difficulty == SpotDifficulty.STRETCH } }

    val filtered = remember(suggestions, selectedFilter) {
        if (selectedFilter == null) suggestions else suggestions.filter { it.difficulty == selectedFilter }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedFilter == null,
                onClick = { selectedFilter = null },
                label = { Text("All (${suggestions.size})") },
                modifier = Modifier.testTag("filter_difficulty_all")
            )
            FilterChip(
                selected = selectedFilter == SpotDifficulty.EASY,
                onClick = { selectedFilter = SpotDifficulty.EASY },
                label = { Text("Easy ($easyCount)") },
                modifier = Modifier.testTag("filter_difficulty_easy")
            )
            FilterChip(
                selected = selectedFilter == SpotDifficulty.TIGHT,
                onClick = { selectedFilter = SpotDifficulty.TIGHT },
                label = { Text("Tight ($tightCount)") },
                modifier = Modifier.testTag("filter_difficulty_tight")
            )
            FilterChip(
                selected = selectedFilter == SpotDifficulty.STRETCH,
                onClick = { selectedFilter = SpotDifficulty.STRETCH },
                label = { Text("Squad Split ($stretchCount)") },
                modifier = Modifier.testTag("filter_difficulty_stretch")
            )
        }

        if (filtered.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No course spots fall in this difficulty bucket right now. Try another filter or skip a stop to open up more easy hops.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            filtered.forEachIndexed { idx, option ->
                SuggestedSpotRowCard(
                    option = option,
                    useMiles = useMiles,
                    allowToggleRemoval = allowToggleRemoval,
                    canRemoveMore = canRemoveMore,
                    onAction = { onActionSpot(option.candidate) },
                    testTag = "suggested_spot_action_$idx"
                )
            }
        }
    }
}

@Composable
private fun SuggestedSpotRowCard(
    option: SuggestedSpotOption,
    useMiles: Boolean,
    allowToggleRemoval: Boolean,
    canRemoveMore: Boolean,
    onAction: () -> Unit,
    testTag: String
) {
    val candidate = option.candidate
    Surface(
        color = if (option.alreadyInPlan) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (option.alreadyInPlan) MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = candidate.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${RaceFormatters.formatDistance(candidate.distanceKm, useMiles)} · ETA ${RaceFormatters.formatClockTime(option.runnerEtaEpochMillis)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(8.dp))
                SpotDifficultyBadge(difficulty = option.difficulty)
            }

            Text(
                text = option.reasonText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (candidate.crowdNote.isNotBlank()) {
                Text(
                    text = candidate.crowdNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = candidate.transitTip.ifBlank { "Use Maps handoff for live directions" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                if (option.alreadyInPlan && !allowToggleRemoval) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "In Plan",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                } else if (option.alreadyInPlan && allowToggleRemoval) {
                    OutlinedButton(
                        onClick = onAction,
                        enabled = canRemoveMore,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(testTag)
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Selected", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Button(
                        onClick = onAction,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(testTag)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreatePlanSuggestedSpotsSheet(
    suggestions: List<SuggestedSpotOption>,
    selectedCount: Int,
    hasCustomSpotEdits: Boolean,
    useMiles: Boolean,
    onToggleSpot: (CandidateSpot) -> Unit,
    onResetToAuto: () -> Unit,
    onDismiss: () -> Unit
) {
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    EditorialSectionKicker("Difficulty-Ranked Spots")
                    Text("Pick Your Cheer Stations", style = MaterialTheme.typography.headlineSmall)
                }
                if (hasCustomSpotEdits) {
                    TextButton(
                        onClick = onResetToAuto,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("sheet_reset_auto_spots_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset Auto")
                    }
                }
            }

            Text(
                text = "$selectedCount spots in plan · Ranked live by transit margin so your crew can spread out or avoid crowded corners.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SuggestedSpotsPickerContent(
                suggestions = suggestions,
                useMiles = useMiles,
                allowToggleRemoval = true,
                canRemoveMore = selectedCount > 1,
                onActionSpot = onToggleSpot
            )

            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("done_suggested_spots_button")
            ) {
                Text("Done ($selectedCount Selected)")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddStopHubSheet(
    plan: CheerPlan,
    schedule: List<ComputedSpotSchedule>,
    suggestions: List<SuggestedSpotOption>,
    initialTab: Int = 0,
    initialDistanceKm: Double? = null,
    initialPinPoint: RoutePoint? = null,
    onDismiss: () -> Unit,
    onAddSuggestedSpot: (CandidateSpot) -> Unit,
    onAddCustomSpot: (name: String, distanceKm: Double, crowdNote: String, transitTip: String) -> Unit,
    onAddBreakStop: (
        name: String,
        category: BreakCategory,
        afterSpotId: String?,
        latitude: Double?,
        longitude: Double?,
        plannedStayMinutes: Int,
        plannedStartEpochMillis: Long,
        note: String
    ) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember(initialTab, initialDistanceKm) {
        mutableIntStateOf(if (initialDistanceKm != null) 1 else initialTab.coerceIn(0, 2))
    }

    // Custom Cheer tab state
    val maxKm = plan.totalDistanceKm.coerceAtLeast(1.0)
    var customName by remember { mutableStateOf("") }
    var customDistanceKm by remember(initialDistanceKm) {
        mutableDoubleStateOf((initialDistanceKm ?: (maxKm * 0.5)).coerceIn(0.5, maxKm))
    }
    var customCrowdNote by remember { mutableStateOf("") }
    var customTransitTip by remember { mutableStateOf("") }

    // Break stop tab state
    val coroutineScope = rememberCoroutineScope()
    val cheerSpots = remember(schedule) {
        schedule.filterNot { it.isBreakStop }.map { it.spot }
    }
    var breakCategory by remember { mutableStateOf(BreakCategory.COFFEE) }
    var breakName by remember { mutableStateOf("") }
    var afterSpotId by remember(cheerSpots) {
        mutableStateOf(cheerSpots.firstOrNull()?.id)
    }
    var plannedStayMinutes by remember { mutableIntStateOf(30) }
    var breakStartEpochMillis by remember(plan.waveStartEpochMillis, afterSpotId) {
        mutableLongStateOf(
            suggestBreakStartEpochMillis(
                plan = plan,
                schedule = schedule,
                afterSpotId = afterSpotId,
                stayMinutes = plannedStayMinutes
            )
        )
    }
    var breakNote by remember { mutableStateOf("") }
    var locationInput by remember { mutableStateOf("") }
    var resolvedLocation by remember(initialPinPoint) {
        mutableStateOf(
            initialPinPoint?.let {
                ResolvedBreakLocation(it.lat, it.lng, "Course Map Pin")
            }
        )
    }
    var isResolvingLocation by remember { mutableStateOf(false) }
    var locationError by remember { mutableStateOf<String?>(null) }
    var showManualLatLng by remember { mutableStateOf(false) }
    var pinLatText by remember(initialPinPoint) {
        mutableStateOf(initialPinPoint?.let { String.format(Locale.US, "%.5f", it.lat) }.orEmpty())
    }
    var pinLngText by remember(initialPinPoint) {
        mutableStateOf(initialPinPoint?.let { String.format(Locale.US, "%.5f", it.lng) }.orEmpty())
    }

    val referenceSpot = remember(cheerSpots, afterSpotId) {
        cheerSpots.firstOrNull { it.id == afterSpotId } ?: cheerSpots.firstOrNull()
    }
    val context = LocalContext.current
    var selectedNearbyPlaceId by remember { mutableStateOf<Long?>(null) }
    var nearbyRetryCounter by remember(referenceSpot?.latitude, referenceSpot?.longitude) {
        mutableIntStateOf(0)
    }
    var nearbyPlacesState by remember(referenceSpot?.latitude, referenceSpot?.longitude) {
        val cached = referenceSpot?.let {
            NearbyBreakPlacesRepository.getCachedInMemory(it.latitude, it.longitude)
        }
        mutableStateOf<NearbyPlacesState>(
            when {
                referenceSpot == null -> NearbyPlacesState.Idle
                cached != null -> NearbyPlacesState.Loaded(cached)
                else -> NearbyPlacesState.Loading
            }
        )
    }

    LaunchedEffect(selectedTab, referenceSpot?.latitude, referenceSpot?.longitude, nearbyRetryCounter) {
        if (selectedTab != 2) return@LaunchedEffect
        val anchor = referenceSpot
        if (anchor == null) {
            nearbyPlacesState = NearbyPlacesState.Idle
            return@LaunchedEffect
        }
        val forceRefresh = nearbyRetryCounter > 0
        if (!forceRefresh) {
            NearbyBreakPlacesRepository.getCachedInMemory(anchor.latitude, anchor.longitude)?.let { cached ->
                nearbyPlacesState = NearbyPlacesState.Loaded(cached)
                return@LaunchedEffect
            }
        }
        nearbyPlacesState = NearbyPlacesState.Loading
        val loaded = NearbyBreakPlacesRepository.loadNearbyPlaces(
            context = context.applicationContext,
            anchorLat = anchor.latitude,
            anchorLng = anchor.longitude,
            forceRefresh = forceRefresh
        )
        nearbyPlacesState = if (loaded != null) {
            NearbyPlacesState.Loaded(loaded)
        } else {
            NearbyPlacesState.Unavailable
        }
    }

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
                .padding(bottom = 8.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EditorialSectionKicker("Add To Itinerary")
                Text("Expand Your Race-Day Plan", style = MaterialTheme.typography.headlineSmall)
            }

            Spacer(Modifier.height(10.dp))

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Suggested", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(Icons.Filled.Explore, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("add_stop_tab_suggested")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Custom Pin", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("add_stop_tab_custom")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Food / Break", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(Icons.Filled.LocalCafe, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("add_stop_tab_break")
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    0 -> {
                        Text(
                            text = "Ranked live against your non-skipped stops so you can pick quieter spots or coordinate a squad split.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SuggestedSpotsPickerContent(
                            suggestions = suggestions,
                            useMiles = plan.useMiles,
                            allowToggleRemoval = false,
                            onActionSpot = { candidate ->
                                onAddSuggestedSpot(candidate)
                                onDismiss()
                            }
                        )
                    }

                    1 -> {
                        OutlinedTextField(
                            value = customName,
                            onValueChange = { customName = it.take(75) },
                            label = { Text("Spot Name / Intersection") },
                            placeholder = { Text("e.g. Mile 18 Shady Corner") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("custom_spot_name_input")
                        )

                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Position Along Course", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = RaceFormatters.formatDistanceValue(customDistanceKm, plan.useMiles),
                                    style = MilepostTextStyles.TelemetryMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = customDistanceKm.toFloat(),
                                onValueChange = { customDistanceKm = it.toDouble() },
                                valueRange = 0.5f..maxKm.toFloat()
                            )
                        }

                        OutlinedTextField(
                            value = customCrowdNote,
                            onValueChange = { customCrowdNote = it.take(180) },
                            label = { Text("Side of Road / Landmark Note") },
                            placeholder = { Text("e.g. Right side in front of library steps") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = customTransitTip,
                            onValueChange = { customTransitTip = it.take(180) },
                            label = { Text("Transit / Walking Tip") },
                            placeholder = { Text("e.g. Exit south stairs at Main St Station") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            onClick = { onAddCustomSpot(customName, customDistanceKm, customCrowdNote, customTransitTip) },
                            enabled = customName.trim().isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("confirm_add_spot_button")
                        ) {
                            Text("Add Viewing Spot")
                        }
                    }

                    2 -> {
                        Text("Category", style = MaterialTheme.typography.titleSmall)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BreakCategory.entries.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { category ->
                                        val selected = breakCategory == category
                                        Surface(
                                            color = if (selected) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 52.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { breakCategory = category }
                                                .testTag("break_category_${category.name.lowercase()}")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = breakCategoryIcon(category),
                                                    contentDescription = category.label,
                                                    tint = if (selected) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Text(
                                                    text = category.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (selected) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Schedule After Which Cheer Stop?", style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = afterSpotId == null,
                                    onClick = { afterSpotId = null },
                                    label = { Text("Before #1") },
                                    modifier = Modifier.testTag("break_after_before_first")
                                )
                                cheerSpots.forEachIndexed { idx, spot ->
                                    val isLast = idx == cheerSpots.lastIndex
                                    FilterChip(
                                        selected = afterSpotId == spot.id,
                                        onClick = { afterSpotId = spot.id },
                                        label = {
                                            Text(
                                                text = if (isLast) "After #${idx + 1} (Post-Race)"
                                                else "After #${idx + 1} · ${spot.name}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier.testTag("break_after_spot_$idx")
                                    )
                                }
                            }
                        }

                        BreakMeetupTimeCard(
                            timeEpochMillis = breakStartEpochMillis,
                            stayMinutes = plannedStayMinutes,
                            onTimeChanged = { breakStartEpochMillis = it }
                        )

                        NearbyBreakSuggestionsSection(
                            selectedCategory = breakCategory,
                            anchorName = referenceSpot?.name,
                            useMiles = plan.useMiles,
                            plannedStayMinutes = plannedStayMinutes,
                            selectedPlaceId = selectedNearbyPlaceId,
                            state = nearbyPlacesState,
                            onRetry = { nearbyRetryCounter += 1 },
                            onFillPlace = { place ->
                                selectedNearbyPlaceId = place.id
                                breakName = place.name
                                resolvedLocation = ResolvedBreakLocation(
                                    latitude = place.latitude,
                                    longitude = place.longitude,
                                    sourceLabel = if (place.addressHint.isNotBlank()) {
                                        "OpenStreetMap · ${place.addressHint}"
                                    } else {
                                        "OpenStreetMap"
                                    },
                                    suggestedName = place.name
                                )
                                locationInput = ""
                                locationError = null
                                showManualLatLng = false
                                if (breakNote.isBlank() && place.subtitle.isNotBlank()) {
                                    breakNote = place.subtitle
                                }
                            },
                            onQuickAddPlace = { place ->
                                onAddBreakStop(
                                    place.name,
                                    place.category,
                                    afterSpotId,
                                    place.latitude,
                                    place.longitude,
                                    plannedStayMinutes,
                                    breakStartEpochMillis,
                                    breakNote.ifBlank { place.subtitle }
                                )
                            }
                        )

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        )

                        EditorialSectionKicker("Or Customize Break Details")

                        OutlinedTextField(
                            value = breakName,
                            onValueChange = {
                                breakName = it.take(75)
                                selectedNearbyPlaceId = null
                            },
                            label = { Text("Stop Name") },
                            placeholder = { Text("e.g. Tatte Bakery, Park Bench, Taproom") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("break_name_input")
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Planned Hangout Time", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${plannedStayMinutes} min",
                                    style = MilepostTextStyles.TelemetryMedium,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(15, 30, 45, 60).forEach { mins ->
                                    FilterChip(
                                        selected = plannedStayMinutes == mins,
                                        onClick = { plannedStayMinutes = mins },
                                        label = { Text("${mins}m") },
                                        modifier = Modifier.testTag("break_stay_${mins}m")
                                    )
                                }
                            }
                            Slider(
                                value = plannedStayMinutes.toFloat(),
                                onValueChange = { plannedStayMinutes = (it / 5f).roundToInt() * 5 },
                                valueRange = 10f..120f
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Location (Google Maps Link or Plus Code)",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = locationInput,
                                    onValueChange = {
                                        locationInput = it.take(300)
                                        locationError = null
                                        if (resolvedLocation != null) resolvedLocation = null
                                    },
                                    label = { Text("Maps link or Plus Code") },
                                    placeholder = { Text("maps.app.goo.gl/... or 8VWX+2G") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("break_location_input")
                                )
                                OutlinedButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            isResolvingLocation = true
                                            locationError = null
                                            val result = LocationInputResolver.resolve(
                                                rawInput = locationInput,
                                                referenceLat = referenceSpot?.latitude,
                                                referenceLng = referenceSpot?.longitude
                                            )
                                            isResolvingLocation = false
                                            result.fold(
                                                onSuccess = { loc ->
                                                    resolvedLocation = loc
                                                    showManualLatLng = false
                                                    if (breakName.isBlank() && !loc.suggestedName.isNullOrBlank()) {
                                                        breakName = loc.suggestedName
                                                    }
                                                },
                                                onFailure = { err ->
                                                    locationError = err.message ?: "Could not resolve location."
                                                }
                                            )
                                        }
                                    },
                                    enabled = locationInput.trim().isNotEmpty() && !isResolvingLocation,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .height(54.dp)
                                        .testTag("resolve_break_location_button")
                                ) {
                                    if (isResolvingLocation) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(Icons.Filled.PinDrop, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Locate")
                                    }
                                }
                            }

                            val confirmedLoc = resolvedLocation
                            if (confirmedLoc != null) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("resolved_break_location_badge")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "Pinned via ${confirmedLoc.sourceLabel} (${String.format(Locale.US, "%.4f, %.4f", confirmedLoc.latitude, confirmedLoc.longitude)})",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                resolvedLocation = null
                                                locationInput = ""
                                                selectedNearbyPlaceId = null
                                            },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Clear resolved location",
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            } else if (locationError != null) {
                                Text(
                                    text = locationError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            } else {
                                Text(
                                    text = "Leave blank to pin near the course, or paste a Google Maps share link or Plus Code (short local codes work offline).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Tertiary fallback: manual Latitude / Longitude entry
                            TextButton(
                                onClick = {
                                    showManualLatLng = !showManualLatLng
                                    if (showManualLatLng) {
                                        resolvedLocation = null
                                        locationError = null
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("toggle_manual_lat_lng_button")
                            ) {
                                Text(
                                    text = if (showManualLatLng) "Hide manual coordinates" else "Or enter Lat / Lng manually",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (showManualLatLng) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = pinLatText,
                                        onValueChange = { pinLatText = it.take(16) },
                                        label = { Text("Latitude") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = pinLngText,
                                        onValueChange = { pinLngText = it.take(16) },
                                        label = { Text("Longitude") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = breakNote,
                            onValueChange = { breakNote = it.take(180) },
                            label = { Text("Note for Crew (optional)") },
                            placeholder = { Text("e.g. Grab pastries & meet at the back patio") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            onClick = {
                                val currentConfirmed = resolvedLocation
                                val rawLocText = locationInput.trim()
                                if (currentConfirmed != null) {
                                    onAddBreakStop(
                                        breakName,
                                        breakCategory,
                                        afterSpotId,
                                        currentConfirmed.latitude,
                                        currentConfirmed.longitude,
                                        plannedStayMinutes,
                                        breakStartEpochMillis,
                                        breakNote
                                    )
                                } else if (rawLocText.isNotEmpty() && !showManualLatLng) {
                                    // Auto-resolve pasted link or Plus Code on submit if user skipped Locate
                                    coroutineScope.launch {
                                        isResolvingLocation = true
                                        locationError = null
                                        val result = LocationInputResolver.resolve(
                                            rawInput = rawLocText,
                                            referenceLat = referenceSpot?.latitude,
                                            referenceLng = referenceSpot?.longitude
                                        )
                                        isResolvingLocation = false
                                        result.fold(
                                            onSuccess = { loc ->
                                                val finalName = breakName.trim().ifBlank { loc.suggestedName.orEmpty() }
                                                onAddBreakStop(
                                                    finalName,
                                                    breakCategory,
                                                    afterSpotId,
                                                    loc.latitude,
                                                    loc.longitude,
                                                    plannedStayMinutes,
                                                    breakStartEpochMillis,
                                                    breakNote
                                                )
                                            },
                                            onFailure = { err ->
                                                locationError = err.message ?: "Could not resolve location."
                                            }
                                        )
                                    }
                                } else {
                                    val parsedLat = if (showManualLatLng) pinLatText.trim().toDoubleOrNull()?.coerceIn(-90.0, 90.0) else null
                                    val parsedLng = if (showManualLatLng) pinLngText.trim().toDoubleOrNull()?.coerceIn(-180.0, 180.0) else null
                                    onAddBreakStop(
                                        breakName,
                                        breakCategory,
                                        afterSpotId,
                                        parsedLat,
                                        parsedLng,
                                        plannedStayMinutes,
                                        breakStartEpochMillis,
                                        breakNote
                                    )
                                }
                            },
                            enabled = !isResolvingLocation && (breakName.trim().isNotEmpty() || locationInput.trim().isNotEmpty()),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiary,
                                contentColor = MaterialTheme.colorScheme.onTertiary
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("confirm_add_break_button")
                        ) {
                            if (isResolvingLocation) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onTertiary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Add ${breakCategory.shortLabel} Break")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}
