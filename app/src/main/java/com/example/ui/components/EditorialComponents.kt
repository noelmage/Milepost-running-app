package com.example.ui.components

import com.example.domain.TravelMode
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.net.toUri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.FeasibilityRating
import com.example.ui.theme.MilepostTextStyles

object MapsNavigationHelper {
    fun buildPrimaryUriString(
        latitude: Double,
        longitude: Double,
        label: String,
        drivingMode: Boolean = false,
        address: String = ""
    ): String {
        val cleanAddress = address.trim().take(160)
        if (cleanAddress.isNotEmpty()) {
            val encodedAddress = Uri.encode(cleanAddress)
            return if (drivingMode) {
                "google.navigation:q=$encodedAddress&mode=d"
            } else {
                "geo:$latitude,$longitude?q=$encodedAddress"
            }
        }
        val encodedLabel = Uri.encode(label.take(100))
        return if (drivingMode) {
            "google.navigation:q=$latitude,$longitude&mode=d"
        } else {
            "geo:$latitude,$longitude?q=$latitude,$longitude($encodedLabel)"
        }
    }

    fun openInMaps(
        context: Context,
        latitude: Double,
        longitude: Double,
        label: String,
        drivingMode: Boolean = false,
        address: String = "",
        travelMode: TravelMode? = null
    ) {
        if (!latitude.isFinite() || !longitude.isFinite() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            Toast.makeText(context, "Invalid coordinates for this spot.", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanAddress = address.trim().take(160)
        val primaryUri = buildPrimaryUriString(
            latitude = latitude,
            longitude = longitude,
            label = label,
            drivingMode = drivingMode,
            address = cleanAddress
        ).toUri()
        val mode = when (travelMode) {
            TravelMode.WALK -> "walking"
            TravelMode.TRANSIT_WALK -> "transit"
            TravelMode.BIKE_WALK -> "bicycling"
            null -> null
        }
        val destination = if (cleanAddress.contains(",")) Uri.encode(cleanAddress) else "$latitude,$longitude"
        val directions = mode?.let {
            "https://www.google.com/maps/dir/?api=1&destination=$destination&travelmode=$it".toUri()
        }
        val intent = Intent(Intent.ACTION_VIEW, directions ?: primaryUri).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val modeParam = if (drivingMode) "&travelmode=driving" else ""
            val dest = if (cleanAddress.contains(",")) Uri.encode(cleanAddress) else "$latitude,$longitude"
            val webUri = "https://www.google.com/maps/dir/?api=1&destination=$dest$modeParam".toUri()
            val fallback = Intent(Intent.ACTION_VIEW, if (directions == null) webUri else primaryUri).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallback)
            } catch (_: Exception) {
                Toast.makeText(context, "No maps app available on this device.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun shareItineraryText(context: Context, subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        val chooser = Intent.createChooser(intent, "Share Milepost Cheer Plan").apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

@Composable
fun EditorialSectionKicker(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary
) {
    Text(
        text = text.uppercase(),
        style = MilepostTextStyles.EditorialKicker,
        color = color,
        modifier = modifier
    )
}

@Composable
fun FeasibilityBadge(
    rating: FeasibilityRating,
    marginMinutes: Int,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = when (rating) {
        FeasibilityRating.COMFORTABLE -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        FeasibilityRating.TIGHT -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        FeasibilityRating.AT_RISK -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    val marginText = if (marginMinutes >= 0) "+${marginMinutes}m" else "${marginMinutes}m"
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(fg)
            )
            Text(
                text = "${rating.label} · $marginText",
                style = MilepostTextStyles.TelemetrySmall,
                color = fg
            )
        }
    }
}

@Composable
fun MilepostMedallion(
    number: Int,
    selected: Boolean,
    passed: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = when {
        selected -> MaterialTheme.colorScheme.primary
        passed -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val fg = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        passed -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(1.5.dp, borderColor), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = number.toString(),
            style = MilepostTextStyles.TelemetryMedium.copy(fontWeight = FontWeight.Bold),
            color = fg
        )
    }
}

@Composable
fun DistanceUnitToggle(
    useMiles: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.width(IntrinsicSize.Min)
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(true to "mi", false to "km").forEach { (isMiles, label) ->
                val isSelected = useMiles == isMiles
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                            else Color.Transparent
                        )
                        .semantics { selected = isSelected }
                        .clickable(role = Role.RadioButton) { onToggle(isMiles) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("unit_toggle_$label"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
