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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AddressGeocoder
import com.example.data.BulkAddressPreviewItem
import com.example.data.GeocodedAddressMatch
import com.example.domain.AddressImportEngine
import com.example.domain.CheerPlan
import com.example.domain.ComputedSpotSchedule
import com.example.domain.MAX_ITINERARY_STOPS
import com.example.domain.RaceFormatters
import com.example.domain.RoutePoint
import com.example.domain.SpotType
import com.example.ui.theme.MilepostTextStyles
import com.example.ui.theme.ParkingBlueContainerDark
import com.example.ui.theme.ParkingBlueContainerLight
import com.example.ui.theme.ParkingBlueDark
import com.example.ui.theme.ParkingBlueLight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun AddPinOrAddressTabContent(
    plan: CheerPlan,
    routePoints: List<RoutePoint>,
    schedule: List<ComputedSpotSchedule>,
    initialSpotType: SpotType = SpotType.CHEER,
    initialDistanceKm: Double? = null,
    onAddByCourseMile: (
        name: String,
        distanceKm: Double,
        crowdNote: String,
        transitTip: String,
        insertIndex: Int?
    ) -> Unit,
    onAddByAddress: (
        name: String,
        address: String,
        distanceKm: Double,
        latitude: Double,
        longitude: Double,
        spotType: SpotType,
        crowdNote: String,
        transitTip: String,
        insertIndex: Int?
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.3f
    val parkingAccent = if (isDark) ParkingBlueDark else ParkingBlueLight
    val parkingContainer = if (isDark) ParkingBlueContainerDark else ParkingBlueContainerLight

    var spotType by remember(initialSpotType) { mutableStateOf(initialSpotType) }
    // Default Parking directly to Address mode; Cheer defaults to Course Mile if dropped from map, else Address
    var useAddressLookup by remember(initialSpotType, initialDistanceKm) {
        mutableStateOf(initialSpotType == SpotType.PARKING || initialDistanceKm == null)
    }

    val maxKm = plan.totalDistanceKm.coerceAtLeast(1.0)
    var name by remember { mutableStateOf("") }
    var distanceKm by remember(initialDistanceKm) {
        mutableDoubleStateOf((initialDistanceKm ?: (maxKm * 0.5)).coerceIn(0.2, maxKm))
    }
    var addressQuery by remember { mutableStateOf("") }
    var resolvedMatch by remember { mutableStateOf<GeocodedAddressMatch?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var regionHint by remember(plan.presetCourseId) { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var transitTip by remember { mutableStateOf("") }

    // Optional explicit itinerary position (null = Auto by course mile, 0 = Start, k = After #k)
    var insertAtIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(plan.presetCourseId, routePoints) {
        regionHint = AddressGeocoder.resolveCourseRegionHint(
            context = context.applicationContext,
            presetCourseId = plan.presetCourseId,
            routePoints = routePoints
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Stop Type Selector: Cheer Stop vs Parking Pin
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val isCheer = spotType == SpotType.CHEER
            Surface(
                color = if (isCheer) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (isCheer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { spotType = SpotType.CHEER }
                    .testTag("single_type_cheer")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Flag,
                        contentDescription = null,
                        tint = if (isCheer) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Cheer Spot",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isCheer) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            val isParking = spotType == SpotType.PARKING
            Surface(
                color = if (isParking) parkingContainer else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (isParking) parkingAccent else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        spotType = SpotType.PARKING
                        useAddressLookup = true
                    }
                    .testTag("single_type_parking")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.LocalParking,
                        contentDescription = null,
                        tint = if (isParking) parkingAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Parking Pin",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isParking) parkingAccent else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // For Cheer stops, allow switching between Street Address lookup and Course Mile slider
        if (spotType == SpotType.CHEER) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = useAddressLookup,
                    onClick = { useAddressLookup = true },
                    label = { Text("By Street Address") },
                    modifier = Modifier.testTag("cheer_mode_address")
                )
                FilterChip(
                    selected = !useAddressLookup,
                    onClick = { useAddressLookup = false },
                    label = { Text("By Course Mile") },
                    modifier = Modifier.testTag("cheer_mode_mile")
                )
            }
        }

        if (useAddressLookup) {
            val hintSuffix = if (regionHint.isNotBlank()) " · Biased to $regionHint" else ""
            Text(
                text = "Street Address, Plus Code, or Maps Link$hintSuffix",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = addressQuery,
                    onValueChange = {
                        addressQuery = it.take(180)
                        searchError = null
                        if (resolvedMatch != null) resolvedMatch = null
                    },
                    label = { Text(if (spotType == SpotType.PARKING) "Parking Address" else "Cheer Spot Address") },
                    placeholder = { Text("e.g. 508 Madison Street SE") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("single_address_input")
                )
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isSearching = true
                            searchError = null
                            val currentHint = regionHint.ifBlank {
                                AddressGeocoder.resolveCourseRegionHint(
                                    context.applicationContext,
                                    plan.presetCourseId,
                                    routePoints
                                ).also { regionHint = it }
                            }
                            val res = AddressGeocoder.geocodeSingle(
                                context = context.applicationContext,
                                rawInput = addressQuery,
                                routePoints = routePoints,
                                regionHint = currentHint
                            )
                            isSearching = false
                            res.fold(
                                onSuccess = { match ->
                                    resolvedMatch = match
                                    distanceKm = match.snappedDistanceKm.coerceIn(0.1, maxKm)
                                    if (name.isBlank()) {
                                        name = match.suggestedName
                                    }
                                },
                                onFailure = { err ->
                                    searchError = err.message ?: "Address not found."
                                }
                            )
                        }
                    },
                    enabled = addressQuery.trim().isNotEmpty() && !isSearching,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .height(54.dp)
                        .testTag("single_address_locate_button")
                ) {
                    if (isSearching) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Find")
                    }
                }
            }

            if (searchError != null) {
                Text(
                    text = searchError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            resolvedMatch?.let { match ->
                Surface(
                    color = if (match.isFarFromCourse) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("single_address_resolved_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (match.isFarFromCourse) Icons.Filled.WarningAmber else Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = if (match.isFarFromCourse) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Snapped to ${RaceFormatters.formatDistance(match.snappedDistanceKm, plan.useMiles)}",
                                    style = MilepostTextStyles.TelemetrySmall,
                                    color = if (match.isFarFromCourse) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            IconButton(
                                onClick = { resolvedMatch = null },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear resolved address", modifier = Modifier.size(16.dp))
                            }
                        }
                        Text(
                            text = match.displayAddress,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (match.isFarFromCourse) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (match.isFarFromCourse) {
                            Text(
                                text = "Warning: This address is over 9 miles from the race route. Try adding city & state.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        } else if (match.isOffCourse) {
                            Text(
                                text = "Exact pin kept · ~${RaceFormatters.formatDistanceValue(match.offCourseMeters / 1000.0, plan.useMiles)} walk from course",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }

        } else {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Position Along Course", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = RaceFormatters.formatDistanceValue(distanceKm, plan.useMiles),
                        style = MilepostTextStyles.TelemetryMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = distanceKm.toFloat(),
                    onValueChange = { distanceKm = it.toDouble() },
                    valueRange = 0.5f..maxKm.toFloat()
                )
            }
        }

        if (schedule.isNotEmpty()) {
            val previewKm = if (useAddressLookup) resolvedMatch?.snappedDistanceKm else distanceKm
            val autoSlotNumber = remember(schedule, previewKm) {
                if (previewKm == null) null
                else {
                    val idx = schedule.indexOfFirst { it.spot.distanceKm > previewKm }
                    (if (idx >= 0) idx else schedule.size) + 1
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Itinerary Order",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = when {
                        insertAtIndex == null && autoSlotNumber != null ->
                            "Auto-placing at stop #$autoSlotNumber by course mile — or pick a custom slot below."
                        insertAtIndex == null ->
                            "Auto-places by course mile, or pick an exact slot in your itinerary."
                        insertAtIndex == 0 ->
                            "Will be placed 1st at the start of your itinerary."
                        else ->
                            "Will be placed as stop #${insertAtIndex!! + 1} in your itinerary."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = insertAtIndex == null,
                        onClick = { insertAtIndex = null },
                        label = {
                            Text(
                                if (autoSlotNumber != null) "Auto (#$autoSlotNumber)" else "Auto (By Mile)"
                            )
                        },
                        modifier = Modifier.testTag("insert_order_auto")
                    )
                    FilterChip(
                        selected = insertAtIndex == 0,
                        onClick = { insertAtIndex = 0 },
                        label = { Text("1st (Start)") },
                        modifier = Modifier.testTag("insert_order_start")
                    )
                    schedule.forEachIndexed { idx, item ->
                        val typePrefix = when {
                            item.isParkingStop -> "P · "
                            item.isBreakStop -> "Break · "
                            else -> ""
                        }
                        val targetSlot = idx + 1
                        FilterChip(
                            selected = insertAtIndex == targetSlot,
                            onClick = { insertAtIndex = targetSlot },
                            label = { Text("After #${idx + 1} · $typePrefix${item.spot.name.take(16)}") },
                            modifier = Modifier.testTag("insert_order_after_$idx")
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(75) },
            label = { Text(if (spotType == SpotType.PARKING) "Parking Label" else "Spot Name / Intersection") },
            placeholder = {
                Text(
                    if (spotType == SpotType.PARKING) "e.g. Finish Line Garage, St Clair Lot"
                    else "e.g. Mile 18 Shady Corner"
                )
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("custom_spot_name_input")
        )

        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(180) },
            label = { Text(if (spotType == SpotType.PARKING) "Parking Note (Garage, Fee, Walk)" else "Side of Road / Landmark Note") },
            placeholder = {
                Text(
                    if (spotType == SpotType.PARKING) "e.g. Enter off St Clair Ave, 6 min walk to finish"
                    else "e.g. Right side in front of library steps"
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (spotType == SpotType.CHEER && !useAddressLookup) {
            OutlinedTextField(
                value = transitTip,
                onValueChange = { transitTip = it.take(180) },
                label = { Text("Transit / Walking Tip") },
                placeholder = { Text("e.g. Exit south stairs at Main St Station") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        val canSubmit = if (useAddressLookup) {
            resolvedMatch != null
        } else {
            name.trim().isNotEmpty()
        }

        Button(
            onClick = {
                if (useAddressLookup) {
                    val match = resolvedMatch ?: return@Button
                    val tip = if (transitTip.isNotBlank()) {
                        transitTip
                    } else if (match.isOffCourse) {
                        "~${RaceFormatters.formatDistanceValue(match.offCourseMeters / 1000.0, plan.useMiles)} from course"
                    } else {
                        ""
                    }
                    onAddByAddress(
                        name.trim().ifBlank { match.suggestedName },
                        match.displayAddress,
                        match.snappedDistanceKm,
                        match.latitude,
                        match.longitude,
                        spotType,
                        note,
                        tip,
                        insertAtIndex
                    )
                } else {
                    onAddByCourseMile(name, distanceKm, note, transitTip, insertAtIndex)
                }
            },
            enabled = canSubmit,
            shape = RoundedCornerShape(14.dp),
            colors = if (spotType == SpotType.PARKING) {
                ButtonDefaults.buttonColors(
                    containerColor = parkingAccent,
                    contentColor = MaterialTheme.colorScheme.surface
                )
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("confirm_add_spot_button")
        ) {
            Text(
                when {
                    spotType == SpotType.PARKING -> "Add Parking Pin"
                    useAddressLookup -> "Add Cheer Spot"
                    else -> "Add Viewing Spot"
                }
            )
        }
    }
}

@Composable
fun BulkAddressImportTabContent(
    plan: CheerPlan,
    routePoints: List<RoutePoint>,
    existingStopCount: Int,
    existingNonBreakCount: Int,
    onImportStops: (items: List<BulkAddressPreviewItem>, replaceExisting: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.3f
    val parkingAccent = if (isDark) ParkingBlueDark else ParkingBlueLight
    val parkingContainer = if (isDark) ParkingBlueContainerDark else ParkingBlueContainerLight

    var rawPasteText by remember { mutableStateOf("") }
    var previewItems by remember { mutableStateOf<List<BulkAddressPreviewItem>>(emptyList()) }
    var isLocating by remember { mutableStateOf(false) }
    var progressCompleted by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var progressCurrentQuery by remember { mutableStateOf("") }
    var locateJob by remember { mutableStateOf<Job?>(null) }
    var replaceExisting by remember { mutableStateOf(false) }
    var retryingItemId by remember { mutableStateOf<String?>(null) }
    var regionHint by remember(plan.presetCourseId) { mutableStateOf("") }

    val parsedLinesPreview = remember(rawPasteText) {
        AddressImportEngine.parseAddressList(rawPasteText)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Paste a list of street addresses (one per line). Parenthetical notes are saved automatically, and parking notes are pre-tagged as Parking.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        OutlinedTextField(
            value = rawPasteText,
            onValueChange = { rawPasteText = it.take(4000) },
            label = { Text("Paste Stop Addresses") },
            placeholder = {
                Text(
                    "- 508 Madison Street SE\n- 1413 McClung Ave SE\n- 682 St Clair Ave SW (park here for finish line)"
                )
            },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("bulk_address_paste_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    val parsed = AddressImportEngine.parseAddressList(rawPasteText)
                    if (parsed.isEmpty()) return@Button
                    locateJob?.cancel()
                    locateJob = scope.launch {
                        isLocating = true
                        progressCompleted = 0
                        progressTotal = parsed.size
                        progressCurrentQuery = parsed.first().queryAddress
                        try {
                            regionHint = AddressGeocoder.resolveCourseRegionHint(
                                context.applicationContext,
                                plan.presetCourseId,
                                routePoints
                            )
                            val results = AddressGeocoder.geocodeBulkList(
                                context = context.applicationContext,
                                parsedLines = parsed,
                                presetCourseId = plan.presetCourseId,
                                routePoints = routePoints,
                                onProgress = { done, total, query ->
                                    progressCompleted = done
                                    progressTotal = total
                                    progressCurrentQuery = query
                                }
                            )
                            previewItems = results
                        } catch (_: CancellationException) {
                            // User cancelled lookup
                        } finally {
                            isLocating = false
                        }
                    }
                },
                enabled = parsedLinesPreview.isNotEmpty() && !isLocating,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("bulk_locate_stops_button")
            ) {
                Icon(Icons.Filled.PinDrop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (parsedLinesPreview.isEmpty()) "Locate Stops"
                    else "Locate ${parsedLinesPreview.size} Stop${if (parsedLinesPreview.size == 1) "" else "s"}"
                )
            }

            if (isLocating) {
                OutlinedButton(
                    onClick = {
                        locateJob?.cancel()
                        isLocating = false
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Cancel")
                }
            }
        }

        if (isLocating && progressTotal > 0) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Locating ${(progressCompleted + 1).coerceAtMost(progressTotal)} of $progressTotal: ${progressCurrentQuery.take(40)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LinearProgressIndicator(
                        progress = { (progressCompleted.toFloat() / progressTotal.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (previewItems.isNotEmpty()) {
            val selectedReadyCount = previewItems.count { it.selected && it.isResolved }
            val resolvedCheerCount = previewItems.count { it.selected && it.isResolved && it.spotType == SpotType.CHEER }
            val resolvedParkingCount = previewItems.count { it.selected && it.isResolved && it.spotType == SpotType.PARKING }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Preview ($selectedReadyCount ready · $resolvedCheerCount Cheer, $resolvedParkingCount Parking)",
                    style = MaterialTheme.typography.titleSmall
                )
                TextButton(
                    onClick = { previewItems = emptyList() },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Clear")
                }
            }

            previewItems.forEachIndexed { idx, item ->
                BulkPreviewRowCard(
                    index = idx,
                    totalCount = previewItems.size,
                    item = item,
                    useMiles = plan.useMiles,
                    isRetrying = retryingItemId == item.id,
                    parkingAccent = parkingAccent,
                    parkingContainer = parkingContainer,
                    onToggleSelected = { checked ->
                        previewItems = previewItems.map {
                            if (it.id == item.id) it.copy(selected = checked) else it
                        }
                    },
                    onToggleType = { newType ->
                        previewItems = previewItems.map {
                            if (it.id == item.id) it.copy(spotType = newType) else it
                        }
                    },
                    onMoveUp = {
                        if (idx > 0) {
                            val mutable = previewItems.toMutableList()
                            val moved = mutable.removeAt(idx)
                            mutable.add(idx - 1, moved)
                            previewItems = mutable
                        }
                    },
                    onMoveDown = {
                        if (idx < previewItems.lastIndex) {
                            val mutable = previewItems.toMutableList()
                            val moved = mutable.removeAt(idx)
                            mutable.add(idx + 1, moved)
                            previewItems = mutable
                        }
                    },
                    onRetryAddress = { updatedQuery ->
                        scope.launch {
                            retryingItemId = item.id
                            val currentHint = regionHint.ifBlank {
                                AddressGeocoder.resolveCourseRegionHint(
                                    context.applicationContext,
                                    plan.presetCourseId,
                                    routePoints
                                ).also { regionHint = it }
                            }
                            val res = AddressGeocoder.geocodeSingle(
                                context = context.applicationContext,
                                rawInput = updatedQuery,
                                routePoints = routePoints,
                                regionHint = currentHint
                            )
                            previewItems = previewItems.map { existing ->
                                if (existing.id != item.id) existing
                                else res.fold(
                                    onSuccess = { match ->
                                        existing.copy(
                                            queryAddress = updatedQuery,
                                            name = match.suggestedName,
                                            address = match.displayAddress,
                                            selected = !match.isFarFromCourse,
                                            latitude = match.latitude,
                                            longitude = match.longitude,
                                            snappedDistanceKm = match.snappedDistanceKm,
                                            offCourseMeters = match.offCourseMeters,
                                            errorMessage = if (match.isFarFromCourse) {
                                                "Far from race course — verify city/state"
                                            } else null
                                        )
                                    },
                                    onFailure = { err ->
                                        existing.copy(
                                            queryAddress = updatedQuery,
                                            errorMessage = err.message ?: "Address not found"
                                        )
                                    }
                                )
                            }
                            retryingItemId = null
                        }
                    }
                )
            }

            if (existingNonBreakCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !replaceExisting,
                        onClick = { replaceExisting = false },
                        label = { Text("Add to Plan") },
                        modifier = Modifier.testTag("bulk_mode_append")
                    )
                    FilterChip(
                        selected = replaceExisting,
                        onClick = { replaceExisting = true },
                        label = { Text("Replace Current Stops") },
                        modifier = Modifier.testTag("bulk_mode_replace")
                    )
                }
            }

            val keptCount = if (replaceExisting) existingStopCount - existingNonBreakCount else existingStopCount
            val availableSlots = (MAX_ITINERARY_STOPS - keptCount).coerceAtLeast(0)
            val exceedsCapacity = selectedReadyCount > availableSlots
            if (exceedsCapacity) {
                Text(
                    text = "This plan has room for $availableSlots more stops. Reduce your selection to import.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Button(
                onClick = { onImportStops(previewItems, replaceExisting) },
                enabled = selectedReadyCount > 0 && !isLocating && !exceedsCapacity,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("bulk_confirm_import_button")
            ) {
                Text("Import $selectedReadyCount Stop${if (selectedReadyCount == 1) "" else "s"}")
            }
        }
    }
}

@Composable
private fun BulkPreviewRowCard(
    index: Int,
    totalCount: Int,
    item: BulkAddressPreviewItem,
    useMiles: Boolean,
    isRetrying: Boolean,
    parkingAccent: androidx.compose.ui.graphics.Color,
    parkingContainer: androidx.compose.ui.graphics.Color,
    onToggleSelected: (Boolean) -> Unit,
    onToggleType: (SpotType) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRetryAddress: (String) -> Unit
) {
    var retryText by remember(item.id, item.queryAddress) { mutableStateOf(item.queryAddress) }
    val isParking = item.spotType == SpotType.PARKING

    Surface(
        color = when {
            !item.isResolved -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
            isParking -> parkingContainer.copy(alpha = 0.40f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            when {
                !item.isResolved -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                isParking -> parkingAccent.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bulk_preview_item_$index")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = item.selected,
                    onCheckedChange = { if (item.isResolved) onToggleSelected(it) },
                    enabled = item.isResolved
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "#${index + 1} · ${item.name}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.isResolved && item.snappedDistanceKm != null) {
                        val offText = if (item.isOffCourse && item.offCourseMeters != null) {
                            " · ~${RaceFormatters.formatDistanceValue(item.offCourseMeters / 1000.0, useMiles)} walk to course"
                        } else {
                            " · On course"
                        }
                        Text(
                            text = "Near ${RaceFormatters.formatDistance(item.snappedDistanceKm, useMiles)}$offText",
                            style = MilepostTextStyles.TelemetrySmall,
                            color = if (isParking) parkingAccent else MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (totalCount > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                        IconButton(
                            onClick = onMoveUp,
                            enabled = index > 0,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("bulk_move_up_$index")
                        ) {
                            Icon(
                                Icons.Filled.ArrowUpward,
                                contentDescription = "Move stop #${index + 1} up",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = onMoveDown,
                            enabled = index < totalCount - 1,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("bulk_move_down_$index")
                        ) {
                            Icon(
                                Icons.Filled.ArrowDownward,
                                contentDescription = "Move stop #${index + 1} down",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Cheer vs Parking segmented toggle
            if (item.isResolved) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = !isParking,
                        onClick = { onToggleType(SpotType.CHEER) },
                        label = { Text("Cheer") },
                        leadingIcon = { Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        modifier = Modifier.testTag("bulk_toggle_cheer_$index")
                    )
                    FilterChip(
                        selected = isParking,
                        onClick = { onToggleType(SpotType.PARKING) },
                        label = { Text("Parking") },
                        leadingIcon = { Icon(Icons.Filled.LocalParking, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        modifier = Modifier.testTag("bulk_toggle_parking_$index")
                    )
                }
            }

            if (item.note.isNotBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.DirectionsWalk,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = item.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (item.errorMessage != null) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = retryText,
                        onValueChange = { retryText = it.take(180) },
                        label = { Text("Edit address + city") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { onRetryAddress(retryText) },
                        enabled = retryText.trim().isNotEmpty() && !isRetrying,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(50.dp)
                    ) {
                        if (isRetrying) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Retry address lookup", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
