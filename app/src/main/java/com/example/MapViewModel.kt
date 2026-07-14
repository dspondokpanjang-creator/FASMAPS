package com.example

import android.app.Application
import android.location.Location
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Date
import java.util.UUID

sealed class MapMode {
    object Select : MapMode()
    object Point : MapMode()
    object Line : MapMode()
    object Polygon : MapMode()
}

class MapViewModel(application: Application) : AndroidViewModel(application) {

    private val db = FASDatabase.getDatabase(application)
    private val repository = FASRepository(db.fasDao())

    // UI state for layers and features loaded from database
    val layers: StateFlow<List<FASLayer>> = repository.layersWithFeatures
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Current selected active layer for drawing/editing
    private val _activeLayerId = MutableStateFlow<String?>(null)
    val activeLayerId: StateFlow<String?> = _activeLayerId.asStateFlow()

    // Viewport State
    val zoom = MutableStateFlow(100.0f) // zoom multiplier
    val panOffset = MutableStateFlow(android.graphics.PointF(0f, 0f))
    val mapCenterCoord = MutableStateFlow(FASCoordinate(-6.2088, 106.8456)) // Jakarta center default

    // Current Map Interaction Mode
    private val _mapMode = MutableStateFlow<MapMode>(MapMode.Select)
    val mapMode: StateFlow<MapMode> = _mapMode.asStateFlow()

    // Active Feature under edit or selection
    private val _selectedFeature = MutableStateFlow<FASFeature?>(null)
    val selectedFeature: StateFlow<FASFeature?> = _selectedFeature.asStateFlow()

    // Coordinate inputs during drawing (Line/Polygon)
    private val _drawingCoordinates = MutableStateFlow<List<FASCoordinate>>(emptyList())
    val drawingCoordinates: StateFlow<List<FASCoordinate>> = _drawingCoordinates.asStateFlow()

    // GPS Tracking State
    val currentGPSLocation = MutableStateFlow<Location?>(null)
    val isTrackingPath = MutableStateFlow(false)
    private val trackingPathPoints = mutableListOf<FASCoordinate>()

    // Attribute Editing Form State
    val editingAttributes = MutableStateFlow<Map<String, String>?>(null)

    // Notification State for User messages
    private val _notification = MutableSharedFlow<String>()
    val notification: SharedFlow<String> = _notification.asSharedFlow()

    // Custom Basemap Overlays
    val selectedBasemapType = MutableStateFlow("Grid & Contours") // Grid & Contours, Dark Slate, Clean Minimal
    val importedOverlayPath = MutableStateFlow<String?>(null)
    val importedOverlayOpacity = MutableStateFlow(0.6f)

    init {
        // Initialize with default layers if database is empty
        viewModelScope.launch {
            layers.firstOrNull { it.isNotEmpty() } ?: run {
                // Pre-populate some survey layers
                val ptLayer = FASLayer(
                    id = "layer_point_default",
                    name = "Points (Trees/Samples)",
                    type = LayerType.POINT,
                    style = LayerStyle(color = "#E91E63", size = 16f),
                    order = 0
                )
                val lineLayer = FASLayer(
                    id = "layer_line_default",
                    name = "Lines (Paths/Pipes)",
                    type = LayerType.LINE,
                    style = LayerStyle(color = "#00BCD4", strokeWidth = 5f),
                    order = 1
                )
                val polyLayer = FASLayer(
                    id = "layer_poly_default",
                    name = "Polygons (Land Boundaries)",
                    type = LayerType.POLYGON,
                    style = LayerStyle(color = "#4CAF50", isFilled = true, fillColor = "#404CAF50"),
                    order = 2
                )
                
                repository.insertLayer(ptLayer)
                repository.insertLayer(lineLayer)
                repository.insertLayer(polyLayer)

                _activeLayerId.value = "layer_point_default"
            }
        }
    }

    fun setActiveLayer(layerId: String) {
        _activeLayerId.value = layerId
    }

    fun setMapMode(mode: MapMode) {
        _mapMode.value = mode
        _drawingCoordinates.value = emptyList() // clear current drawing path
    }

    fun selectFeature(feature: FASFeature?) {
        _selectedFeature.value = feature
        if (feature != null) {
            editingAttributes.value = feature.attributes
        } else {
            editingAttributes.value = null
        }
    }

    fun showToast(message: String) {
        viewModelScope.launch {
            _notification.emit(message)
        }
    }

    // --- Drawing Operations ---

    fun addCoordinateToDrawing(coord: FASCoordinate) {
        _drawingCoordinates.value = _drawingCoordinates.value + coord
    }

    fun undoLastDrawingPoint() {
        val current = _drawingCoordinates.value
        if (current.isNotEmpty()) {
            _drawingCoordinates.value = current.dropLast(1)
        }
    }

    fun saveCurrentDrawing(attributes: Map<String, String> = emptyMap()) {
        val layerId = activeLayerId.value ?: return
        val currentMode = mapMode.value
        val coords = drawingCoordinates.value

        if (coords.isEmpty()) {
            showToast("Cannot save empty geometry")
            return
        }

        viewModelScope.launch {
            val geomType = when (currentMode) {
                is MapMode.Point -> LayerType.POINT
                is MapMode.Line -> LayerType.LINE
                is MapMode.Polygon -> LayerType.POLYGON
                else -> return@launch
            }

            val newFeature = FASFeature(
                id = UUID.randomUUID().toString(),
                layerId = layerId,
                geometryType = geomType,
                coordinates = coords,
                attributes = attributes + mapOf("name" to "Survey " + System.currentTimeMillis().toString().takeLast(4)),
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )

            repository.insertFeature(newFeature)
            _drawingCoordinates.value = emptyList()
            showToast("Feature saved successfully")
        }
    }

    // --- Interactive Editing Vertices ---

    fun updateFeatureVertex(feature: FASFeature, index: Int, newCoord: FASCoordinate) {
        val updatedCoords = feature.coordinates.toMutableList()
        if (index in updatedCoords.indices) {
            updatedCoords[index] = newCoord
            val updatedFeature = feature.copy(
                coordinates = updatedCoords,
                updatedAt = System.currentTimeMillis()
            )
            viewModelScope.launch {
                repository.insertFeature(updatedFeature)
                _selectedFeature.value = updatedFeature
            }
        }
    }

    fun deleteSelectedFeature() {
        val feature = selectedFeature.value ?: return
        viewModelScope.launch {
            repository.deleteFeature(feature.id)
            selectFeature(null)
            showToast("Feature deleted")
        }
    }

    fun updateSelectedFeatureAttributes(attrs: Map<String, String>) {
        val feature = selectedFeature.value ?: return
        val updated = feature.copy(attributes = attrs, updatedAt = System.currentTimeMillis())
        viewModelScope.launch {
            repository.insertFeature(updated)
            selectFeature(updated)
            showToast("Attributes saved")
        }
    }

    // --- Layer Operations ---

    fun createNewLayer(name: String, type: LayerType, style: LayerStyle) {
        viewModelScope.launch {
            val id = "layer_" + UUID.randomUUID().toString().take(6)
            val newLayer = FASLayer(
                id = id,
                name = name,
                type = type,
                style = style,
                order = (layers.value.maxOfOrNull { it.order } ?: 0) + 1
            )
            repository.insertLayer(newLayer)
            setActiveLayer(id)
            showToast("Layer created: $name")
        }
    }

    fun toggleLayerVisibility(layerId: String) {
        val layer = layers.value.find { it.id == layerId } ?: return
        viewModelScope.launch {
            repository.updateLayerVisibility(
                layerId = layer.id,
                isVisible = !layer.isVisible,
                order = layer.order,
                name = layer.name,
                type = layer.type,
                style = layer.style
            )
        }
    }

    fun updateLayerStyle(layerId: String, style: LayerStyle) {
        val layer = layers.value.find { it.id == layerId } ?: return
        viewModelScope.launch {
            repository.updateLayerVisibility(
                layerId = layer.id,
                isVisible = layer.isVisible,
                order = layer.order,
                name = layer.name,
                type = layer.type,
                style = style
            )
            showToast("Layer style updated")
        }
    }

    fun deleteLayer(layerId: String) {
        if (layers.value.size <= 1) {
            showToast("Cannot delete the last remaining layer")
            return
        }
        viewModelScope.launch {
            repository.deleteLayer(layerId)
            if (activeLayerId.value == layerId) {
                _activeLayerId.value = layers.value.firstOrNull { it.id != layerId }?.id
            }
            showToast("Layer deleted")
        }
    }

    // --- Import / Export Actions ---

    fun exportToGeoJSON(file: File) {
        viewModelScope.launch {
            try {
                val data = GDALHelper.exportToGeoJSON(layers.value)
                file.writeText(data)
                showToast("Exported to GeoJSON at: ${file.name}")
            } catch (e: Exception) {
                showToast("Export failed: ${e.localizedMessage}")
            }
        }
    }

    fun exportToKML(file: File) {
        viewModelScope.launch {
            try {
                val data = GDALHelper.exportToKML("FASMaps Survey", layers.value)
                file.writeText(data)
                showToast("Exported to KML at: ${file.name}")
            } catch (e: Exception) {
                showToast("Export failed: ${e.localizedMessage}")
            }
        }
    }

    fun exportToGPX(file: File) {
        viewModelScope.launch {
            try {
                val data = GDALHelper.exportToGPX("FASMaps Tracks", layers.value)
                file.writeText(data)
                showToast("Exported to GPX at: ${file.name}")
            } catch (e: Exception) {
                showToast("Export failed: ${e.localizedMessage}")
            }
        }
    }

    fun exportToCSV(file: File) {
        viewModelScope.launch {
            try {
                val data = GDALHelper.exportToCSV(layers.value)
                file.writeText(data)
                showToast("Exported to CSV at: ${file.name}")
            } catch (e: Exception) {
                showToast("Export failed: ${e.localizedMessage}")
            }
        }
    }

    fun exportToShapefile(layerId: String, outputDir: File, baseName: String) {
        val layer = layers.value.find { it.id == layerId } ?: return
        viewModelScope.launch {
            try {
                val success = GDALHelper.exportToShapefile(layer, outputDir, baseName)
                if (success) {
                    showToast("Exported Shapefile as $baseName.shp")
                } else {
                    showToast("Export failed: Layer contains no features")
                }
            } catch (e: Exception) {
                showToast("Export failed: ${e.localizedMessage}")
            }
        }
    }

    fun exportProjectFasMaps(file: File) {
        viewModelScope.launch {
            try {
                val data = ProjectManager.exportProject("Survey Workfile", layers.value)
                file.writeText(data)
                showToast("Saved Project File (.fasmaps) successfully!")
            } catch (e: Exception) {
                showToast("Export failed: ${e.localizedMessage}")
            }
        }
    }

    fun importProjectFasMaps(jsonStr: String) {
        viewModelScope.launch {
            try {
                val project = ProjectManager.importProject(jsonStr)
                if (project != null) {
                    repository.clearAll()
                    project.layers.forEach { layer ->
                        repository.insertLayer(layer)
                    }
                    _activeLayerId.value = project.layers.firstOrNull()?.id
                    
                    // Auto-center viewport to the newly imported workspace coordinates if features are present
                    val firstCoord = project.layers
                        .flatMap { it.features }
                        .firstOrNull()?.coordinates?.firstOrNull()
                    if (firstCoord != null) {
                        mapCenterCoord.value = firstCoord
                        panOffset.value = android.graphics.PointF(0f, 0f)
                        zoom.value = 100f
                    }
                    
                    showToast("Loaded project: ${project.projectName}")
                } else {
                    showToast("Invalid .fasmaps JSON structure")
                }
            } catch (e: Exception) {
                showToast("Import failed: ${e.localizedMessage}")
            }
        }
    }

    fun importGeoJSON(jsonStr: String, targetLayerId: String) {
        viewModelScope.launch {
            try {
                val features = GDALHelper.importFromGeoJSON(jsonStr, targetLayerId)
                if (features.isNotEmpty()) {
                    features.forEach { repository.insertFeature(it) }
                    showToast("Imported ${features.size} GeoJSON features")
                } else {
                    showToast("No valid features found in GeoJSON")
                }
            } catch (e: Exception) {
                showToast("GeoJSON Import failed: ${e.localizedMessage}")
            }
        }
    }

    fun importKML(kmlStr: String, targetLayerId: String) {
        viewModelScope.launch {
            try {
                val features = GDALHelper.importFromKML(kmlStr, targetLayerId)
                if (features.isNotEmpty()) {
                    features.forEach { repository.insertFeature(it) }
                    showToast("Imported ${features.size} KML features")
                } else {
                    showToast("No valid KML Placemarks found")
                }
            } catch (e: Exception) {
                showToast("KML Import failed: ${e.localizedMessage}")
            }
        }
    }

    fun importGPX(gpxStr: String, targetLayerId: String) {
        viewModelScope.launch {
            try {
                val features = GDALHelper.importFromGPX(gpxStr, targetLayerId)
                if (features.isNotEmpty()) {
                    features.forEach { repository.insertFeature(it) }
                    showToast("Imported ${features.size} GPX points/tracks")
                } else {
                    showToast("No valid GPX points/tracks found")
                }
            } catch (e: Exception) {
                showToast("GPX Import failed: ${e.localizedMessage}")
            }
        }
    }

    fun importCSV(csvStr: String, targetLayerId: String) {
        viewModelScope.launch {
            try {
                val features = GDALHelper.importFromCSV(csvStr, targetLayerId)
                if (features.isNotEmpty()) {
                    features.forEach { repository.insertFeature(it) }
                    showToast("Imported ${features.size} CSV records")
                } else {
                    showToast("No valid CSV records found with locations")
                }
            } catch (e: Exception) {
                showToast("CSV Import failed: ${e.localizedMessage}")
            }
        }
    }

    fun importShapefile(shpFile: File, targetLayerId: String) {
        viewModelScope.launch {
            try {
                val features = GDALHelper.importFromShapefile(shpFile, targetLayerId)
                if (features.isNotEmpty()) {
                    features.forEach { repository.insertFeature(it) }
                    showToast("Imported ${features.size} Shapefile records")
                } else {
                    showToast("No valid records found in Shapefile")
                }
            } catch (e: Exception) {
                showToast("Shapefile Import failed: ${e.localizedMessage}")
            }
        }
    }

    // --- Location Path Tracking ---

    fun toggleLocationTracking() {
        if (isTrackingPath.value) {
            // Stop tracking and save path
            isTrackingPath.value = false
            if (trackingPathPoints.size >= 2) {
                val layerId = activeLayerId.value ?: return
                viewModelScope.launch {
                    val trackFeature = FASFeature(
                        id = UUID.randomUUID().toString(),
                        layerId = layerId,
                        geometryType = LayerType.LINE,
                        coordinates = trackingPathPoints.toList(),
                        attributes = mapOf("name" to "GPS Track " + SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())),
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.insertFeature(trackFeature)
                    showToast("Saved tracked GPS path containing ${trackingPathPoints.size} nodes")
                    trackingPathPoints.clear()
                }
            } else {
                showToast("Path tracking stopped: Too few nodes collected")
                trackingPathPoints.clear()
            }
        } else {
            // Start tracking
            trackingPathPoints.clear()
            isTrackingPath.value = true
            showToast("GNSS path tracking started...")
        }
    }

    fun appendGPSLocation(location: Location) {
        currentGPSLocation.value = location
        if (isTrackingPath.value) {
            val coord = FASCoordinate(location.latitude, location.longitude)
            // Prevent adding adjacent duplicate points
            if (trackingPathPoints.isEmpty() || trackingPathPoints.last() != coord) {
                trackingPathPoints.add(coord)
            }
        }
    }
}
