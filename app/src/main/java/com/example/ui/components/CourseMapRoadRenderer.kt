package com.example.ui.components

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.data.MajorRoadSegment
import com.example.data.RoadClass
import kotlin.math.hypot

internal data class RoadMapPalette(
    val motorwayCore: Color,
    val motorwayCasing: Color,
    val trunkCore: Color,
    val trunkCasing: Color,
    val primaryCore: Color,
    val primaryCasing: Color,
    val secondaryStroke: Color,
    val tertiaryStroke: Color,
    val shieldFill: Color,
    val shieldBorder: Color,
    val shieldText: Color,
    val streetText: Color,
    val streetHalo: Color
)

internal class RoadLabelPaints(palette: RoadMapPalette) {
    private val boldTypeface: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    val shieldTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 21f
        typeface = boldTypeface
        color = palette.shieldText.toArgb()
    }
    val shieldFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = palette.shieldFill.toArgb()
    }
    val shieldBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = palette.shieldBorder.toArgb()
    }
    val streetTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 21f
        typeface = boldTypeface
        color = palette.streetText.toArgb()
    }
    val streetHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 21f
        typeface = boldTypeface
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeJoin = Paint.Join.ROUND
        color = palette.streetHalo.toArgb()
    }
}

internal data class PlacedRoadLabel(
    val text: String,
    val isShield: Boolean,
    val anchorX: Float,
    val baselineY: Float,
    val pillRect: RectF?
)

internal data class PreparedRoadLayer(
    val tertiaryPath: Path?,
    val secondaryPath: Path?,
    val primaryPath: Path?,
    val trunkPath: Path?,
    val motorwayPath: Path?,
    val labels: List<PlacedRoadLabel>
)

private data class RoadLabelCandidate(
    val text: String,
    val isShield: Boolean,
    val priority: Int,
    val screenLength: Float,
    val anchor: Offset
)

/**
 * Projects and merges all visible road segments into at most 4 batch Paths (one per road class)
 * and resolves collision-free labels once per camera/data change so draw frames stay lightweight.
 */
internal fun prepareMajorRoadLayer(
    roads: List<MajorRoadSegment>,
    size: Size,
    zoom: Float,
    paints: RoadLabelPaints,
    project: (lat: Double, lng: Double) -> Offset,
    avoidPoints: List<Offset>
): PreparedRoadLayer? {
    if (roads.isEmpty() || size.width <= 0f || size.height <= 0f) return null

    val margin = 32f
    val minX = -margin
    val maxX = size.width + margin
    val minY = -margin
    val maxY = size.height + margin

    val tertiaryPath = Path()
    val secondaryPath = Path()
    val primaryPath = Path()
    val trunkPath = Path()
    val motorwayPath = Path()
    var hasTertiary = false
    var hasSecondary = false
    var hasPrimary = false
    var hasTrunk = false
    var hasMotorway = false

    val bestCandidateByLabel = HashMap<String, RoadLabelCandidate>()
    val projectedBuffer = ArrayList<Offset>(32)

    val safeLeft = 56f
    val safeRight = size.width - 56f
    val safeTop = 76f
    val safeBottom = size.height - 54f

    for (segment in roads) {
        if (segment.points.size < 2) continue

        var segMinX = Float.POSITIVE_INFINITY
        var segMaxX = Float.NEGATIVE_INFINITY
        var segMinY = Float.POSITIVE_INFINITY
        var segMaxY = Float.NEGATIVE_INFINITY

        projectedBuffer.clear()
        for (pt in segment.points) {
            val o = project(pt.lat, pt.lng)
            projectedBuffer.add(o)
            if (o.x < segMinX) segMinX = o.x
            if (o.x > segMaxX) segMaxX = o.x
            if (o.y < segMinY) segMinY = o.y
            if (o.y > segMaxY) segMaxY = o.y
        }

        if (segMaxX < minX || segMinX > maxX || segMaxY < minY || segMinY > maxY) {
            continue
        }

        val targetPath = when (segment.roadClass) {
            RoadClass.TERTIARY -> {
                hasTertiary = true
                tertiaryPath
            }
            RoadClass.SECONDARY -> {
                hasSecondary = true
                secondaryPath
            }
            RoadClass.PRIMARY -> {
                hasPrimary = true
                primaryPath
            }
            RoadClass.TRUNK -> {
                hasTrunk = true
                trunkPath
            }
            RoadClass.MOTORWAY -> {
                hasMotorway = true
                motorwayPath
            }
        }

        var totalLength = 0f
        for (i in projectedBuffer.indices) {
            val o = projectedBuffer[i]
            if (i == 0) {
                targetPath.moveTo(o.x, o.y)
            } else {
                targetPath.lineTo(o.x, o.y)
                val prev = projectedBuffer[i - 1]
                totalLength += hypot(o.x - prev.x, o.y - prev.y)
            }
        }

        val minLengthForLabel = when (segment.roadClass) {
            RoadClass.MOTORWAY -> 55f
            RoadClass.TRUNK -> 65f
            RoadClass.PRIMARY -> 80f
            RoadClass.SECONDARY -> if (zoom >= 1.45f) 95f else Float.POSITIVE_INFINITY
            RoadClass.TERTIARY -> if (zoom >= 2.0f) 110f else Float.POSITIVE_INFINITY
        }
        if (totalLength >= minLengthForLabel) {
            val (labelText, isShield) = pickLabel(segment)
            if (labelText.isNotEmpty()) {
                val anchor = midpointAlongPolyline(projectedBuffer, totalLength)
                if (anchor.x in safeLeft..safeRight && anchor.y in safeTop..safeBottom) {
                    val key = labelText.uppercase()
                    val existing = bestCandidateByLabel[key]
                    val candidate = RoadLabelCandidate(
                        text = labelText,
                        isShield = isShield,
                        priority = segment.roadClass.drawOrder,
                        screenLength = totalLength,
                        anchor = anchor
                    )
                    if (existing == null ||
                        candidate.priority > existing.priority ||
                        (candidate.priority == existing.priority && candidate.screenLength > existing.screenLength)
                    ) {
                        bestCandidateByLabel[key] = candidate
                    }
                }
            }
        }
    }

    val maxLabels = if (size.minDimension < 560f) 6 else (10 + ((zoom - 1f) * 3f).toInt().coerceAtLeast(0))
    val placedLabels = resolveRoadLabels(
        candidates = bestCandidateByLabel.values.toList(),
        paints = paints,
        avoidPoints = avoidPoints,
        maxLabels = maxLabels
    )

    return PreparedRoadLayer(
        tertiaryPath = if (hasTertiary) tertiaryPath else null,
        secondaryPath = if (hasSecondary) secondaryPath else null,
        primaryPath = if (hasPrimary) primaryPath else null,
        trunkPath = if (hasTrunk) trunkPath else null,
        motorwayPath = if (hasMotorway) motorwayPath else null,
        labels = placedLabels
    )
}

internal fun DrawScope.drawPreparedRoadLayer(
    layer: PreparedRoadLayer,
    zoom: Float,
    palette: RoadMapPalette,
    paints: RoadLabelPaints
) {
    val widthScale = 1f + (zoom - 1f) * 0.35f

    layer.tertiaryPath?.let { path ->
        drawPath(
            path = path,
            color = palette.tertiaryStroke,
            style = Stroke(width = 1.35f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    layer.secondaryPath?.let { path ->
        drawPath(
            path = path,
            color = palette.secondaryStroke,
            style = Stroke(width = 2.0f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    layer.primaryPath?.let { path ->
        drawPath(
            path = path,
            color = palette.primaryCasing,
            style = Stroke(width = 4.6f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = path,
            color = palette.primaryCore,
            style = Stroke(width = 2.6f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    layer.trunkPath?.let { path ->
        drawPath(
            path = path,
            color = palette.trunkCasing,
            style = Stroke(width = 6.2f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = path,
            color = palette.trunkCore,
            style = Stroke(width = 3.8f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    layer.motorwayPath?.let { path ->
        drawPath(
            path = path,
            color = palette.motorwayCasing,
            style = Stroke(width = 7.8f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = path,
            color = palette.motorwayCore,
            style = Stroke(width = 4.8f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    if (layer.labels.isNotEmpty()) {
        val canvas = drawContext.canvas.nativeCanvas
        for (label in layer.labels) {
            if (label.isShield && label.pillRect != null) {
                canvas.drawRoundRect(label.pillRect, 9f, 9f, paints.shieldFillPaint)
                canvas.drawRoundRect(label.pillRect, 9f, 9f, paints.shieldBorderPaint)
                canvas.drawText(label.text, label.anchorX, label.baselineY, paints.shieldTextPaint)
            } else {
                canvas.drawText(label.text, label.anchorX, label.baselineY, paints.streetHaloPaint)
                canvas.drawText(label.text, label.anchorX, label.baselineY, paints.streetTextPaint)
            }
        }
    }
}

private fun pickLabel(segment: MajorRoadSegment): Pair<String, Boolean> {
    val shortRef = segment.ref.takeIf { it.isNotBlank() && it.length <= 12 }.orEmpty()
    val shortName = abbreviateRoadName(segment.name)
    return when (segment.roadClass) {
        RoadClass.MOTORWAY, RoadClass.TRUNK -> {
            if (shortRef.isNotEmpty()) shortRef to true else shortName to false
        }
        RoadClass.PRIMARY, RoadClass.SECONDARY, RoadClass.TERTIARY -> {
            if (shortName.isNotEmpty()) shortName to false else shortRef to true
        }
    }
}

private fun abbreviateRoadName(raw: String): String {
    if (raw.isBlank()) return ""
    val compact = raw
        .replace(" Parkway", " Pkwy")
        .replace(" Boulevard", " Blvd")
        .replace(" Avenue", " Ave")
        .replace(" Street", " St")
        .replace(" Drive", " Dr")
        .replace(" Highway", " Hwy")
        .replace(" Road", " Rd")
        .replace(" Expressways", " Expy")
        .replace(" Expressway", " Expy")
        .trim()
    return if (compact.length > 22) compact.take(21).trimEnd() + "…" else compact
}

private fun midpointAlongPolyline(points: List<Offset>, totalLength: Float): Offset {
    if (points.isEmpty()) return Offset.Zero
    if (points.size == 1 || totalLength <= 0f) return points.first()
    val half = totalLength / 2f
    var acc = 0f
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val segLen = hypot(b.x - a.x, b.y - a.y)
        if (acc + segLen >= half && segLen > 0f) {
            val t = (half - acc) / segLen
            return Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }
        acc += segLen
    }
    return points[points.size / 2]
}

private fun resolveRoadLabels(
    candidates: List<RoadLabelCandidate>,
    paints: RoadLabelPaints,
    avoidPoints: List<Offset>,
    maxLabels: Int
): List<PlacedRoadLabel> {
    if (candidates.isEmpty() || maxLabels <= 0) return emptyList()

    val sorted = candidates.sortedWith(
        compareByDescending<RoadLabelCandidate> { it.priority }
            .thenByDescending { it.isShield }
            .thenByDescending { it.screenLength }
    )

    val placedRects = ArrayList<RectF>(maxLabels)
    val placedLabels = ArrayList<PlacedRoadLabel>(maxLabels)

    for (candidate in sorted) {
        if (placedRects.size >= maxLabels) break

        if (avoidPoints.any { hypot(it.x - candidate.anchor.x, it.y - candidate.anchor.y) < 54f }) {
            continue
        }

        val paint = if (candidate.isShield) paints.shieldTextPaint else paints.streetTextPaint
        val textWidth = paint.measureText(candidate.text)
        val padH = if (candidate.isShield) 12f else 6f
        val boxHalfW = textWidth / 2f + padH
        val boxHalfH = if (candidate.isShield) 15f else 13f

        val collisionRect = RectF(
            candidate.anchor.x - boxHalfW - 14f,
            candidate.anchor.y - boxHalfH - 12f,
            candidate.anchor.x + boxHalfW + 14f,
            candidate.anchor.y + boxHalfH + 12f
        )

        if (placedRects.any { RectF.intersects(it, collisionRect) }) {
            continue
        }

        placedRects.add(collisionRect)
        val baselineY = candidate.anchor.y - (paint.descent() + paint.ascent()) / 2f
        val pillRect = if (candidate.isShield) {
            RectF(
                candidate.anchor.x - boxHalfW,
                candidate.anchor.y - boxHalfH,
                candidate.anchor.x + boxHalfW,
                candidate.anchor.y + boxHalfH
            )
        } else {
            null
        }
        placedLabels.add(
            PlacedRoadLabel(
                text = candidate.text,
                isShield = candidate.isShield,
                anchorX = candidate.anchor.x,
                baselineY = baselineY,
                pillRect = pillRect
            )
        )
    }

    return placedLabels
}
