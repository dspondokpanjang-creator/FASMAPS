package com.example

import android.graphics.PointF
import java.util.Locale
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot

// Coordinate translation helper values
private const val PIXELS_PER_DEGREE_AT_ZOOM_100 = 300000f

fun coordinateToPoint(
    coord: FASCoordinate,
    center: FASCoordinate,
    zoom: Float,
    width: Float,
    height: Float,
    pan: PointF
): Offset {
    val scale = PIXELS_PER_DEGREE_AT_ZOOM_100 * (zoom / 100.0f)
    val x = (width / 2f) + ((coord.lng - center.lng) * scale).toFloat() + pan.x
    val y = (height / 2f) - ((coord.lat - center.lat) * scale).toFloat() + pan.y
    return Offset(x, y)
}

fun pointToCoordinate(
    point: Offset,
    center: FASCoordinate,
    zoom: Float,
    width: Float,
    height: Float,
    pan: PointF
): FASCoordinate {
    val scale = PIXELS_PER_DEGREE_AT_ZOOM_100 * (zoom / 100.0f)
    val lng = center.lng + ((point.x - (width / 2f) - pan.x) / scale)
    val lat = center.lat - ((point.y - (height / 2f) - pan.y) / scale)
    return FASCoordinate(lat, lng)
}

@Composable
fun FASMapCanvas(
    viewModel: MapViewModel,
    modifier: Modifier = Modifier
) {
    val layers by viewModel.layers.collectAsState()
    val zoom by viewModel.zoom.collectAsState()
    val panOffset by viewModel.panOffset.collectAsState()
    val mapCenterCoord by viewModel.mapCenterCoord.collectAsState()
    val mapMode by viewModel.mapMode.collectAsState()
    val selectedFeature by viewModel.selectedFeature.collectAsState()
    val drawingCoordinates by viewModel.drawingCoordinates.collectAsState()
    val currentGPSLocation by viewModel.currentGPSLocation.collectAsState()
    val basemapType by viewModel.selectedBasemapType.collectAsState()

    var canvasWidth by remember { mutableStateOf(0f) }
    var canvasHeight by remember { mutableStateOf(0f) }

    // Touch and drag states for vertex editing
    var activeDragVertexIndex by remember { mutableStateOf<Int?>(null) }
    var dragFeature by remember { mutableStateOf<FASFeature?>(null) }

    val density = LocalDensity.current

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(mapMode, selectedFeature, zoom, panOffset, mapCenterCoord, layers) {
                    // Tap gestures for selection and placing coordinates
                    detectTapGestures(
                        onTap = { tapOffset ->
                            val tappedCoord = pointToCoordinate(
                                tapOffset,
                                mapCenterCoord,
                                zoom,
                                canvasWidth,
                                canvasHeight,
                                panOffset
                            )

                            when (mapMode) {
                                is MapMode.Select -> {
                                    // 1. Check if we tapped a vertex of the selected feature to activate dragging
                                    var clickedVertexIndex: Int? = null
                                    selectedFeature?.let { selF ->
                                        for ((idx, coord) in selF.coordinates.withIndex()) {
                                            val pt = coordinateToPoint(
                                                coord,
                                                mapCenterCoord,
                                                zoom,
                                                canvasWidth,
                                                canvasHeight,
                                                panOffset
                                            )
                                            if (hypot(tapOffset.x - pt.x, tapOffset.y - pt.y) < 30f) {
                                                clickedVertexIndex = idx
                                                break
                                            }
                                        }
                                    }

                                    if (clickedVertexIndex != null) {
                                        activeDragVertexIndex = clickedVertexIndex
                                        dragFeature = selectedFeature
                                        viewModel.showToast("Dragging vertex #${clickedVertexIndex!! + 1}")
                                    } else {
                                        // 2. Select a feature nearby
                                        var closestFeature: FASFeature? = null
                                        var minDistance = 40f // threshold in pixels

                                        for (layer in layers) {
                                            if (!layer.isVisible) continue
                                            for (feature in layer.features) {
                                                for (coord in feature.coordinates) {
                                                    val pt = coordinateToPoint(
                                                        coord,
                                                        mapCenterCoord,
                                                        zoom,
                                                        canvasWidth,
                                                        canvasHeight,
                                                        panOffset
                                                    )
                                                    val dist = hypot(tapOffset.x - pt.x, tapOffset.y - pt.y)
                                                    if (dist < minDistance) {
                                                        minDistance = dist
                                                        closestFeature = feature
                                                    }
                                                }
                                            }
                                        }

                                        if (closestFeature != null) {
                                            viewModel.selectFeature(closestFeature)
                                            // Center map slightly on selected
                                            val firstCoord = closestFeature.coordinates.firstOrNull()
                                            if (firstCoord != null) {
                                                viewModel.mapCenterCoord.value = firstCoord
                                                viewModel.panOffset.value = PointF(0f, 0f)
                                            }
                                            viewModel.showToast("Selected Feature: ${closestFeature.attributes["name"] ?: closestFeature.id.take(6)}")
                                        } else {
                                            viewModel.selectFeature(null)
                                        }
                                    }
                                }
                                is MapMode.Point -> {
                                    viewModel.addCoordinateToDrawing(tappedCoord)
                                    viewModel.saveCurrentDrawing()
                                }
                                is MapMode.Line, is MapMode.Polygon -> {
                                    viewModel.addCoordinateToDrawing(tappedCoord)
                                    viewModel.showToast("Added vertex #${drawingCoordinates.size + 1}")
                                }
                            }
                        }
                    )
                }
                .pointerInput(mapMode, selectedFeature, zoom, panOffset, mapCenterCoord) {
                    // Drag gestures for both panning the map or dragging a vertex
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            if (mapMode is MapMode.Select && selectedFeature != null) {
                                for ((idx, coord) in selectedFeature!!.coordinates.withIndex()) {
                                    val pt = coordinateToPoint(
                                        coord,
                                        mapCenterCoord,
                                        zoom,
                                        canvasWidth,
                                        canvasHeight,
                                        panOffset
                                    )
                                    if (hypot(startOffset.x - pt.x, startOffset.y - pt.y) < 40f) {
                                        activeDragVertexIndex = idx
                                        dragFeature = selectedFeature
                                        break
                                    }
                                }
                            }
                        },
                        onDrag = { change, dragAmount ->
                            val activeIdx = activeDragVertexIndex
                            val activeF = dragFeature
                            if (mapMode is MapMode.Select && activeIdx != null && activeF != null) {
                                // Dragging a vertex
                                val currentPt = coordinateToPoint(
                                    activeF.coordinates[activeIdx],
                                    mapCenterCoord,
                                    zoom,
                                    canvasWidth,
                                    canvasHeight,
                                    panOffset
                                )
                                val newPt = Offset(currentPt.x + dragAmount.x, currentPt.y + dragAmount.y)
                                val newCoord = pointToCoordinate(
                                    newPt,
                                    mapCenterCoord,
                                    zoom,
                                    canvasWidth,
                                    canvasHeight,
                                    panOffset
                                )
                                viewModel.updateFeatureVertex(activeF, activeIdx, newCoord)
                            } else {
                                // Panning the map
                                val currentPan = panOffset
                                viewModel.panOffset.value = PointF(
                                    currentPan.x + dragAmount.x,
                                    currentPan.y + dragAmount.y
                                )
                            }
                            change.consume()
                        },
                        onDragEnd = {
                            activeDragVertexIndex = null
                            dragFeature = null
                        }
                    )
                }
                // Gesture detector for pinch-to-zoom
                .pointerInput(zoom, panOffset) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val newZoom = (zoom * gestureZoom).coerceIn(10.0f, 5000.0f)
                        viewModel.zoom.value = newZoom
                        
                        // Adjust pan slightly to zoom on center
                        val currentPan = panOffset
                        viewModel.panOffset.value = PointF(
                            currentPan.x + pan.x,
                            currentPan.y + pan.y
                        )
                    }
                }
        ) {
            canvasWidth = size.width
            canvasHeight = size.height

            val gridPaint = Paint().apply {
                color = if (basemapType == "Dark Slate") Color(0xFF2C323E) else Color(0xFFE0E0E0)
                strokeWidth = 1f
                style = PaintingStyle.Stroke
            }

            // 1. Draw Basemap Background
            when (basemapType) {
                "Dark Slate" -> {
                    drawRect(color = Color(0xFF1E222B))
                }
                "Clean Minimal" -> {
                    drawRect(color = Color(0xFFFAFAFA))
                }
                else -> { // Grid & Contours
                    drawRect(color = Color(0xFFF3F4F6))

                    // Draw Topographical Grid Lines (Visualizing a Professional survey grid)
                    val spacing = 150f
                    var x = panOffset.x % spacing
                    while (x < canvasWidth) {
                        drawLine(
                            color = Color(0xFFE5E7EB),
                            start = Offset(x, 0f),
                            end = Offset(x, canvasHeight),
                            strokeWidth = 1f
                        )
                        x += spacing
                    }
                    var y = panOffset.y % spacing
                    while (y < canvasHeight) {
                        drawLine(
                            color = Color(0xFFE5E7EB),
                            start = Offset(0f, y),
                            end = Offset(canvasWidth, y),
                            strokeWidth = 1f
                        )
                        y += spacing
                    }

                    // Draw Contour simulation circles for topographic feel
                    val centerX = (canvasWidth / 2f) + panOffset.x
                    val centerY = (canvasHeight / 2f) + panOffset.y
                    for (i in 1..8) {
                        drawCircle(
                            color = Color(0x1F8B5CF6), // Purple contours
                            center = Offset(centerX - 100f, centerY + 50f),
                            radius = i * 150f * (zoom / 100f),
                            style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f))
                        )
                    }
                }
            }

            // 2. Draw Latitude / Longitude lines and labels
            val scaleDegree = 0.005f // coordinates increment
            val textPaint = android.graphics.Paint().apply {
                color = if (basemapType == "Dark Slate") android.graphics.Color.GRAY else android.graphics.Color.DKGRAY
                textSize = 28f
                isAntiAlias = true
            }

            // Calculate bounding coordinate extent
            val leftCoord = pointToCoordinate(Offset(0f, 0f), mapCenterCoord, zoom, canvasWidth, canvasHeight, panOffset)
            val rightCoord = pointToCoordinate(Offset(canvasWidth, canvasHeight), mapCenterCoord, zoom, canvasWidth, canvasHeight, panOffset)

            // Dynamic grid values
            val startLng = (leftCoord.lng - (leftCoord.lng % scaleDegree)).toFloat()
            val endLng = (rightCoord.lng + (rightCoord.lng % scaleDegree)).toFloat()
            val startLat = (rightCoord.lat - (rightCoord.lat % scaleDegree)).toFloat()
            val endLat = (leftCoord.lat + (leftCoord.lat % scaleDegree)).toFloat()

            var currLng = startLng
            while (currLng <= endLng + scaleDegree) {
                val pt = coordinateToPoint(
                    FASCoordinate(mapCenterCoord.lat, currLng.toDouble()),
                    mapCenterCoord,
                    zoom,
                    canvasWidth,
                    canvasHeight,
                    panOffset
                )
                if (pt.x in 0f..canvasWidth) {
                    drawLine(
                        color = if (basemapType == "Dark Slate") Color(0x3FCCCCCC) else Color(0x40808080),
                        start = Offset(pt.x, 0f),
                        end = Offset(pt.x, canvasHeight),
                        strokeWidth = 1f
                    )
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            String.format(Locale.US, "%.3f°E", currLng),
                            pt.x + 8f,
                            canvasHeight - 20f,
                            textPaint
                        )
                    }
                }
                currLng += scaleDegree
            }

            var currLat = startLat
            while (currLat <= endLat + scaleDegree) {
                val pt = coordinateToPoint(
                    FASCoordinate(currLat.toDouble(), mapCenterCoord.lng),
                    mapCenterCoord,
                    zoom,
                    canvasWidth,
                    canvasHeight,
                    panOffset
                )
                if (pt.y in 0f..canvasHeight) {
                    drawLine(
                        color = if (basemapType == "Dark Slate") Color(0x3FCCCCCC) else Color(0x40808080),
                        start = Offset(0f, pt.y),
                        end = Offset(canvasWidth, pt.y),
                        strokeWidth = 1f
                    )
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            String.format(Locale.US, "%.3f°N", currLat),
                            20f,
                            pt.y - 8f,
                            textPaint
                        )
                    }
                }
                currLat += scaleDegree
            }

            // 3. Draw All Layers and Visible Features
            for (layer in layers) {
                if (!layer.isVisible) continue

                val colorVal = Color(android.graphics.Color.parseColor(layer.style.color))
                val fillColorVal = Color(android.graphics.Color.parseColor(layer.style.fillColor))
                val strokeW = layer.style.strokeWidth

                for (feature in layer.features) {
                    if (feature.coordinates.isEmpty()) continue

                    // Translate to screen coordinates
                    val pts = feature.coordinates.map {
                        coordinateToPoint(it, mapCenterCoord, zoom, canvasWidth, canvasHeight, panOffset)
                    }

                    // Highlight selected feature
                    val isSelected = selectedFeature?.id == feature.id
                    val drawColor = if (isSelected) Color(0xFF3B82F6) else colorVal // Blue highlight

                    when (feature.geometryType) {
                        LayerType.POINT -> {
                            val pt = pts.first()
                            // Highlight outer circle
                            if (isSelected) {
                                drawCircle(
                                    color = Color(0x4D3B82F6),
                                    radius = layer.style.size * 1.8f,
                                    center = pt
                                )
                            }
                            drawCircle(
                                color = drawColor,
                                radius = layer.style.size,
                                center = pt
                            )
                            drawCircle(
                                color = Color.White,
                                radius = layer.style.size * 0.4f,
                                center = pt
                            )
                        }
                        LayerType.LINE -> {
                            val path = Path().apply {
                                moveTo(pts.first().x, pts.first().y)
                                for (i in 1 until pts.size) {
                                    lineTo(pts[i].x, pts[i].y)
                                }
                            }
                            drawPath(
                                path = path,
                                color = drawColor,
                                style = Stroke(width = strokeW + (if (isSelected) 3f else 0f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )

                            // Draw vertices for selected features
                            if (isSelected) {
                                for (pt in pts) {
                                    drawCircle(
                                        color = Color.White,
                                        radius = 8f,
                                        center = pt
                                    )
                                    drawCircle(
                                        color = Color(0xFF3B82F6),
                                        radius = 6f,
                                        center = pt,
                                        style = Stroke(width = 2f)
                                    )
                                }
                            }
                        }
                        LayerType.POLYGON -> {
                            val path = Path().apply {
                                moveTo(pts.first().x, pts.first().y)
                                for (i in 1 until pts.size) {
                                    lineTo(pts[i].x, pts[i].y)
                                }
                                close()
                            }
                            // Fill
                            if (layer.style.isFilled) {
                                drawPath(
                                    path = path,
                                    color = if (isSelected) Color(0x333B82F6) else fillColorVal
                                )
                            }
                            // Border
                            drawPath(
                                path = path,
                                color = drawColor,
                                style = Stroke(width = strokeW + (if (isSelected) 3f else 0f), join = StrokeJoin.Round)
                            )

                            // Draw vertex handles for editor
                            if (isSelected) {
                                for (pt in pts) {
                                    drawCircle(
                                        color = Color.White,
                                        radius = 9f,
                                        center = pt
                                    )
                                    drawCircle(
                                        color = Color(0xFF3B82F6),
                                        radius = 6f,
                                        center = pt
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Draw Active/In-Progress Drawing Guides
            if (drawingCoordinates.isNotEmpty()) {
                val drawPts = drawingCoordinates.map {
                    coordinateToPoint(it, mapCenterCoord, zoom, canvasWidth, canvasHeight, panOffset)
                }

                // Draw connecting segments
                if (drawPts.size >= 2) {
                    val activePath = Path().apply {
                        moveTo(drawPts.first().x, drawPts.first().y)
                        for (i in 1 until drawPts.size) {
                            lineTo(drawPts[i].x, drawPts[i].y)
                        }
                        if (mapMode is MapMode.Polygon) {
                            close()
                        }
                    }
                    drawPath(
                        path = activePath,
                        color = Color(0xFFEF4444), // Vibrant Red for current edits
                        style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(15f, 10f), 0f))
                    )
                }

                // Draw added points/nodes
                for (pt in drawPts) {
                    drawCircle(
                        color = Color(0xFFEF4444),
                        radius = 8f,
                        center = pt
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 4f,
                        center = pt
                    )
                }
            }

            // 5. Draw GPS Location Dot & Accuracy Ring
            currentGPSLocation?.let { gpsLoc ->
                val gpsCoord = FASCoordinate(gpsLoc.latitude, gpsLoc.longitude)
                val gpsPt = coordinateToPoint(
                    gpsCoord,
                    mapCenterCoord,
                    zoom,
                    canvasWidth,
                    canvasHeight,
                    panOffset
                )

                // Render Location indicator on screen if inside bounds
                if (gpsPt.x in 0f..canvasWidth && gpsPt.y in 0f..canvasHeight) {
                    // Draw outer translucent accuracy ring
                    val accuracyInDegrees = (gpsLoc.accuracy / 111000f)
                    val radiusInPixels = accuracyInDegrees * PIXELS_PER_DEGREE_AT_ZOOM_100 * (zoom / 100.0f)
                    drawCircle(
                        color = Color(0x2210B981), // Greenish pulse
                        radius = radiusInPixels.coerceAtLeast(30f),
                        center = gpsPt
                    )
                    drawCircle(
                        color = Color(0xFF10B981),
                        radius = 12f,
                        center = gpsPt
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 4f,
                        center = gpsPt
                    )
                }
            }

            // 6. Draw Scale Bar (At the bottom-left corner)
            val scaleBarWidthPx = 180f
            val scaleBarOffset = Offset(40f, canvasHeight - 120f)
            
            // Calculate distance in meters for scaleBarWidthPx
            val currentScale = PIXELS_PER_DEGREE_AT_ZOOM_100 * (zoom / 100.0f) // pixels per degree
            val degreesForBar = scaleBarWidthPx / currentScale
            val metersForBar = degreesForBar * 111320.0 // meters

            val barLabel = when {
                metersForBar >= 1000.0 -> String.format(Locale.US, "%.1f km", metersForBar / 1000.0)
                else -> String.format(Locale.US, "%.0f m", metersForBar)
            }

            // Draw Scale line
            drawLine(
                color = if (basemapType == "Dark Slate") Color.White else Color.Black,
                start = scaleBarOffset,
                end = Offset(scaleBarOffset.x + scaleBarWidthPx, scaleBarOffset.y),
                strokeWidth = 4f
            )
            drawLine(
                color = if (basemapType == "Dark Slate") Color.White else Color.Black,
                start = scaleBarOffset,
                end = Offset(scaleBarOffset.x, scaleBarOffset.y - 12f),
                strokeWidth = 4f
            )
            drawLine(
                color = if (basemapType == "Dark Slate") Color.White else Color.Black,
                start = Offset(scaleBarOffset.x + scaleBarWidthPx, scaleBarOffset.y),
                end = Offset(scaleBarOffset.x + scaleBarWidthPx, scaleBarOffset.y - 12f),
                strokeWidth = 4f
            )

            // Draw Scale Text Label
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(
                    barLabel,
                    scaleBarOffset.x + 10f,
                    scaleBarOffset.y - 16f,
                    textPaint
                )
            }
        }
    }
}
