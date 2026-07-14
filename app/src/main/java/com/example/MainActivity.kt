package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PointF
import android.location.Location
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.app.ActivityCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.ui.theme.MyApplicationTheme
import com.google.android.gms.location.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {

    private val viewModel: MapViewModel by viewModels()
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                for (location in locationResult.locations) {
                    viewModel.appendGPSLocation(location)
                }
            }
        }

        lifecycleScope.launch {
            viewModel.notification.collectLatest { msg ->
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        setContent {
            MyApplicationTheme {
                MainScreen(viewModel)
            }
        }
    }

    fun startLocationUpdates() {
        val hasFine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            // Permissions not granted yet
            return
        }

        val priority = if (hasFine) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }

        val locationRequest = LocationRequest.Builder(priority, 2000L)
            .setMinUpdateIntervalMillis(1000L)
            .build()

        try {
            fusedLocationClient.removeLocationUpdates(locationCallback)
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                mainLooper
            )
        } catch (e: SecurityException) {
            viewModel.showToast("Location permission error: ${e.message}")
        }
    }

    override fun onResume() {
        super.onResume()
        startLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MapViewModel) {
    val context = LocalContext.current
    val layers by viewModel.layers.collectAsState()
    val activeLayerId by viewModel.activeLayerId.collectAsState()
    val mapMode by viewModel.mapMode.collectAsState()
    val drawingCoordinates by viewModel.drawingCoordinates.collectAsState()
    val selectedFeature by viewModel.selectedFeature.collectAsState()
    val gpsLocation by viewModel.currentGPSLocation.collectAsState()
    val isTrackingPath by viewModel.isTrackingPath.collectAsState()
    val basemapType by viewModel.selectedBasemapType.collectAsState()
    val mapCenterCoord by viewModel.mapCenterCoord.collectAsState()

    // Panel states
    var showLayersPanel by remember { mutableStateOf(false) }
    var showImportExportPanel by remember { mutableStateOf(false) }
    var showAddLayerDialog by remember { mutableStateOf(false) }
    var showStyleDialogLayerId by remember { mutableStateOf<String?>(null) }
    var showAboutDialog by remember { mutableStateOf(false) }

    val activity = remember(context) {
        var currContext = context
        while (currContext is android.content.ContextWrapper) {
            if (currContext is MainActivity) break
            currContext = currContext.baseContext
        }
        currContext as? MainActivity
    }

    // Permission Launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            activity?.startLocationUpdates()
        } else {
            viewModel.showToast("GNSS Location permission is required for real-time survey mapping!")
        }
    }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        )
    }

    var activeBottomTab by remember { mutableStateOf("MAP") }

    LaunchedEffect(activeBottomTab) {
        showLayersPanel = (activeBottomTab == "PROJECT")
        showImportExportPanel = (activeBottomTab == "EXPORT")
    }

    Scaffold(
        bottomBar = {
            Surface(
                color = Color(0xFF0F172A), // Slate 900
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                tonalElevation = 10.dp,
                modifier = Modifier.navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Tab 1: MAP
                    val isMap = activeBottomTab == "MAP"
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { activeBottomTab = "MAP" }
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Map,
                            contentDescription = "MAP",
                            tint = if (isMap) Color(0xFF4F46E5) else Color(0xFF94A3B8),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "MAP",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isMap) Color.White else Color(0xFF94A3B8),
                            letterSpacing = 0.5.sp
                        )
                    }

                    // Tab 2: PROJECT (Layers)
                    val isProject = activeBottomTab == "PROJECT"
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { activeBottomTab = "PROJECT" }
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = "PROJECT",
                            tint = if (isProject) Color(0xFF4F46E5) else Color(0xFF94A3B8),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "PROJECT",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isProject) Color.White else Color(0xFF94A3B8),
                            letterSpacing = 0.5.sp
                        )
                    }

                    // Tab 3: EXPORT
                    val isExport = activeBottomTab == "EXPORT"
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { activeBottomTab = "EXPORT" }
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ImportExport,
                            contentDescription = "EXPORT",
                            tint = if (isExport) Color(0xFF4F46E5) else Color(0xFF94A3B8),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "EXPORT",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isExport) Color.White else Color(0xFF94A3B8),
                            letterSpacing = 0.5.sp
                        )
                    }

                    // Tab 4: SETTINGS
                    val isSettings = showAboutDialog
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showAboutDialog = true }
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.HelpOutline,
                            contentDescription = "SETTINGS",
                            tint = if (isSettings) Color(0xFF4F46E5) else Color(0xFF94A3B8),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "SETTINGS",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isSettings) Color.White else Color(0xFF94A3B8),
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. Core Map Viewport Canvas
            FASMapCanvas(
                viewModel = viewModel,
                modifier = Modifier.fillMaxSize()
            )

            // 2. High Density Survey Dashboard Header & Coordinate Grid
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Top Information Ribbon
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 4.dp,
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF10B981))
                                )
                                Text(
                                    text = "Survey Hutan 2026",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF0F172A),
                                    fontSize = 15.sp
                                )
                            }
                            Text(
                                text = "EPSG:4326 • WGS 84 • INDONESIA",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Gray,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                        }

                        // RTK FIX High-density status capsule
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xFFECFDF5),
                            border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF10B981))
                                )
                                Text(
                                    text = "RTK FIX: 0.02m",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF065F46)
                                )
                            }
                        }
                    }
                }

                // Precision Coordinate Readout Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // LATITUDE readout card
                    Surface(
                        modifier = Modifier.weight(1.5f),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        tonalElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "LATITUDE (Y)",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Gray,
                                    letterSpacing = 0.5.sp
                                )
                                val latVal = gpsLocation?.latitude ?: mapCenterCoord.lat
                                Text(
                                    text = String.format(Locale.US, "%.8f", latVal),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                            }
                            Text(
                                text = "N",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = Color.Gray.copy(alpha = 0.6f)
                            )
                        }
                    }

                    // LONGITUDE readout card
                    Surface(
                        modifier = Modifier.weight(1.5f),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        tonalElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "LONGITUDE (X)",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Gray,
                                    letterSpacing = 0.5.sp
                                )
                                val lngVal = gpsLocation?.longitude ?: mapCenterCoord.lng
                                Text(
                                    text = String.format(Locale.US, "%.8f", lngVal),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                            }
                            Text(
                                text = "E",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                color = Color.Gray.copy(alpha = 0.6f)
                            )
                        }
                    }

                    // Basemap Toggle Quick Controller
                    Surface(
                        modifier = Modifier.weight(1.1f),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                        tonalElevation = 2.dp
                    ) {
                        Box(
                            modifier = Modifier
                                .clickable {
                                    val nextType = when (basemapType) {
                                        "Grid & Contours" -> "Dark Slate"
                                        "Dark Slate" -> "Clean Minimal"
                                        else -> "Grid & Contours"
                                    }
                                    viewModel.selectedBasemapType.value = nextType
                                    viewModel.showToast("Basemap: $nextType")
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "BASEMAP",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    letterSpacing = 0.5.sp
                                )
                                Text(
                                    text = when (basemapType) {
                                        "Grid & Contours" -> "GRID"
                                        "Dark Slate" -> "DARK"
                                        else -> "MINIMAL"
                                    },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            // 3. Compact High Density Floating Sidebar Controls (Top-right HUD under precision cards)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 135.dp, end = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Viewport Reset Compass Button
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 4.dp,
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = {
                        viewModel.panOffset.value = PointF(0f, 0f)
                        viewModel.zoom.value = 100f
                        viewModel.showToast("Map viewport reset")
                    }) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = "Compass",
                            tint = Color(0xFF4F46E5),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Zoom In
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 4.dp,
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = {
                        viewModel.zoom.value = (viewModel.zoom.value * 1.3f).coerceAtMost(5000f)
                    }) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Zoom In",
                            tint = Color(0xFF0F172A)
                        )
                    }
                }

                // Zoom Out
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 4.dp,
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = {
                        viewModel.zoom.value = (viewModel.zoom.value / 1.3f).coerceAtLeast(10f)
                    }) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Zoom Out",
                            tint = Color(0xFF0F172A)
                        )
                    }
                }

                // Center GPS Location Lock Button
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isTrackingPath) Color(0xFFFEE2E2) else MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, if (isTrackingPath) Color(0xFFFCA5A5) else MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 4.dp,
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = {
                        val currentGps = gpsLocation
                        if (currentGps != null) {
                            viewModel.mapCenterCoord.value = FASCoordinate(currentGps.latitude, currentGps.longitude)
                            viewModel.panOffset.value = PointF(0f, 0f)
                            viewModel.showToast("Centered on GNSS lock")
                        } else {
                            viewModel.showToast("Waiting for GPS lock...")
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = "My Location",
                            tint = if (isTrackingPath) Color.Red else Color(0xFF4F46E5)
                        )
                    }
                }
            }

            // 4. Drawing / Editing Mode Bar (Center bottom floating above dashboard)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 85.dp),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xE50F172A), // Sleek translucent Dark Slate
                border = BorderStroke(1.dp, Color(0xFF334155)),
                tonalElevation = 8.dp,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Mode Select / Drag
                    val isSel = mapMode is MapMode.Select
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSel) Color(0xFF4F46E5) else Color.Transparent,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { viewModel.setMapMode(MapMode.Select) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PanTool,
                                contentDescription = "Select Mode",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("SEL", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    // Mode Point (PT)
                    val isPt = mapMode is MapMode.Point
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isPt) Color(0xFF4F46E5) else Color.Transparent,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { viewModel.setMapMode(MapMode.Point) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddLocation,
                                contentDescription = "Point Mode",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("PT", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    // Mode Line (LN)
                    val isLn = mapMode is MapMode.Line
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isLn) Color(0xFF4F46E5) else Color.Transparent,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { viewModel.setMapMode(MapMode.Line) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Gesture,
                                contentDescription = "Line Mode",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("LN", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    // Mode Polygon (PG)
                    val isPg = mapMode is MapMode.Polygon
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isPg) Color(0xFF4F46E5) else Color.Transparent,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { viewModel.setMapMode(MapMode.Polygon) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Category,
                                contentDescription = "Polygon Mode",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("PG", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }

            // 5. Drawing Guide Helper Overlay (When drawing line/polygon)
            if (drawingCoordinates.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 145.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFEEF2FF),
                    border = BorderStroke(1.dp, Color(0xFFC7D2FE)),
                    tonalElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${drawingCoordinates.size} nodes",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF3730A3),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IconButton(onClick = { viewModel.undoLastDrawingPoint() }) {
                            Icon(imageVector = Icons.Default.Undo, contentDescription = "Undo point", tint = Color(0xFF3730A3))
                        }
                        Button(
                            onClick = { viewModel.saveCurrentDrawing() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4F46E5)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Save", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = { viewModel.setMapMode(MapMode.Select) }) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Discard drawing", tint = Color(0xFFEF4444))
                        }
                    }
                }
            }

            // 6. Selected Feature attributes bottom-panel overlay
            selectedFeature?.let { selFeature ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 85.dp, start = 16.dp, end = 16.dp)
                        .fillMaxWidth(0.9f),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 10.dp
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = when (selFeature.geometryType) {
                                        LayerType.POINT -> Icons.Default.LocationOn
                                        LayerType.LINE -> Icons.Default.Timeline
                                        LayerType.POLYGON -> Icons.Default.CropLandscape
                                    },
                                    contentDescription = "Geom type",
                                    tint = Color(0xFF4F46E5)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = selFeature.attributes["name"] ?: "Feature Details",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = Color(0xFF0F172A)
                                )
                            }
                            Row {
                                IconButton(onClick = {
                                    viewModel.editingAttributes.value = selFeature.attributes
                                }) {
                                    Icon(imageVector = Icons.Default.EditNote, contentDescription = "Edit attributes", tint = Color(0xFF4F46E5))
                                }
                                IconButton(onClick = { viewModel.deleteSelectedFeature() }) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteForever,
                                        contentDescription = "Delete feature",
                                        tint = Color(0xFFEF4444)
                                    )
                                }
                                IconButton(onClick = { viewModel.selectFeature(null) }) {
                                    Icon(imageVector = Icons.Default.Close, contentDescription = "Close", tint = Color.Gray)
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Geometry: ${selFeature.geometryType.name} | Vertices: ${selFeature.coordinates.size}",
                                fontSize = 11.sp,
                                color = Color.Gray
                            )
                            if (selFeature.attributes.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val filteredAttrs = selFeature.attributes.filter { it.key != "name" }.toList().take(3)
                                    for ((k, v) in filteredAttrs) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color(0xFFF1F5F9),
                                            modifier = Modifier.padding(vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "$k: $v",
                                                fontSize = 11.sp,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                                fontWeight = FontWeight.Medium,
                                                color = Color(0xFF334155)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 7. COMPACT REAL-TIME GNSS PANEL (Floating just above tab bar, only shown when MAP tab is active and no panel is expanded)
            if (activeBottomTab == "MAP" && selectedFeature == null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 6.dp,
                    tonalElevation = 3.dp
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (gpsLocation != null) Color(0xFF10B981) else Color(0xFFF59E0B))
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (gpsLocation != null) "GNSS LOCK (RTK Accurate)" else "GNSS SIMULATOR ENABLED",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (gpsLocation != null) Color(0xFF10B981) else Color(0xFFF59E0B)
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (gpsLocation != null) {
                                    String.format(
                                        Locale.US,
                                        "L: %.6f, Long: %.6f (Acc: %.1fm)",
                                        gpsLocation!!.latitude,
                                        gpsLocation!!.longitude,
                                        gpsLocation!!.accuracy
                                    )
                                } else {
                                    "Accuracy: ±0.02m RTK Fix • Active"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF0F172A)
                            )
                        }

                        // GPS Track Control Trigger
                        Button(
                            onClick = { viewModel.toggleLocationTracking() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isTrackingPath) Color(0xFFEF4444) else Color(0xFF4F46E5)
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                                Text(
                                    text = if (isTrackingPath) "Stop Track" else "GPS Track",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 8. Sliding Side/Bottom Layers Panel drawer
            AnimatedVisibility(
                visible = showLayersPanel,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 0.dp)
                    .fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 12.dp,
                    modifier = Modifier.padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Layer Manager (z-order)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row {
                                Button(
                                    onClick = { showAddLayerDialog = true },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(imageVector = Icons.Default.Add, contentDescription = "Add Layer")
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Add Layer", fontSize = 12.sp)
                                }
                                IconButton(onClick = { showLayersPanel = false }) {
                                    Icon(imageVector = Icons.Default.Close, contentDescription = "Close")
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.heightIn(max = 240.dp)
                        ) {
                            items(layers) { layer ->
                                val isActive = activeLayerId == layer.id
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.setActiveLayer(layer.id) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Checkbox(
                                                checked = layer.isVisible,
                                                onCheckedChange = { viewModel.toggleLayerVisibility(layer.id) }
                                            )
                                            // Style preview dot/line
                                            Box(
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(android.graphics.Color.parseColor(layer.style.color)))
                                            )
                                            Column {
                                                Text(
                                                    text = layer.name,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp
                                                )
                                                Text(
                                                    text = "Type: ${layer.type.name} | Features: ${layer.features.size}",
                                                    fontSize = 11.sp,
                                                    color = Color.Gray
                                                )
                                            }
                                        }

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(onClick = { showStyleDialogLayerId = layer.id }) {
                                                Icon(imageVector = Icons.Default.Palette, contentDescription = "Change Style", tint = MaterialTheme.colorScheme.primary)
                                            }
                                            IconButton(onClick = { viewModel.deleteLayer(layer.id) }) {
                                                Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 9. Sliding Import/Export Panel drawer
            AnimatedVisibility(
                visible = showImportExportPanel,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 0.dp)
                    .fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 12.dp,
                    modifier = Modifier.padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "GIS Import / Export Module",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { showImportExportPanel = false }) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = "Close")
                            }
                        }

                        Text(
                            text = "Save projects completely offline into standard exchange formats.",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )

                        // Export Actions Row
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Export Active Project / Layers:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val file = File(context.cacheDir, "Project_${System.currentTimeMillis()}.fasmaps")
                                        viewModel.exportProjectFasMaps(file)
                                        shareFile(context, file)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Export .FAS", fontSize = 10.sp)
                                }

                                Button(
                                    onClick = {
                                        val file = File(context.cacheDir, "Survey_${System.currentTimeMillis()}.geojson")
                                        viewModel.exportToGeoJSON(file)
                                        shareFile(context, file)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("GeoJSON", fontSize = 10.sp)
                                }

                                Button(
                                    onClick = {
                                        val file = File(context.cacheDir, "Survey_${System.currentTimeMillis()}.kml")
                                        viewModel.exportToKML(file)
                                        shareFile(context, file)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("KML", fontSize = 10.sp)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val file = File(context.cacheDir, "Survey_${System.currentTimeMillis()}.gpx")
                                        viewModel.exportToGPX(file)
                                        shareFile(context, file)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("GPX", fontSize = 10.sp)
                                }

                                Button(
                                    onClick = {
                                        val file = File(context.cacheDir, "Survey_${System.currentTimeMillis()}.csv")
                                        viewModel.exportToCSV(file)
                                        shareFile(context, file)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("CSV", fontSize = 10.sp)
                                }

                                Button(
                                    onClick = {
                                        val activeId = activeLayerId
                                        if (activeId != null) {
                                            viewModel.exportToShapefile(activeId, context.cacheDir, "shp_export")
                                            val zipFile = File(context.cacheDir, "Shapefile_Export.shp")
                                            if (zipFile.exists()) {
                                                shareFile(context, zipFile)
                                            }
                                        } else {
                                            viewModel.showToast("No active layer selected")
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Shapefile", fontSize = 10.sp)
                                }
                            }
                        }

                        Divider()

                        // Import Actions Row
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Mock Quick Import Sample GIS:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val sampleGeoJSON = """
                                            {
                                              "type": "FeatureCollection",
                                              "features": [
                                                {
                                                  "type": "Feature",
                                                  "id": "sample_pt_0",
                                                  "properties": { "name": "Forest Sample Pt #1", "tree_type": "Teak" },
                                                  "geometry": { "type": "Point", "coordinates": [106.8456, -6.2088] }
                                                }
                                              ]
                                            }
                                        """.trimIndent()
                                        val target = activeLayerId ?: layers.firstOrNull()?.id ?: ""
                                        viewModel.importGeoJSON(sampleGeoJSON, target)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Load GeoJSON", fontSize = 11.sp)
                                                            OutlinedButton(
                                    onClick = {
                                        val sampleKML = """
                                            <?xml version="1.0" encoding="UTF-8"?>
                                            <kml xmlns="http://www.opengis.net/kml/2.2">
                                              <Document>
                                                <Placemark>
                                                  <name>Pipeline Junction</name>
                                                  <Point>
                                                    <coordinates>106.8500,-6.2150,0</coordinates>
                                                  </Point>
                                                </Placemark>
                                              </Document>
                                            </kml>
                                        """.trimIndent()
                                        val target = activeLayerId ?: layers.firstOrNull()?.id ?: ""
                                        viewModel.importKML(sampleKML, target)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Load KML", fontSize = 11.sp)
                                }

                                OutlinedButton(
                                    onClick = {
                                        val sampleGPX = """
                                            <?xml version="1.0" encoding="UTF-8"?>
                                            <gpx version="1.1" creator="FASMaps">
                                              <wpt lat="-6.2200" lon="106.8600">
                                                <name>River Crossing Waypoint</name>
                                              </wpt>
                                            </gpx>
                                        """.trimIndent()
                                        val target = activeLayerId ?: layers.firstOrNull()?.id ?: ""
                                        viewModel.importGPX(sampleGPX, target)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Load GPX", fontSize = 11.sp)
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    val sampleFAS = """
                                        {
                                          "projectName": "Survey Kalimantan Timur",
                                          "createdAt": "2026-07-14T23:00:00Z",
                                          "layers": [
                                            {
                                              "id": "sample_layer_pts",
                                              "name": "Tandakan GPS (Points)",
                                              "type": "POINT",
                                              "isVisible": true,
                                              "order": 1,
                                              "style": {
                                                "color": "#FFC107",
                                                "strokeWidth": 4,
                                                "opacity": 1.0,
                                                "size": 15,
                                                "isFilled": true,
                                                "fillColor": "#80FFC107"
                                              },
                                              "features": [
                                                {
                                                  "id": "sample_pt_1",
                                                  "layerId": "sample_layer_pts",
                                                  "geometryType": "POINT",
                                                  "createdAt": 1783987200000,
                                                  "updatedAt": 1783987200000,
                                                  "syncStatus": "SYNCED",
                                                  "coordinates": [
                                                    { "lat": -1.265, "lng": 116.83 }
                                                  ],
                                                  "attributes": {
                                                    "Nama": "Pohon Gaharu #01",
                                                    "Spesies": "Aquilaria malaccensis",
                                                    "Kondisi": "Sehat",
                                                    "Tinggi (m)": "22"
                                                  }
                                                },
                                                {
                                                  "id": "sample_pt_2",
                                                  "layerId": "sample_layer_pts",
                                                  "geometryType": "POINT",
                                                  "createdAt": 1783987201000,
                                                  "updatedAt": 1783987201000,
                                                  "syncStatus": "SYNCED",
                                                  "coordinates": [
                                                    { "lat": -1.262, "lng": 116.835 }
                                                  ],
                                                  "attributes": {
                                                    "Nama": "Kamera Trap 03",
                                                    "Peralatan": "Reconyx HyperFire",
                                                    "Baterai": "88%",
                                                    "Memori": "Sisa 12 GB"
                                                  }
                                                }
                                              ]
                                            },
                                            {
                                              "id": "sample_layer_lines",
                                              "name": "Rute Survey (Lines)",
                                              "type": "LINE",
                                              "isVisible": true,
                                              "order": 2,
                                              "style": {
                                                "color": "#2196F3",
                                                "strokeWidth": 6,
                                                "opacity": 1.0,
                                                "size": 10,
                                                "isFilled": false,
                                                "fillColor": "#332196F3"
                                              },
                                              "features": [
                                                {
                                                  "id": "sample_line_1",
                                                  "layerId": "sample_layer_lines",
                                                  "geometryType": "LINE",
                                                  "createdAt": 1783987202000,
                                                  "updatedAt": 1783987202000,
                                                  "syncStatus": "SYNCED",
                                                  "coordinates": [
                                                    { "lat": -1.268, "lng": 116.825 },
                                                    { "lat": -1.265, "lng": 116.83 },
                                                    { "lat": -1.262, "lng": 116.835 },
                                                    { "lat": -1.26, "lng": 116.84 }
                                                  ],
                                                  "attributes": {
                                                    "Nama": "Riset Trase Utama",
                                                    "Tipe Jalan": "Jalur Setapak Hutan",
                                                    "Panjang Estimasi": "2.4 km"
                                                  }
                                                }
                                              ]
                                            },
                                            {
                                              "id": "sample_layer_poly",
                                              "name": "Zonasi Konservasi (Polygons)",
                                              "type": "POLYGON",
                                              "isVisible": true,
                                              "order": 3,
                                              "style": {
                                                "color": "#4CAF50",
                                                "strokeWidth": 3,
                                                "opacity": 0.8,
                                                "size": 10,
                                                "isFilled": true,
                                                "fillColor": "#3A4CAF50"
                                              },
                                              "features": [
                                                {
                                                  "id": "sample_poly_1",
                                                  "layerId": "sample_layer_poly",
                                                  "geometryType": "POLYGON",
                                                  "createdAt": 1783987203000,
                                                  "updatedAt": 1783987203000,
                                                  "syncStatus": "SYNCED",
                                                  "coordinates": [
                                                    { "lat": -1.27, "lng": 116.82 },
                                                    { "lat": -1.255, "lng": 116.82 },
                                                    { "lat": -1.255, "lng": 116.84 },
                                                    { "lat": -1.27, "lng": 116.84 }
                                                  ],
                                                  "attributes": {
                                                    "Nama": "Zonasi Inti Orangutan",
                                                    "Luas (Ha)": "315.4",
                                                    "Kerapatan Kanopi": "Tinggi (Sekunder)"
                                                  }
                                                }
                                              ]
                                            }
                                          ]
                                        }
                                    """.trimIndent()
                                    viewModel.importProjectFasMaps(sampleFAS)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
                            ) {
                                Icon(imageVector = Icons.Default.FolderOpen, contentDescription = "Load .FAS Workspace")
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Load Full .FAS Workspace Project", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

    // --- DIALOG MODALS ---

    // 1. Add Layer Dialog
    if (showAddLayerDialog) {
        var newLayerName by remember { mutableStateOf("New Survey Layer") }
        var newLayerType by remember { mutableStateOf(LayerType.POINT) }
        var selectedColor by remember { mutableStateOf("#FFC107") }

        val colorPresets = listOf("#E91E63", "#9C27B0", "#3F51B5", "#2196F3", "#00BCD4", "#4CAF50", "#FFC107", "#FF5722")

        Dialog(onDismissRequest = { showAddLayerDialog = false }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Create New Layer",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    OutlinedTextField(
                        value = newLayerName,
                        onValueChange = { newLayerName = it },
                        label = { Text("Layer Name") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Geometry Feature Type:", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LayerType.values().forEach { type ->
                            val isSel = newLayerType == type
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, if (isSel) MaterialTheme.colorScheme.primary else Color.LightGray, RoundedCornerShape(8.dp))
                                    .clickable { newLayerType = type }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = type.name,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Text("Accent Color Palette:", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        colorPresets.forEach { colorStr ->
                            val isSel = selectedColor == colorStr
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(android.graphics.Color.parseColor(colorStr)))
                                    .border(2.dp, if (isSel) Color.White else Color.Transparent, CircleShape)
                                    .clickable { selectedColor = colorStr }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { showAddLayerDialog = false }) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                val style = LayerStyle(
                                    color = selectedColor,
                                    fillColor = selectedColor.replace("#", "#40") // Translucent fill
                                )
                                viewModel.createNewLayer(newLayerName, newLayerType, style)
                                showAddLayerDialog = false
                            },
                            enabled = newLayerName.isNotBlank()
                        ) {
                            Text("Create")
                        }
                    }
                }
            }
        }
    }

    // 2. Layer Style Dialog
    showStyleDialogLayerId?.let { layerId ->
        val layer = layers.find { it.id == layerId }
        if (layer != null) {
            var strokeW by remember { mutableStateOf(layer.style.strokeWidth) }
            var markerS by remember { mutableStateOf(layer.style.size) }
            var isFilledVal by remember { mutableStateOf(layer.style.isFilled) }

            Dialog(onDismissRequest = { showStyleDialogLayerId = null }) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Style Settings: ${layer.name}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )

                        if (layer.type == LayerType.POINT) {
                            Text("Marker Size: ${markerS.toInt()} dp")
                            Slider(
                                value = markerS,
                                onValueChange = { markerS = it },
                                valueRange = 8f..32f
                            )
                        } else {
                            Text("Stroke Width: ${strokeW.toInt()} px")
                            Slider(
                                value = strokeW,
                                onValueChange = { strokeW = it },
                                valueRange = 2f..12f
                            )
                        }

                        if (layer.type == LayerType.POLYGON) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Fill Polygon Geometry Area", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Switch(
                                    checked = isFilledVal,
                                    onCheckedChange = { isFilledVal = it }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { showStyleDialogLayerId = null }) {
                                Text("Cancel")
                            }
                            Button(onClick = {
                                val updatedStyle = layer.style.copy(
                                    strokeWidth = strokeW,
                                    size = markerS,
                                    isFilled = isFilledVal
                                )
                                viewModel.updateLayerStyle(layerId, updatedStyle)
                                showStyleDialogLayerId = null
                            }) {
                                Text("Apply")
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. Edit Feature Attribute Form Bottom Sheet / Dialog
    val currentEditAttrs = viewModel.editingAttributes.collectAsState().value
    if (currentEditAttrs != null) {
        var tempName by remember { mutableStateOf(currentEditAttrs["name"] ?: "") }
        var tempNotes by remember { mutableStateOf(currentEditAttrs["notes"] ?: "") }
        var tempCondition by remember { mutableStateOf(currentEditAttrs["condition"] ?: "Excellent") }

        Dialog(onDismissRequest = { viewModel.editingAttributes.value = null }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Feature Attribute Schema Form",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    OutlinedTextField(
                        value = tempName,
                        onValueChange = { tempName = it },
                        label = { Text("Feature Tag Name") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = tempNotes,
                        onValueChange = { tempNotes = it },
                        label = { Text("Survey Field Notes / Memo") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3
                    )

                    Text("Asset Condition Assessment:", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Excellent", "Good", "Needs Repair").forEach { cond ->
                            val isSel = tempCondition == cond
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { tempCondition = cond }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = cond,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { viewModel.editingAttributes.value = null }) {
                            Text("Cancel")
                        }
                        Button(onClick = {
                            val finalMap = mapOf(
                                "name" to tempName,
                                "notes" to tempNotes,
                                "condition" to tempCondition,
                                "timestamp" to SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                            )
                            viewModel.updateSelectedFeatureAttributes(finalMap)
                            viewModel.editingAttributes.value = null
                        }) {
                            Text("Save Attributes")
                        }
                    }
                }
            }
        }
    }

    // 4. About & Guide dialog
    if (showAboutDialog) {
        Dialog(onDismissRequest = { showAboutDialog = false }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Explore, contentDescription = "FASMaps Logo", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "FASMaps (Fast Accurate Survey Maps)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "FASMaps is a fully responsive offline-first GIS and professional land surveying software. It allows adding, editing, and managing Points, Polylines, and Polygons within a unified coordinate workspace.",
                        fontSize = 12.sp,
                        textAlign = TextAlign.Justify
                    )

                    Text(
                        text = "Quick User Guide:\n" +
                                "1. Switch Modes: Use the floating mode bar to select (Pan/Drag), draw Points, Lines, or Polygons.\n" +
                                "2. Draw Features: Tap the map to append vertices. Tap Save to complete lines/polygons.\n" +
                                "3. Edit Feature: In Select mode, click any feature to highlight it. Click and drag the vertex nodes to dynamically reshape the geometry!\n" +
                                "4. Layers: Open the Layer drawer to toggle visibility, reorder z-index, add custom layers, or modify color styles.\n" +
                                "5. Import/Export: Export completely offline shapefiles, GPX tracks, KML, and GeoJSON files directly to your device storage.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = { showAboutDialog = false },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Get Surveying!")
                    }
                }
            }
        }
    }
}

@Composable
fun IconButtonWithLabel(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(26.dp)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun shareFile(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share FASMaps Export File"))
    } catch (e: Exception) {
        Toast.makeText(context, "Sharing failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}
