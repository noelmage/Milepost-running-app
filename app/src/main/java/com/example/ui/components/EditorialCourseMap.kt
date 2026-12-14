package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MajorRoadsRepository
import com.example.data.MajorRoadsState
import com.example.domain.AddressImportEngine
import com.example.domain.FeasibilityRating
import com.example.domain.RoutePoint
import com.example.domain.ViewingSpot
import com.example.ui.theme.MilepostTextStyles
import com.example.ui.theme.ParkingBlueDark
import com.example.ui.theme.ParkingBlueLight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

data class MapSpotPin(
    val id: String,
    val number: Int,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val feasibility: FeasibilityRating = FeasibilityRating.COMFORTABLE,
    val passed: Boolean = false,
    val isSkipped: Boolean = false,
    val isBreakStop: Boolean = false,
    val isParkingStop: Boolean = false
)

private class MapHitTestCache {
    var pinOffsets: List<Pair<String, Offset>> = emptyList()
    var projectedRoute: List<Pair<RoutePoint, Offset>> = emptyList()
}

private data class MapProjectionBounds(
    val midLat: Double,
    val midLng: Double,
    val spanX: Double,
    val spanY: Double,
    val lngScale: Double
) {
    fun project(lat: Double, lng: Double, size: Size, zoom: Float, pan: Offset): Offset {
        val pad = size.minDimension * 0.14f
        val availW = (size.width - pad * 2f).coerceAtLeast(10f)
        val availH = (size.height - pad * 2f).coerceAtLeast(10f)
        val baseScale = minOf(availW / spanX.toFloat(), availH / spanY.toFloat())
        val rawX = ((lng - midLng) * lngScale).toFloat() * baseScale
        val rawY = -((lat - midLat).toFloat() * baseScale)
        return Offset(
            x = size.width / 2f + rawX * zoom + pan.x,
            y = size.height / 2f + rawY * zoom + pan.y
        )
    }
}

private fun computeProjectionBounds(
    routePoints: List<RoutePoint>,
    spots: List<MapSpotPin>,
    runnerPosition: RoutePoint?
): MapProjectionBounds? {
    if (routePoints.size < 2) return null

    var latSum = 0.0
    var minLat = Double.POSITIVE_INFINITY
    var maxLat = Double.NEGATIVE_INFINITY
    var minLng = Double.POSITIVE_INFINITY
    var maxLng = Double.NEGATIVE_INFINITY

    fun absorb(lat: Double, lng: Double) {
        if (lat < minLat) minLat = lat
        if (lat > maxLat) maxLat = lat
        if (lng < minLng) minLng = lng
        if (lng > maxLng) maxLng = lng
    }

    for (pt in routePoints) {
        latSum += pt.lat
        absorb(pt.lat, pt.lng)
    }
    for (spot in spots) {
        absorb(spot.latitude, spot.longitude)
    }
    runnerPosition?.let { absorb(it.lat, it.lng) }

    val meanLatRad = Math.toRadians(latSum / routePoints.size)
    val lngScale = cos(meanLatRad).coerceAtLeast(0.35)
    return MapProjectionBounds(
        midLat = (minLat + maxLat) / 2.0,
        midLng = (minLng + maxLng) / 2.0,
        spanX = max(0.004, (maxLng - minLng) * lngScale),
        spanY = max(0.004, maxLat - minLat),
        lngScale = lngScale
    )
}

@Composable
fun EditorialCourseMap(
    routePoints: List<RoutePoint>,
    spots: List<MapSpotPin>,
    modifier: Modifier = Modifier,
    runnerPosition: RoutePoint? = null,
    selectedSpotId: String? = null,
    interactive: Boolean = true,
    allowUnzoomedPan: Boolean = false,
    showMajorRoadsByDefault: Boolean = true,
    onSpotSelected: ((String) -> Unit)? = null,
    onCourseLongPress: ((RoutePoint) -> Unit)? = null
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val paperBg = colorScheme.surfaceVariant
    val routeColor = colorScheme.primary
    val routeHalo = colorScheme.surface
    val transferColor = colorScheme.secondary
    val pineColor = colorScheme.secondary
    val ochreColor = colorScheme.tertiary
    val crimsonColor = colorScheme.error
    val inkColor = colorScheme.onSurface
    val cardBg = colorScheme.surface
    val parkingColor = if (colorScheme.surface.luminance() < 0.3f) ParkingBlueDark else ParkingBlueLight
    val hasParkingPins = remember(spots) { spots.any { it.isParkingStop } }

    val roadPalette = remember(colorScheme) {
        RoadMapPalette(
            motorwayCore = colorScheme.tertiary.copy(alpha = 0.62f),
            motorwayCasing = colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
            trunkCore = colorScheme.tertiaryContainer,
            trunkCasing = colorScheme.outline.copy(alpha = 0.58f),
            primaryCore = colorScheme.surface.copy(alpha = 0.94f),
            primaryCasing = colorScheme.outline.copy(alpha = 0.52f),
            secondaryStroke = colorScheme.outline.copy(alpha = 0.42f),
            tertiaryStroke = colorScheme.outline.copy(alpha = 0.25f),
            shieldFill = colorScheme.surface,
            shieldBorder = colorScheme.outline,
            shieldText = colorScheme.onSurface,
            streetText = colorScheme.onSurfaceVariant,
            streetHalo = colorScheme.surfaceVariant
        )
    }
    val roadLabelPaints = remember(roadPalette) { RoadLabelPaints(roadPalette) }
    val pinNumberPaint = remember(cardBg) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = 26f
            isFakeBoldText = true
            color = cardBg.toArgb()
        }
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val hitTestCache = remember { MapHitTestCache() }
    var showRoads by remember(showMajorRoadsByDefault) { mutableStateOf(showMajorRoadsByDefault) }
    var retryCounter by remember { mutableIntStateOf(0) }

    val latestOnSpotSelected by rememberUpdatedState(onSpotSelected)
    val latestOnCourseLongPress by rememberUpdatedState(onCourseLongPress)

    fun clampPan(raw: Offset, targetZoom: Float): Offset {
        if (targetZoom <= 1.02f && !allowUnzoomedPan) return Offset.Zero
        val maxPanX = maxOf(140f, canvasSize.width * 0.45f * targetZoom)
        val maxPanY = maxOf(140f, canvasSize.height * 0.45f * targetZoom)
        return Offset(
            x = raw.x.coerceIn(-maxPanX, maxPanX),
            y = raw.y.coerceIn(-maxPanY, maxPanY)
        )
    }

    fun updateZoom(nextZoomRaw: Float, focalPoint: Offset? = null) {
        val prevZoom = zoom
        val nextZoom = nextZoomRaw.coerceIn(1f, 3.8f)
        zoom = nextZoom
        if (nextZoom <= 1.02f) {
            pan = if (allowUnzoomedPan) clampPan(pan, nextZoom) else Offset.Zero
        } else if (focalPoint != null && canvasSize.width > 0 && canvasSize.height > 0) {
            val center = Offset(canvasSize.width / 2f, canvasSize.height / 2f)
            val ratio = nextZoom / prevZoom
            val offsetFromCenter = focalPoint - center
            val nextPan = (pan - offsetFromCenter) * ratio + offsetFromCenter
            pan = clampPan(nextPan, nextZoom)
        } else {
            val ratio = nextZoom / prevZoom
            pan = clampPan(pan * ratio, nextZoom)
        }
    }

    val projectionBounds = remember(routePoints, spots, runnerPosition) {
        computeProjectionBounds(routePoints, spots, runnerPosition)
    }

    val roadBbox = remember(routePoints, spots) {
        MajorRoadsRepository.computeBoundingBox(
            routePoints = routePoints,
            extraPoints = spots.map { RoutePoint(it.latitude, it.longitude) }
        )
    }

    var roadsState by remember(roadBbox?.cacheKey) {
        val cached = roadBbox?.let { MajorRoadsRepository.getCachedInMemory(it) }
        mutableStateOf<MajorRoadsState>(
            if (cached != null) MajorRoadsState.Loaded(cached) else MajorRoadsState.Idle
        )
    }

    LaunchedEffect(roadBbox?.cacheKey, showRoads, retryCounter) {
        val bbox = roadBbox ?: return@LaunchedEffect
        if (!showRoads) return@LaunchedEffect
        val forceRefresh = retryCounter > 0
        if (!forceRefresh && roadsState is MajorRoadsState.Loaded) return@LaunchedEffect

        // Debounce network fetches briefly when rapidly browsing preset courses (check disk off main thread)
        val hasDiskCache = if (!forceRefresh) {
            withContext(Dispatchers.IO) {
                MajorRoadsRepository.isCachedOnDisk(context.applicationContext, bbox)
            }
        } else {
            false
        }
        if (!forceRefresh && !hasDiskCache) {
            delay(350L)
        }

        roadsState = MajorRoadsState.Loading
        val loaded = MajorRoadsRepository.loadMajorRoads(
            context = context.applicationContext,
            bbox = bbox,
            forceRefresh = forceRefresh
        )
        roadsState = if (loaded != null) {
            MajorRoadsState.Loaded(loaded)
        } else {
            MajorRoadsState.Unavailable
        }
    }

    val activeRoads = if (showRoads) {
        (roadsState as? MajorRoadsState.Loaded)?.roads.orEmpty()
    } else {
        emptyList()
    }
    val gridColor = colorScheme.outlineVariant.copy(
        alpha = if (activeRoads.isNotEmpty()) 0.28f else 0.55f
    )

    val gestureModifier = if (interactive) {
        Modifier
            .pointerInput(allowUnzoomedPan) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var pastSlop = false
                    var totalPan = Offset.Zero
                    var totalZoom = 1f
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed }) break

                        val pointerCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val shouldHandle = pointerCount >= 2 || zoom > 1.02f || allowUnzoomedPan

                        if (!pastSlop) {
                            totalZoom *= zoomChange
                            totalPan += panChange
                            val centroidSize = event.calculateCentroidSize(useCurrent = false)
                            val zoomMotion = abs(1f - totalZoom) * centroidSize
                            val panMotion = totalPan.getDistance()
                            if (zoomMotion > touchSlop || (shouldHandle && panMotion > touchSlop)) {
                                pastSlop = true
                            }
                        }

                        if (pastSlop && shouldHandle) {
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                val nextZoom = (zoom * zoomChange).coerceIn(1f, 3.8f)
                                zoom = nextZoom
                                pan = clampPan(pan + panChange, nextZoom)
                            }
                            event.changes.forEach { change ->
                                if (change.positionChanged()) {
                                    change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        val callback = latestOnSpotSelected ?: return@detectTapGestures
                        val hit = hitTestCache.pinOffsets.minByOrNull { (_, pos) ->
                            hypot((pos.x - tapOffset.x).toDouble(), (pos.y - tapOffset.y).toDouble())
                        }
                        if (hit != null) {
                            val dist = hypot((hit.second.x - tapOffset.x).toDouble(), (hit.second.y - tapOffset.y).toDouble())
                            if (dist <= 64.0) {
                                callback(hit.first)
                            }
                        }
                    },
                    onDoubleTap = { tapOffset ->
                        if (zoom > 1.35f) {
                            zoom = 1f
                            pan = Offset.Zero
                        } else {
                            updateZoom(2.2f, focalPoint = tapOffset)
                        }
                    },
                    onLongPress = { pressOffset ->
                        val callback = latestOnCourseLongPress ?: return@detectTapGestures
                        val snapped = snapOffsetToRoute(pressOffset, hitTestCache.projectedRoute)
                        if (snapped != null) {
                            callback(snapped)
                        }
                    }
                )
            }
    } else {
        Modifier
    }

    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f) }

    Surface(
        modifier = modifier.testTag("editorial_course_map"),
        shape = RoundedCornerShape(18.dp),
        color = paperBg,
        border = BorderStroke(1.dp, colorScheme.outlineVariant)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Static / camera-cached map layer: NEVER invalidates on runner pulse animation frames!
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .onSizeChanged { canvasSize = it }
                    .then(gestureModifier)
                    .drawWithCache {
                        val bounds = projectionBounds
                        val currentZoom = zoom
                        val currentPan = pan
                        val currentRoads = activeRoads
                        val currentSelectedId = selectedSpotId

                        if (bounds == null) {
                            hitTestCache.pinOffsets = emptyList()
                            hitTestCache.projectedRoute = emptyList()
                            onDrawBehind {
                                drawGraticule(gridColor)
                            }
                        } else {
                            fun project(lat: Double, lng: Double): Offset =
                                bounds.project(lat, lng, size, currentZoom, currentPan)

                            val pinPositions = spots.map { it to project(it.latitude, it.longitude) }
                            hitTestCache.pinOffsets = pinPositions.map { (pin, pos) -> pin.id to pos }
                            val runnerOffset = runnerPosition?.let { project(it.lat, it.lng) }

                            val avoidLabelPoints = buildList(pinPositions.size + 1) {
                                pinPositions.forEach { add(it.second) }
                                runnerOffset?.let { add(it) }
                            }
                            val preparedRoads = if (currentRoads.isNotEmpty()) {
                                prepareMajorRoadLayer(
                                    roads = currentRoads,
                                    size = size,
                                    zoom = currentZoom,
                                    paints = roadLabelPaints,
                                    project = ::project,
                                    avoidPoints = avoidLabelPoints
                                )
                            } else {
                                null
                            }

                            val routePath = Path()
                            val projectedRoute = ArrayList<Pair<RoutePoint, Offset>>(routePoints.size)
                            routePoints.forEachIndexed { idx, pt ->
                                val o = project(pt.lat, pt.lng)
                                projectedRoute.add(pt to o)
                                if (idx == 0) routePath.moveTo(o.x, o.y) else routePath.lineTo(o.x, o.y)
                            }
                            hitTestCache.projectedRoute = projectedRoute

                            val startPt = project(routePoints.first().lat, routePoints.first().lng)
                            val finishPt = project(routePoints.last().lat, routePoints.last().lng)

                            val attendedPinPositions = pinPositions.filterNot { it.first.isSkipped }
                            val transferArcs = buildList(max(0, attendedPinPositions.size - 1)) {
                                for (i in 1 until attendedPinPositions.size) {
                                    val prevPos = attendedPinPositions[i - 1].second
                                    val currPos = attendedPinPositions[i].second
                                    val currPin = attendedPinPositions[i].first
                                    val arcColor = when {
                                        currPin.isParkingStop -> parkingColor
                                        currPin.isBreakStop -> ochreColor
                                        currPin.feasibility == FeasibilityRating.COMFORTABLE -> transferColor
                                        currPin.feasibility == FeasibilityRating.TIGHT -> ochreColor
                                        else -> crimsonColor
                                    }
                                    val mid = Offset((prevPos.x + currPos.x) / 2f, (prevPos.y + currPos.y) / 2f)
                                    val dx = currPos.x - prevPos.x
                                    val dy = currPos.y - prevPos.y
                                    val control = Offset(mid.x - dy * 0.14f, mid.y + dx * 0.14f)
                                    val transferPath = Path().apply {
                                        moveTo(prevPos.x, prevPos.y)
                                        quadraticTo(control.x, control.y, currPos.x, currPos.y)
                                    }
                                    add(transferPath to arcColor)
                                }
                            }

                            // Subtle dotted tether lines from off-course address/parking pins (>=60m) to their snapped course anchor
                            val pinTethers = buildList {
                                for ((pin, pos) in pinPositions) {
                                    if (pin.isSkipped || pin.isBreakStop) continue
                                    val snap = AddressImportEngine.snapPointToRoute(pin.latitude, pin.longitude, routePoints)
                                    if (snap.offCourseMeters >= 60.0) {
                                        val anchorOffset = project(snap.snappedLat, snap.snappedLng)
                                        val tetherColor = if (pin.isParkingStop) parkingColor else routeColor
                                        add(Triple(pos, anchorOffset, tetherColor))
                                    }
                                }
                            }

                            onDrawBehind {
                                drawGraticule(gridColor)

                                if (preparedRoads != null) {
                                    drawPreparedRoadLayer(
                                        layer = preparedRoads,
                                        zoom = currentZoom,
                                        palette = roadPalette,
                                        paints = roadLabelPaints
                                    )
                                }

                                // Course polyline with crisp paper halo + terracotta ink ribbon
                                drawPath(
                                    path = routePath,
                                    color = routeHalo.copy(alpha = 0.90f),
                                    style = Stroke(width = 13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                                drawPath(
                                    path = routePath,
                                    color = routeColor,
                                    style = Stroke(width = 6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )

                                // Start & Finish badges
                                drawCircle(color = pineColor, radius = 9f, center = startPt)
                                drawCircle(color = cardBg, radius = 4f, center = startPt)
                                drawCircle(color = inkColor, radius = 10f, center = finishPt)
                                drawCircle(color = cardBg, radius = 4.5f, center = finishPt)

                                // Spectator transfer dashed arcs between consecutive viewing spots
                                for ((transferPath, arcColor) in transferArcs) {
                                    drawPath(
                                        path = transferPath,
                                        color = arcColor.copy(alpha = 0.72f),
                                        style = Stroke(width = 3.5f, pathEffect = dashEffect, cap = StrokeCap.Round)
                                    )
                                }

                                // Off-course pin-to-route tether lines + anchor dots on the course
                                for ((pinPos, anchorPos, tetherColor) in pinTethers) {
                                    drawLine(
                                        color = tetherColor.copy(alpha = 0.72f),
                                        start = pinPos,
                                        end = anchorPos,
                                        strokeWidth = 3f,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                                        cap = StrokeCap.Round
                                    )
                                    drawCircle(color = cardBg, radius = 6.5f, center = anchorPos)
                                    drawCircle(color = tetherColor, radius = 4f, center = anchorPos)
                                }

                                // Numbered viewing spot medallions, amber breaks, and blue rounded-square parking shields
                                val textHalfOffset = (pinNumberPaint.descent() + pinNumberPaint.ascent()) / 2f
                                for ((pin, pos) in pinPositions) {
                                    val isSelected = pin.id == currentSelectedId
                                    val outerRadius = if (isSelected) 24f else 19f
                                    if (isSelected) {
                                        val haloColor = when {
                                            pin.isParkingStop -> parkingColor
                                            pin.isBreakStop -> ochreColor
                                            else -> routeColor
                                        }
                                        drawCircle(
                                            color = haloColor.copy(alpha = 0.22f),
                                            radius = 34f,
                                            center = pos
                                        )
                                    }
                                    if (pin.isParkingStop) {
                                        val half = outerRadius
                                        val topLeft = Offset(pos.x - half, pos.y - half)
                                        val boxSize = Size(half * 2f, half * 2f)
                                        val corner = CornerRadius(10f, 10f)
                                        if (pin.isSkipped) {
                                            drawRoundRect(
                                                color = cardBg.copy(alpha = 0.86f),
                                                topLeft = topLeft,
                                                size = boxSize,
                                                cornerRadius = corner
                                            )
                                            drawRoundRect(
                                                color = parkingColor.copy(alpha = 0.45f),
                                                topLeft = topLeft,
                                                size = boxSize,
                                                cornerRadius = corner,
                                                style = Stroke(width = 3f)
                                            )
                                            pinNumberPaint.color = parkingColor.copy(alpha = 0.55f).toArgb()
                                            drawContext.canvas.nativeCanvas.drawText(
                                                "P",
                                                pos.x,
                                                pos.y - textHalfOffset,
                                                pinNumberPaint
                                            )
                                            pinNumberPaint.color = cardBg.toArgb()
                                        } else {
                                            val haloHalf = half + 3.5f
                                            drawRoundRect(
                                                color = cardBg,
                                                topLeft = Offset(pos.x - haloHalf, pos.y - haloHalf),
                                                size = Size(haloHalf * 2f, haloHalf * 2f),
                                                cornerRadius = CornerRadius(12f, 12f)
                                            )
                                            drawRoundRect(
                                                color = if (isSelected) routeColor else parkingColor,
                                                topLeft = topLeft,
                                                size = boxSize,
                                                cornerRadius = corner
                                            )
                                            drawContext.canvas.nativeCanvas.drawText(
                                                "P",
                                                pos.x,
                                                pos.y - textHalfOffset,
                                                pinNumberPaint
                                            )
                                        }
                                    } else if (pin.isSkipped) {
                                        drawCircle(color = cardBg.copy(alpha = 0.82f), radius = outerRadius, center = pos)
                                        drawCircle(
                                            color = inkColor.copy(alpha = 0.35f),
                                            radius = outerRadius,
                                            center = pos,
                                            style = Stroke(width = 3f)
                                        )
                                        pinNumberPaint.color = inkColor.copy(alpha = 0.45f).toArgb()
                                        drawContext.canvas.nativeCanvas.drawText(
                                            if (pin.isBreakStop) "B" else pin.number.toString(),
                                            pos.x,
                                            pos.y - textHalfOffset,
                                            pinNumberPaint
                                        )
                                        pinNumberPaint.color = cardBg.toArgb()
                                    } else {
                                        val pinFill = when {
                                            pin.isBreakStop -> ochreColor
                                            isSelected -> routeColor
                                            pin.passed -> inkColor.copy(alpha = 0.45f)
                                            pin.feasibility == FeasibilityRating.AT_RISK -> crimsonColor
                                            pin.feasibility == FeasibilityRating.TIGHT -> ochreColor
                                            else -> pineColor
                                        }
                                        drawCircle(color = cardBg, radius = outerRadius + 3.5f, center = pos)
                                        drawCircle(color = pinFill, radius = outerRadius, center = pos)
                                        drawContext.canvas.nativeCanvas.drawText(
                                            if (pin.isBreakStop) "B" else pin.number.toString(),
                                            pos.x,
                                            pos.y - textHalfOffset,
                                            pinNumberPaint
                                        )
                                    }
                                }
                            }
                        }
                    }
            )

            // Dedicated lightweight overlay for animated runner pulse (only composed when runnerPosition != null)
            if (runnerPosition != null && projectionBounds != null) {
                RunnerPulseOverlay(
                    bounds = projectionBounds,
                    runnerPosition = runnerPosition,
                    zoom = zoom,
                    pan = pan,
                    routeColor = routeColor,
                    cardBg = cardBg,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(18.dp))
                )
            }

            // Editorial Map Legend pill (top-start)
            Surface(
                color = cardBg.copy(alpha = 0.92f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDot(color = routeColor, label = stringResource(R.string.map_legend_course))
                    LegendDot(color = pineColor, label = stringResource(R.string.map_legend_spots))
                    if (hasParkingPins) {
                        LegendDot(color = parkingColor, label = "Parking")
                    }
                    if (runnerPosition != null) {
                        LegendDot(color = ochreColor, label = stringResource(R.string.map_legend_runner))
                    }
                }
            }

            // Major Roads toggle / status pill (top-end on interactive maps)
            if (interactive && roadBbox != null) {
                RoadsOverlayTogglePill(
                    showRoads = showRoads,
                    roadsState = roadsState,
                    onClick = {
                        if (showRoads && roadsState is MajorRoadsState.Unavailable) {
                            retryCounter += 1
                        } else {
                            showRoads = !showRoads
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                )
            }

            // Bottom overlays: zoom controls above a dedicated lower-right © OpenStreetMap pill,
            // with the long-press hint in its own separate lower-left pill so OSM attribution is never cut off.
            val showLongPressHint = interactive && onCourseLongPress != null
            val showOsmAttribution = activeRoads.isNotEmpty()
            if (interactive || showLongPressHint || showOsmAttribution) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (interactive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = cardBg.copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, colorScheme.outlineVariant)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (zoom > 1.05f || pan != Offset.Zero) {
                                        IconButton(
                                            onClick = {
                                                zoom = 1f
                                                pan = Offset.Zero
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("map_reset_zoom_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.MyLocation,
                                                contentDescription = stringResource(R.string.map_reset_zoom),
                                                tint = colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { updateZoom(zoom / 1.45f) },
                                        enabled = zoom > 1.02f,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("map_zoom_out_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Remove,
                                            contentDescription = stringResource(R.string.map_zoom_out),
                                            tint = if (zoom > 1.02f) colorScheme.onSurface else colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { updateZoom(zoom * 1.45f) },
                                        enabled = zoom < 3.75f,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("map_zoom_in_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Add,
                                            contentDescription = stringResource(R.string.map_zoom_in),
                                            tint = if (zoom < 3.75f) colorScheme.onSurface else colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (showLongPressHint || showOsmAttribution) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            if (showLongPressHint) {
                                Surface(
                                    color = cardBg.copy(alpha = 0.88f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(end = if (showOsmAttribution) 8.dp else 0.dp)
                                        .testTag("map_long_press_hint")
                                ) {
                                    Text(
                                        text = stringResource(R.string.map_long_press_hint),
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            } else {
                                Box(Modifier.size(1.dp))
                            }

                            if (showOsmAttribution) {
                                Surface(
                                    color = cardBg.copy(alpha = 0.88f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.testTag("map_osm_attribution")
                                ) {
                                    Text(
                                        text = stringResource(R.string.map_osm_attribution),
                                        style = MilepostTextStyles.TelemetrySmall,
                                        color = colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGraticule(gridColor: Color) {
    val gridStep = 56f
    var gx = gridStep
    while (gx < size.width) {
        drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
        gx += gridStep
    }
    var gy = gridStep
    while (gy < size.height) {
        drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
        gy += gridStep
    }
}

@Composable
private fun RunnerPulseOverlay(
    bounds: MapProjectionBounds,
    runnerPosition: RoutePoint,
    zoom: Float,
    pan: Offset,
    routeColor: Color,
    cardBg: Color,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "runnerPulse")
    val pulseRadius by pulseTransition.animateFloat(
        initialValue = 12f,
        targetValue = 28f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "runnerPulseRadius"
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "runnerPulseAlpha"
    )

    Canvas(modifier = modifier) {
        val pos = bounds.project(runnerPosition.lat, runnerPosition.lng, size, zoom, pan)
        drawCircle(
            color = routeColor.copy(alpha = pulseAlpha),
            radius = pulseRadius,
            center = pos
        )
        drawCircle(color = cardBg, radius = 12f, center = pos)
        drawCircle(color = routeColor, radius = 8.5f, center = pos)
    }
}

@Composable
private fun RoadsOverlayTogglePill(
    showRoads: Boolean,
    roadsState: MajorRoadsState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val isLoading = showRoads && roadsState is MajorRoadsState.Loading
    val isUnavailable = showRoads && roadsState is MajorRoadsState.Unavailable
    val label = when {
        isLoading -> stringResource(R.string.map_roads_loading)
        isUnavailable -> stringResource(R.string.map_roads_retry)
        else -> stringResource(R.string.map_roads_label)
    }
    val a11yDescription = when {
        isUnavailable -> stringResource(R.string.map_roads_retry)
        showRoads -> stringResource(R.string.map_roads_toggle_hide)
        else -> stringResource(R.string.map_roads_toggle_show)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(
                role = Role.Button,
                onClick = onClick
            )
            .semantics { contentDescription = a11yDescription }
            .padding(6.dp)
            .testTag("map_roads_toggle_button")
    ) {
        Surface(
            color = if (showRoads && !isUnavailable) {
                colorScheme.surface.copy(alpha = 0.94f)
            } else {
                colorScheme.surfaceVariant.copy(alpha = 0.90f)
            },
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (showRoads && !isUnavailable) {
                    colorScheme.tertiary.copy(alpha = 0.65f)
                } else {
                    colorScheme.outlineVariant
                }
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when {
                    isLoading -> CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.75.dp,
                        color = colorScheme.tertiary
                    )
                    isUnavailable -> Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = colorScheme.error,
                        modifier = Modifier.size(14.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Filled.Layers,
                        contentDescription = null,
                        tint = if (showRoads) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = label,
                    style = MilepostTextStyles.TelemetrySmall,
                    color = if (showRoads) colorScheme.onSurface else colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MilepostTextStyles.TelemetrySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

fun List<ViewingSpot>.toPreviewPins(): List<MapSpotPin> = mapIndexed { idx, spot ->
    MapSpotPin(
        id = spot.id.ifBlank { "preview_$idx" },
        number = idx + 1,
        name = spot.name,
        latitude = spot.latitude,
        longitude = spot.longitude
    )
}

private fun snapOffsetToRoute(
    press: Offset,
    projectedRoute: List<Pair<RoutePoint, Offset>>
): RoutePoint? {
    if (projectedRoute.size < 2) return null
    var bestDist = Double.POSITIVE_INFINITY
    var bestPoint: RoutePoint? = null

    for (i in 1 until projectedRoute.size) {
        val (p1, o1) = projectedRoute[i - 1]
        val (p2, o2) = projectedRoute[i]
        val dx = (o2.x - o1.x).toDouble()
        val dy = (o2.y - o1.y).toDouble()
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq > 0.0001) {
            (((press.x - o1.x) * dx + (press.y - o1.y) * dy) / lenSq).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val projX = o1.x + dx * t
        val projY = o1.y + dy * t
        val dist = hypot(press.x - projX, press.y - projY)
        if (dist < bestDist) {
            bestDist = dist
            bestPoint = RoutePoint(
                lat = p1.lat + (p2.lat - p1.lat) * t,
                lng = p1.lng + (p2.lng - p1.lng) * t,
                km = p1.km + (p2.km - p1.km) * t
            )
        }
    }
    return bestPoint
}
