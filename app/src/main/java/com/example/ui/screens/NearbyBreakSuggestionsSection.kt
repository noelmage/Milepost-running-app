package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.NearbyBreakPlace
import com.example.data.NearbyPlacesState
import com.example.domain.BreakCategory
import com.example.ui.components.EditorialSectionKicker
import com.example.ui.theme.MilepostTextStyles
import java.util.Locale
import kotlin.math.roundToInt

private const val DEFAULT_VISIBLE_COUNT = 4

@Composable
fun NearbyBreakSuggestionsSection(
    selectedCategory: BreakCategory,
    anchorName: String?,
    useMiles: Boolean,
    plannedStayMinutes: Int,
    selectedPlaceId: Long?,
    state: NearbyPlacesState,
    onRetry: () -> Unit,
    onFillPlace: (NearbyBreakPlace) -> Unit,
    onQuickAddPlace: (NearbyBreakPlace) -> Unit,
    modifier: Modifier = Modifier
) {
    if (state is NearbyPlacesState.Idle) return

    var showAll by remember(selectedCategory, anchorName) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                EditorialSectionKicker("Nearby ${selectedCategory.label}")
                if (!anchorName.isNullOrBlank()) {
                    Text(
                        text = "Within walking distance of $anchorName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (state is NearbyPlacesState.Loaded) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "© OpenStreetMap",
                    style = MilepostTextStyles.TelemetrySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 1
                )
            }
        }

        when (state) {
            is NearbyPlacesState.Idle -> Unit

            is NearbyPlacesState.Loading -> {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nearby_break_places_loading")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = "Finding nearby ${selectedCategory.shortLabel.lowercase(Locale.US)} spots...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is NearbyPlacesState.Unavailable -> {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Couldn't load nearby spots right now. You can retry or enter a location below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("retry_nearby_break_places_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Retry")
                        }
                    }
                }
            }

            is NearbyPlacesState.Loaded -> {
                val matching = remember(state.places, selectedCategory) {
                    state.places.filter { it.category == selectedCategory }
                }

                if (matching.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No named ${selectedCategory.shortLabel.lowercase(Locale.US)} spots mapped within 700m — paste a Google Maps link or Plus Code below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    Text(
                        text = "Tap a spot to customize below, or tap Add for a ${plannedStayMinutes}m stop.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val visiblePlaces = if (showAll) matching else matching.take(DEFAULT_VISIBLE_COUNT)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        visiblePlaces.forEachIndexed { idx, place ->
                            NearbyBreakPlaceRow(
                                place = place,
                                useMiles = useMiles,
                                isSelected = selectedPlaceId == place.id,
                                onFill = { onFillPlace(place) },
                                onQuickAdd = { onQuickAddPlace(place) },
                                rowTestTag = "nearby_break_place_$idx",
                                quickAddTestTag = "quick_add_nearby_break_$idx"
                            )
                        }
                    }

                    AnimatedVisibility(visible = matching.size > DEFAULT_VISIBLE_COUNT) {
                        TextButton(
                            onClick = { showAll = !showAll },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("toggle_all_nearby_break_places_button")
                        ) {
                            Icon(
                                imageVector = if (showAll) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (showAll) "Show fewer spots"
                                else "Show ${matching.size - DEFAULT_VISIBLE_COUNT} more nearby"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NearbyBreakPlaceRow(
    place: NearbyBreakPlace,
    useMiles: Boolean,
    isSelected: Boolean,
    onFill: () -> Unit,
    onQuickAdd: () -> Unit,
    rowTestTag: String,
    quickAddTestTag: String
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.42f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        shape = shape,
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onFill)
            .testTag(rowTestTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (isSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isSelected) Icons.Filled.Check else breakCategoryIcon(place.category),
                        contentDescription = place.category.label,
                        tint = if (isSelected) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = place.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (place.subtitle.isNotBlank()) {
                    Text(
                        text = place.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "~${place.estimatedWalkMinutes} min walk · ${formatWalkDistance(place.distanceMeters, useMiles)}",
                        style = MilepostTextStyles.TelemetrySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1
                    )
                }
            }

            Button(
                onClick = onQuickAdd,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(quickAddTestTag)
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Quick add ${place.name}",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(2.dp))
                Text("Add", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

internal fun formatWalkDistance(distanceMeters: Int, useMiles: Boolean): String {
    val safeMeters = distanceMeters.coerceAtLeast(0)
    return if (useMiles) {
        val feet = (safeMeters * 3.28084).roundToInt()
        if (feet < 1000) "${feet} ft"
        else String.format(Locale.US, "%.1f mi", safeMeters / 1609.344)
    } else {
        if (safeMeters < 1000) "${safeMeters}m"
        else String.format(Locale.US, "%.1f km", safeMeters / 1000.0)
    }
}
