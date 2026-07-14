package com.example

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

object GDALHelper {

    // --- GEOJSON IMPORT / EXPORT ---

    fun exportToGeoJSON(layers: List<FASLayer>): String {
        val featureCollection = JSONObject()
        featureCollection.put("type", "FeatureCollection")

        val featuresArray = JSONArray()
        for (layer in layers) {
            for (feature in layer.features) {
                val featureObj = JSONObject()
                featureObj.put("type", "Feature")
                featureObj.put("id", feature.id)

                // Properties
                val props = JSONObject()
                props.put("layerId", feature.layerId)
                props.put("layerName", layer.name)
                props.put("geometryType", feature.geometryType.name)
                feature.attributes.forEach { (k, v) ->
                    props.put(k, v)
                }
                featureObj.put("properties", props)

                // Geometry
                val geom = JSONObject()
                when (feature.geometryType) {
                    LayerType.POINT -> {
                        geom.put("type", "Point")
                        val coord = feature.coordinates.firstOrNull()
                        val pos = JSONArray()
                        if (coord != null) {
                            pos.put(coord.lng)
                            pos.put(coord.lat)
                        } else {
                            pos.put(0.0)
                            pos.put(0.0)
                        }
                        geom.put("coordinates", pos)
                    }
                    LayerType.LINE -> {
                        geom.put("type", "LineString")
                        val coordsArr = JSONArray()
                        for (c in feature.coordinates) {
                            val pos = JSONArray()
                            pos.put(c.lng)
                            pos.put(c.lat)
                            coordsArr.put(pos)
                        }
                        geom.put("coordinates", coordsArr)
                    }
                    LayerType.POLYGON -> {
                        geom.put("type", "Polygon")
                        val polygonRings = JSONArray()
                        val outerRing = JSONArray()
                        for (c in feature.coordinates) {
                            val pos = JSONArray()
                            pos.put(c.lng)
                            pos.put(c.lat)
                            outerRing.put(pos)
                        }
                        // Ensure closed loop for Polygon in GeoJSON
                        if (feature.coordinates.isNotEmpty() && feature.coordinates.first() != feature.coordinates.last()) {
                            val closedPos = JSONArray()
                            closedPos.put(feature.coordinates.first().lng)
                            closedPos.put(feature.coordinates.first().lat)
                            outerRing.put(closedPos)
                        }
                        polygonRings.put(outerRing)
                        geom.put("coordinates", polygonRings)
                    }
                }
                featureObj.put("geometry", geom)
                featuresArray.put(featureObj)
            }
        }
        featureCollection.put("features", featuresArray)
        return featureCollection.toString(2)
    }

    fun importFromGeoJSON(jsonStr: String, defaultLayerId: String): List<FASFeature> {
        val featuresList = mutableListOf<FASFeature>()
        try {
            val root = JSONObject(jsonStr)
            val featuresArr = root.optJSONArray("features") ?: return emptyList()
            for (i in 0 until featuresArr.length()) {
                val fObj = featuresArr.getJSONObject(i)
                val id = fObj.optString("id", UUID.randomUUID().toString())
                val geom = fObj.optJSONObject("geometry") ?: continue
                val props = fObj.optJSONObject("properties")
                
                val typeStr = geom.optString("type")
                val layerType = when (typeStr.lowercase()) {
                    "point" -> LayerType.POINT
                    "linestring", "polyline" -> LayerType.LINE
                    "polygon" -> LayerType.POLYGON
                    else -> continue
                }

                val coordsList = mutableListOf<FASCoordinate>()
                when (layerType) {
                    LayerType.POINT -> {
                        val c = geom.optJSONArray("coordinates")
                        if (c != null && c.length() >= 2) {
                            coordsList.add(FASCoordinate(c.getDouble(1), c.getDouble(0)))
                        }
                    }
                    LayerType.LINE -> {
                        val cArr = geom.optJSONArray("coordinates")
                        if (cArr != null) {
                            for (j in 0 until cArr.length()) {
                                val c = cArr.getJSONArray(j)
                                coordsList.add(FASCoordinate(c.getDouble(1), c.getDouble(0)))
                            }
                        }
                    }
                    LayerType.POLYGON -> {
                        val rings = geom.optJSONArray("coordinates")
                        if (rings != null && rings.length() > 0) {
                            val outerRing = rings.getJSONArray(0)
                            for (j in 0 until outerRing.length()) {
                                val c = outerRing.getJSONArray(j)
                                coordsList.add(FASCoordinate(c.getDouble(1), c.getDouble(0)))
                            }
                        }
                    }
                }

                // Extract properties
                val attributes = mutableMapOf<String, String>()
                props?.keys()?.forEach { key ->
                    attributes[key] = props.opt(key)?.toString() ?: ""
                }

                val realLayerId = props?.optString("layerId", defaultLayerId) ?: defaultLayerId

                featuresList.add(
                    FASFeature(
                        id = id,
                        layerId = realLayerId,
                        geometryType = layerType,
                        coordinates = coordsList,
                        attributes = attributes
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return featuresList
    }

    // --- KML IMPORT / EXPORT ---

    fun exportToKML(projectName: String, layers: List<FASLayer>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n")
        sb.append("  <Document>\n")
        sb.append("    <name>${projectName}</name>\n")

        for (layer in layers) {
            sb.append("    <Folder>\n")
            sb.append("      <name>${layer.name}</name>\n")
            for (feature in layer.features) {
                sb.append("      <Placemark>\n")
                sb.append("        <name>${feature.attributes["name"] ?: ("Feature " + feature.id.take(4))}</name>\n")
                
                // Description from attributes
                sb.append("        <description><![CDATA[\n")
                feature.attributes.forEach { (k, v) ->
                    sb.append("          <b>$k:</b> $v<br/>\n")
                }
                sb.append("        ]]></description>\n")

                // Geometry
                when (feature.geometryType) {
                    LayerType.POINT -> {
                        val coord = feature.coordinates.firstOrNull()
                        if (coord != null) {
                            sb.append("        <Point>\n")
                            sb.append("          <coordinates>${coord.lng},${coord.lat},0</coordinates>\n")
                            sb.append("        </Point>\n")
                        }
                    }
                    LayerType.LINE -> {
                        sb.append("        <LineString>\n")
                        sb.append("          <coordinates>\n")
                        for (coord in feature.coordinates) {
                            sb.append("            ${coord.lng},${coord.lat},0\n")
                        }
                        sb.append("          </coordinates>\n")
                        sb.append("        </LineString>\n")
                    }
                    LayerType.POLYGON -> {
                        sb.append("        <Polygon>\n")
                        sb.append("          <outerBoundaryIs>\n")
                        sb.append("            <LinearRing>\n")
                        sb.append("              <coordinates>\n")
                        for (coord in feature.coordinates) {
                            sb.append("                ${coord.lng},${coord.lat},0\n")
                        }
                        // Ensure closed
                        if (feature.coordinates.isNotEmpty() && feature.coordinates.first() != feature.coordinates.last()) {
                            val first = feature.coordinates.first()
                            sb.append("                ${first.lng},${first.lat},0\n")
                        }
                        sb.append("              </coordinates>\n")
                        sb.append("            </LinearRing>\n")
                        sb.append("          </outerBoundaryIs>\n")
                        sb.append("        </Polygon>\n")
                    }
                }
                sb.append("      </Placemark>\n")
            }
            sb.append("    </Folder>\n")
        }

        sb.append("  </Document>\n")
        sb.append("</kml>")
        return sb.toString()
    }

    fun importFromKML(kmlStr: String, defaultLayerId: String): List<FASFeature> {
        val features = mutableListOf<FASFeature>()
        try {
            // Use regex/simple tag extraction for ultra-robust, namespace-safe offline XML parsing
            val placemarkRegex = Regex("<Placemark>(.*?)</Placemark>", RegexOption.DOT_MATCHES_ALL)
            val nameRegex = Regex("<name>(.*?)</name>")
            val pointRegex = Regex("<Point>.*?</Point>", RegexOption.DOT_MATCHES_ALL)
            val lineRegex = Regex("<LineString>.*?</LineString>", RegexOption.DOT_MATCHES_ALL)
            val polyRegex = Regex("<Polygon>.*?</Polygon>", RegexOption.DOT_MATCHES_ALL)
            val coordsRegex = Regex("<coordinates>(.*?)</coordinates>", RegexOption.DOT_MATCHES_ALL)

            placemarkRegex.findAll(kmlStr).forEach { match ->
                val content = match.groupValues[1]
                val name = nameRegex.find(content)?.groupValues?.get(1) ?: "KML Feature"

                var geomType: LayerType? = null
                var coordsString = ""

                if (pointRegex.containsMatchIn(content)) {
                    geomType = LayerType.POINT
                    coordsString = coordsRegex.find(content)?.groupValues?.get(1) ?: ""
                } else if (lineRegex.containsMatchIn(content)) {
                    geomType = LayerType.LINE
                    coordsString = coordsRegex.find(content)?.groupValues?.get(1) ?: ""
                } else if (polyRegex.containsMatchIn(content)) {
                    geomType = LayerType.POLYGON
                    coordsString = coordsRegex.find(content)?.groupValues?.get(1) ?: ""
                }

                if (geomType != null && coordsString.isNotBlank()) {
                    val coords = mutableListOf<FASCoordinate>()
                    coordsString.trim().split(Regex("\\s+")).forEach { token ->
                        val parts = token.split(",")
                        if (parts.size >= 2) {
                            val lng = parts[0].toDoubleOrNull()
                            val lat = parts[1].toDoubleOrNull()
                            if (lat != null && lng != null) {
                                coords.add(FASCoordinate(lat, lng))
                            }
                        }
                    }

                    if (coords.isNotEmpty()) {
                        features.add(
                            FASFeature(
                                id = UUID.randomUUID().toString(),
                                layerId = defaultLayerId,
                                geometryType = geomType,
                                coordinates = coords,
                                attributes = mapOf("name" to name)
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return features
    }

    // --- GPX IMPORT / EXPORT ---

    fun exportToGPX(projectName: String, layers: List<FASLayer>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"FASMaps\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <metadata>\n")
        sb.append("    <name>${projectName}</name>\n")
        sb.append("  </metadata>\n")

        for (layer in layers) {
            for (feature in layer.features) {
                val name = feature.attributes["name"] ?: "Survey"
                when (feature.geometryType) {
                    LayerType.POINT -> {
                        val c = feature.coordinates.firstOrNull()
                        if (c != null) {
                            sb.append("  <wpt lat=\"${c.lat}\" lon=\"${c.lng}\">\n")
                            sb.append("    <name>${name}</name>\n")
                            sb.append("    <desc>Layer: ${layer.name}</desc>\n")
                            sb.append("  </wpt>\n")
                        }
                    }
                    LayerType.LINE, LayerType.POLYGON -> {
                        sb.append("  <trk>\n")
                        sb.append("    <name>${name} (${layer.name})</name>\n")
                        sb.append("    <trkseg>\n")
                        for (c in feature.coordinates) {
                            sb.append("      <trkpt lat=\"${c.lat}\" lon=\"${c.lng}\" />\n")
                        }
                        sb.append("    </trkseg>\n")
                        sb.append("  </trk>\n")
                    }
                }
            }
        }
        sb.append("</gpx>")
        return sb.toString()
    }

    fun importFromGPX(gpxStr: String, defaultLayerId: String): List<FASFeature> {
        val features = mutableListOf<FASFeature>()
        try {
            // Simple robust regex parsing for offline GPX waypoints & track points
            val wptRegex = Regex("<wpt lat=\"([^\"]+)\" lon=\"([^\"]+)\">.*?</wpt>", RegexOption.DOT_MATCHES_ALL)
            val trkRegex = Regex("<trk>.*?</trk>", RegexOption.DOT_MATCHES_ALL)
            val trkptRegex = Regex("<trkpt lat=\"([^\"]+)\" lon=\"([^\"]+)\"")

            // 1. Waypoints -> Points
            wptRegex.findAll(gpxStr).forEach { match ->
                val lat = match.groupValues[1].toDoubleOrNull()
                val lng = match.groupValues[2].toDoubleOrNull()
                val content = match.value
                val name = Regex("<name>(.*?)</name>").find(content)?.groupValues?.get(1) ?: "Waypoint"
                if (lat != null && lng != null) {
                    features.add(
                        FASFeature(
                            id = UUID.randomUUID().toString(),
                            layerId = defaultLayerId,
                            geometryType = LayerType.POINT,
                            coordinates = listOf(FASCoordinate(lat, lng)),
                            attributes = mapOf("name" to name)
                        )
                    )
                }
            }

            // 2. Tracks -> Lines
            trkRegex.findAll(gpxStr).forEach { match ->
                val content = match.value
                val name = Regex("<name>(.*?)</name>").find(content)?.groupValues?.get(1) ?: "Track"
                val coords = mutableListOf<FASCoordinate>()
                trkptRegex.findAll(content).forEach { trkpt ->
                    val lat = trkpt.groupValues[1].toDoubleOrNull()
                    val lng = trkpt.groupValues[2].toDoubleOrNull()
                    if (lat != null && lng != null) {
                        coords.add(FASCoordinate(lat, lng))
                    }
                }
                if (coords.isNotEmpty()) {
                    features.add(
                        FASFeature(
                            id = UUID.randomUUID().toString(),
                            layerId = defaultLayerId,
                            geometryType = LayerType.LINE,
                            coordinates = coords,
                            attributes = mapOf("name" to name)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return features
    }

    // --- CSV IMPORT / EXPORT ---

    fun exportToCSV(layers: List<FASLayer>): String {
        val sb = StringBuilder()
        sb.append("id,layer_name,type,latitude,longitude,attributes_json\n")
        for (layer in layers) {
            for (feature in layer.features) {
                val coordsStr = feature.coordinates.joinToString(";") { "${it.lat}:${it.lng}" }
                // For simplicity, output first lat/lng in flat columns, and full list in attributes if multi-point
                val firstCoord = feature.coordinates.firstOrNull()
                val lat = firstCoord?.lat ?: 0.0
                val lng = firstCoord?.lng ?: 0.0
                val safeAttr = feature.attributesToJson().replace("\"", "\"\"")
                sb.append("${feature.id},${layer.name},${feature.geometryType.name},$lat,$lng,\"$safeAttr\"\n")
            }
        }
        return sb.toString()
    }

    fun importFromCSV(csvStr: String, defaultLayerId: String): List<FASFeature> {
        val features = mutableListOf<FASFeature>()
        try {
            val lines = csvStr.lines()
            if (lines.size <= 1) return emptyList()
            
            // Expected headers: id, layer_name, type, latitude, longitude, attributes_json
            val headers = lines[0].split(",")
            val latIdx = headers.indexOfFirst { it.trim().lowercase().contains("lat") }
            val lngIdx = headers.indexOfFirst { it.trim().lowercase().contains("lon") || it.trim().lowercase().contains("lng") }
            val typeIdx = headers.indexOfFirst { it.trim().lowercase() == "type" }
            val attrIdx = headers.indexOfFirst { it.trim().lowercase().contains("attr") }

            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isBlank()) continue
                // Simple parser that respects quotes
                val tokens = mutableListOf<String>()
                var inQuotes = false
                val currentToken = StringBuilder()
                for (ch in line) {
                    if (ch == '\"') {
                        inQuotes = !inQuotes
                    } else if (ch == ',' && !inQuotes) {
                        tokens.add(currentToken.toString().trim())
                        currentToken.setLength(0)
                    } else {
                        currentToken.append(ch)
                    }
                }
                tokens.add(currentToken.toString().trim())

                val lat = if (latIdx >= 0 && latIdx < tokens.size) tokens[latIdx].toDoubleOrNull() else null
                val lng = if (lngIdx >= 0 && lngIdx < tokens.size) tokens[lngIdx].toDoubleOrNull() else null
                val typeStr = if (typeIdx >= 0 && typeIdx < tokens.size) tokens[typeIdx] else "POINT"
                val geomType = when (typeStr.uppercase()) {
                    "LINE", "POLYLINE" -> LayerType.LINE
                    "POLYGON" -> LayerType.POLYGON
                    else -> LayerType.POINT
                }

                if (lat != null && lng != null) {
                    val attributes = if (attrIdx >= 0 && attrIdx < tokens.size) {
                        FASFeature.jsonToAttributes(tokens[attrIdx].replace("\"\"", "\""))
                    } else {
                        emptyMap()
                    }

                    features.add(
                        FASFeature(
                            id = UUID.randomUUID().toString(),
                            layerId = defaultLayerId,
                            geometryType = geomType,
                            coordinates = listOf(FASCoordinate(lat, lng)),
                            attributes = attributes
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return features
    }

    // --- ESRI SHAPEFILE BINARY (.SHP & .SHX) EXPORT & IMPORT ---

    fun exportToShapefile(layer: FASLayer, outputDir: File, baseName: String): Boolean {
        try {
            if (layer.features.isEmpty()) return false
            val shpFile = File(outputDir, "$baseName.shp")
            val shxFile = File(outputDir, "$baseName.shx")

            val typeCode = when (layer.type) {
                LayerType.POINT -> 1
                LayerType.LINE -> 3
                LayerType.POLYGON -> 5
            }

            // Calculate bounding box
            var minX = Double.MAX_VALUE
            var minY = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE
            var maxY = -Double.MAX_VALUE

            for (feature in layer.features) {
                for (coord in feature.coordinates) {
                    if (coord.lng < minX) minX = coord.lng
                    if (coord.lng > maxX) maxX = coord.lng
                    if (coord.lat < minY) minY = coord.lat
                    if (coord.lat > maxY) maxY = coord.lat
                }
            }
            if (minX == Double.MAX_VALUE) {
                minX = 0.0; minY = 0.0; maxX = 0.0; maxY = 0.0
            }

            // Write Records into a byte array first to know the total length
            val recordBytes = mutableListOf<Byte>()
            val indexRecords = mutableListOf<Pair<Int, Int>>() // Pair of (Offset, Length) in 16-bit words

            var currentOffset = 100 // Main header is 100 bytes (50 words)

            for ((index, feature) in layer.features.withIndex()) {
                val recordNum = index + 1
                val rBuffer: ByteBuffer

                if (layer.type == LayerType.POINT) {
                    val contentLen = 20 // 4 bytes ShapeType + 16 bytes (X, Y)
                    val totalLen = 8 + contentLen // 8 bytes Record Header + 20 bytes Content
                    rBuffer = ByteBuffer.allocate(totalLen)
                    rBuffer.order(ByteOrder.BIG_ENDIAN)
                    rBuffer.putInt(recordNum) // Record Number
                    rBuffer.putInt(contentLen / 2) // Content Length in 16-bit words

                    rBuffer.order(ByteOrder.LITTLE_ENDIAN)
                    rBuffer.putInt(1) // Shape Type Point = 1
                    val firstCoord = feature.coordinates.firstOrNull()
                    rBuffer.putDouble(firstCoord?.lng ?: 0.0)
                    rBuffer.putDouble(firstCoord?.lat ?: 0.0)
                } else {
                    // Polyline or Polygon
                    val numParts = 1
                    val numPoints = feature.coordinates.size
                    val contentLen = 44 + (4 * numParts) + (16 * numPoints)
                    val totalLen = 8 + contentLen
                    rBuffer = ByteBuffer.allocate(totalLen)
                    rBuffer.order(ByteOrder.BIG_ENDIAN)
                    rBuffer.putInt(recordNum)
                    rBuffer.putInt(contentLen / 2)

                    rBuffer.order(ByteOrder.LITTLE_ENDIAN)
                    rBuffer.putInt(typeCode) // Shape type Polyline(3) or Polygon(5)
                    
                    // Feature bounding box
                    var fMinX = Double.MAX_VALUE; var fMinY = Double.MAX_VALUE
                    var fMaxX = -Double.MAX_VALUE; var fMaxY = -Double.MAX_VALUE
                    for (c in feature.coordinates) {
                        if (c.lng < fMinX) fMinX = c.lng
                        if (c.lng > fMaxX) fMaxX = c.lng
                        if (c.lat < fMinY) fMinY = c.lat
                        if (c.lat > fMaxY) fMaxY = c.lat
                    }
                    if (fMinX == Double.MAX_VALUE) {
                        fMinX = 0.0; fMinY = 0.0; fMaxX = 0.0; fMaxY = 0.0
                    }
                    rBuffer.putDouble(fMinX)
                    rBuffer.putDouble(fMinY)
                    rBuffer.putDouble(fMaxX)
                    rBuffer.putDouble(fMaxY)

                    rBuffer.putInt(numParts)
                    rBuffer.putInt(numPoints)
                    rBuffer.putInt(0) // Part index start = 0
                    
                    for (c in feature.coordinates) {
                        rBuffer.putDouble(c.lng)
                        rBuffer.putDouble(c.lat)
                    }
                }

                val bArray = rBuffer.array()
                recordBytes.addAll(bArray.toList())

                // Record index: offset in 16-bit words, length of content in 16-bit words
                indexRecords.add(Pair(currentOffset / 2, (rBuffer.limit() - 8) / 2))
                currentOffset += rBuffer.limit()
            }

            // Write Main SHP File
            val shpBuffer = ByteBuffer.allocate(100)
            shpBuffer.order(ByteOrder.BIG_ENDIAN)
            shpBuffer.putInt(9994) // File Code
            shpBuffer.putInt(0); shpBuffer.putInt(0); shpBuffer.putInt(0); shpBuffer.putInt(0); shpBuffer.putInt(0)
            shpBuffer.putInt(currentOffset / 2) // File Length in 16-bit words

            shpBuffer.order(ByteOrder.LITTLE_ENDIAN)
            shpBuffer.putInt(1000) // Version
            shpBuffer.putInt(typeCode) // Shape Type
            shpBuffer.putDouble(minX)
            shpBuffer.putDouble(minY)
            shpBuffer.putDouble(maxX)
            shpBuffer.putDouble(maxY)
            shpBuffer.putDouble(0.0) // Zmin
            shpBuffer.putDouble(0.0) // Zmax
            shpBuffer.putDouble(0.0) // Mmin
            shpBuffer.putDouble(0.0) // Mmax

            FileOutputStream(shpFile).use { fos ->
                fos.write(shpBuffer.array())
                fos.write(recordBytes.toByteArray())
            }

            // Write Index SHX File
            val shxLen = 100 + (indexRecords.size * 8)
            val shxBuffer = ByteBuffer.allocate(100)
            shxBuffer.order(ByteOrder.BIG_ENDIAN)
            shxBuffer.putInt(9994)
            shxBuffer.putInt(0); shxBuffer.putInt(0); shxBuffer.putInt(0); shxBuffer.putInt(0); shxBuffer.putInt(0)
            shxBuffer.putInt(shxLen / 2)

            shxBuffer.order(ByteOrder.LITTLE_ENDIAN)
            shxBuffer.putInt(1000)
            shxBuffer.putInt(typeCode)
            shxBuffer.putDouble(minX)
            shxBuffer.putDouble(minY)
            shxBuffer.putDouble(maxX)
            shxBuffer.putDouble(maxY)
            shxBuffer.putDouble(0.0); shxBuffer.putDouble(0.0); shxBuffer.putDouble(0.0); shxBuffer.putDouble(0.0)

            val indexBytes = ByteBuffer.allocate(indexRecords.size * 8)
            indexBytes.order(ByteOrder.BIG_ENDIAN)
            for (idx in indexRecords) {
                indexBytes.putInt(idx.first) // Offset
                indexBytes.putInt(idx.second) // Content Length
            }

            FileOutputStream(shxFile).use { fos ->
                fos.write(shxBuffer.array())
                fos.write(indexBytes.array())
            }

            // Write Proj Projection File (.prj) representing WGS 84
            val prjFile = File(outputDir, "$baseName.prj")
            prjFile.writeText("GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]],PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]")

            return true
        } catch (e: Exception) {
            e.printStackTrace()
            return false
        }
    }

    fun importFromShapefile(shpFile: File, defaultLayerId: String): List<FASFeature> {
        val features = mutableListOf<FASFeature>()
        try {
            if (!shpFile.exists()) return emptyList()
            val fileBytes = FileInputStream(shpFile).use { it.readBytes() }
            if (fileBytes.size < 100) return emptyList()

            val mainBuffer = ByteBuffer.wrap(fileBytes)
            mainBuffer.order(ByteOrder.BIG_ENDIAN)
            val fileCode = mainBuffer.getInt(0)
            if (fileCode != 9994) return emptyList() // Not a valid shapefile

            mainBuffer.order(ByteOrder.LITTLE_ENDIAN)
            val shapeType = mainBuffer.getInt(32) // 1 = Point, 3 = Polyline, 5 = Polygon
            val geomType = when (shapeType) {
                1 -> LayerType.POINT
                3 -> LayerType.LINE
                5 -> LayerType.POLYGON
                else -> return emptyList() // Unsupported shape type
            }

            var offset = 100
            val fileLengthBytes = fileBytes.size

            while (offset < fileLengthBytes) {
                if (offset + 8 > fileLengthBytes) break
                val recordBuffer = ByteBuffer.wrap(fileBytes, offset, fileLengthBytes - offset)
                recordBuffer.order(ByteOrder.BIG_ENDIAN)
                val recordNum = recordBuffer.getInt(0)
                val contentLengthWords = recordBuffer.getInt(4)
                val contentLengthBytes = contentLengthWords * 2

                if (offset + 8 + contentLengthBytes > fileLengthBytes) break

                recordBuffer.order(ByteOrder.LITTLE_ENDIAN)
                val recShapeType = recordBuffer.getInt(8)
                if (recShapeType == shapeType) {
                    val coords = mutableListOf<FASCoordinate>()

                    if (shapeType == 1) {
                        // Point
                        val x = recordBuffer.getDouble(12)
                        val y = recordBuffer.getDouble(20)
                        coords.add(FASCoordinate(y, x))
                    } else {
                        // Polyline / Polygon
                        val numParts = recordBuffer.getInt(44)
                        val numPoints = recordBuffer.getInt(48)
                        val partsOffset = 52
                        val pointsOffset = partsOffset + (numParts * 4)

                        for (p in 0 until numPoints) {
                            val x = recordBuffer.getDouble(pointsOffset + (p * 16))
                            val y = recordBuffer.getDouble(pointsOffset + (p * 16) + 8)
                            coords.add(FASCoordinate(y, x))
                        }
                    }

                    if (coords.isNotEmpty()) {
                        features.add(
                            FASFeature(
                                id = UUID.randomUUID().toString(),
                                layerId = defaultLayerId,
                                geometryType = geomType,
                                coordinates = coords,
                                attributes = mapOf("name" to "SHP Rec $recordNum")
                            )
                        )
                    }
                }
                offset += 8 + contentLengthBytes
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return features
    }
}
