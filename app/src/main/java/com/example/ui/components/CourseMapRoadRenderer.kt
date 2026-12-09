package com.example.ui.components

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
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
    val shieldFill: Color,
    val shieldBorder: Color,
    val shieldText: Color,
    val streetText: Color,
    val streetHalo: Color
)

private data class RoadLabelCandidate(
    val text: String,
    val isShield: Boolean,
    val priority: Int,
    val screenLength: Float,
    val anchor: Offset
)

internal fun DrawScope.drawMajorRoadNetwork(
    roads: List<MajorRoadSegment>,
    zoom: Float,
    palette: RoadMapPalette,
    project: (lat: Double, lng: Double) -> Offset,
    avoidPoints: List<Offset>
) {
    if (roads.isEmpty()) return

    val widthScale = 1f + (zoom - 1f) * 0.35f
    val margin = 32f
    val minX = -margin
    val maxX = size.width + margin
    val minY = -margin
    val maxY = size.height + margin

    val secondaryPaths = ArrayList<Path>()
    val primaryPaths = ArrayList<Path>()
    val trunkPaths = ArrayList<Path>()
    val motorwayPaths = ArrayList<Path>()

    val bestCandidateByLabel = HashMap<String, RoadLabelCandidate>()

    for (segment in roads) {
        if (segment.points.size < 2) continue

        // Project points and check viewport overlap in a single pass
        var segMinX = Float.POSITIVE_INFINITY
        var segMaxX = Float.NEGATIVE_INFINITY
        var segMinY = Float.POSITIVE_INFINITY
        var segMaxY = Float.NEGATIVE_INFINITY

        val projected = ArrayList<Offset>(segment.points.size)
        for (pt in segment.points) {
            val o = project(pt.lat, pt.lng)
            projected.add(o)
            if (o.x < segMinX) segMinX = o.x
            if (o.x > segMaxX) segMaxX = o.x
            if (o.y < segMinY) segMinY = o.y
            if (o.y > segMaxY) segMaxY = o.y
        }

        if (segMaxX < minX || segMinX > maxX || segMaxY < minY || segMinY > maxY) {
            continue
        }

        val path = Path()
        var totalLength = 0f
        for (i in projected.indices) {
            val o = projected[i]
            if (i == 0) {
                path.moveTo(o.x, o.y)
            } else {
                path.lineTo(o.x, o.y)
                val prev = projected[i - 1]
                totalLength += hypot(o.x - prev.x, o.y - prev.y)
            }
        }

        when (segment.roadClass) {
            RoadClass.SECONDARY -> secondaryPaths.add(path)
            RoadClass.PRIMARY -> primaryPaths.add(path)
            RoadClass.TRUNK -> trunkPaths.add(path)
            RoadClass.MOTORWAY -> motorwayPaths.add(path)
        }

        // Gather label candidate if segment is reasonably long on screen
        val minLengthForLabel = when (segment.roadClass) {
            RoadClass.MOTORWAY -> 55f
            RoadClass.TRUNK -> 65f
            RoadClass.PRIMARY -> 80f
            RoadClass.SECONDARY -> if (zoom >= 1.45f) 95f else Float.POSITIVE_INFINITY
        }
        if (totalLength >= minLengthForLabel) {
            val (labelText, isShield) = pickLabel(segment)
            if (labelText.isNotEmpty()) {
                val anchor = midpointAlongPolyline(projected, totalLength)
                // Keep labels inside safe inner frame away from top/bottom overlays
                val safeLeft = 56f
                val safeRight = size.width - 56f
                val safeTop = 76f
                val safeBottom = size.height - 54f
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

    // 1. Secondary roads (refined hairline arterials)
    val secondaryStroke = Stroke(
        width = 2.0f * widthScale,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round
    )
    for (p in secondaryPaths) {
        drawPath(path = p, color = palette.secondaryStroke, style = secondaryStroke)
    }

    // 2. Primary roads (casing pass then fill pass for seamless intersections)
    val primaryCasingStroke = Stroke(width = 4.6f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val primaryFillStroke = Stroke(width = 2.6f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (p in primaryPaths) {
        drawPath(path = p, color = palette.primaryCasing, style = primaryCasingStroke)
    }
    for (p in primaryPaths) {
        drawPath(path = p, color = palette.primaryCore, style = primaryFillStroke)
    }

    // 3. Trunk highways
    val trunkCasingStroke = Stroke(width = 6.2f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val trunkFillStroke = Stroke(width = 3.8f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (p in trunkPaths) {
        drawPath(path = p, color = palette.trunkCasing, style = trunkCasingStroke)
    }
    for (p in trunkPaths) {
        drawPath(path = p, color = palette.trunkCore, style = trunkFillStroke)
    }

    // 4. Motorways / Interstates
    val motorwayCasingStroke = Stroke(width = 7.8f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val motorwayFillStroke = Stroke(width = 4.8f * widthScale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (p in motorwayPaths) {
        drawPath(path = p, color = palette.motorwayCasing, style = motorwayCasingStroke)
    }
    for (p in motorwayPaths) {
        drawPath(path = p, color = palette.motorwayCore, style = motorwayFillStroke)
    }

    // 5. Collision-free highway shields & major street names
    drawRoadLabels(
        candidates = bestCandidateByLabel.values.toList(),
        palette = palette,
        avoidPoints = avoidPoints,
        maxLabels = if (size.minDimension < 560f) 6 else (10 + ((zoom - 1f) * 3f).toInt().coerceAtLeast(0))
    )
}

private fun pickLabel(segment: MajorRoadSegment): Pair<String, Boolean> {
    val shortRef = segment.ref.takeIf { it.isNotBlank() && it.length <= 12 }.orEmpty()
    val shortName = abbreviateRoadName(segment.name)
    return when (segment.roadClass) {
        RoadClass.MOTORWAY, RoadClass.TRUNK -> {
            if (shortRef.isNotEmpty()) shortRef to true else shortName to false
        }
        RoadClass.PRIMARY, RoadClass.SECONDARY -> {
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

private fun DrawScope.drawRoadLabels(
    candidates: List<RoadLabelCandidate>,
    palette: RoadMapPalette,
    avoidPoints: List<Offset>,
    maxLabels: Int
) {
    if (candidates.isEmpty() || maxLabels <= 0) return

    val sorted = candidates.sortedWith(
        compareByDescending<RoadLabelCandidate> { it.priority }
            .thenByDescending { it.isShield }
            .thenByDescending { it.screenLength }
    )

    val shieldTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 21f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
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
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = palette.streetText.toArgb()
    }
    val streetHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 21f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeJoin = Paint.Join.ROUND
        color = palette.streetHalo.toArgb()
    }

    val placedRects = ArrayList<RectF>(maxLabels)
    val canvas = drawContext.canvas.nativeCanvas

    for (candidate in sorted) {
        if (placedRects.size >= maxLabels) break

        // Stay clear of viewing spot pins and runner badge
        if (avoidPoints.any { hypot(it.x - candidate.anchor.x, it.y - candidate.anchor.y) < 54f }) {
            continue
        }

        val paint = if (candidate.isShield) shieldTextPaint else streetTextPaint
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
        if (candidate.isShield) {
            val pillRect = RectF(
                candidate.anchor.x - boxHalfW,
                candidate.anchor.y - boxHalfH,
                candidate.anchor.x + boxHalfW,
                candidate.anchor.y + boxHalfH
            )
            canvas.drawRoundRect(pillRect, 9f, 9f, shieldFillPaint)
            canvas.drawRoundRect(pillRect, 9f, 9f, shieldBorderPaint)
            canvas.drawText(candidate.text, candidate.anchor.x, baselineY, shieldTextPaint)
        } else {
            canvas.drawText(candidate.text, candidate.anchor.x, baselineY, streetHaloPaint)
            canvas.drawText(candidate.text, candidate.anchor.x, baselineY, streetTextPaint)
        }
    }
}
