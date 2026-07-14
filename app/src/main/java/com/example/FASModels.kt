package com.example

import org.json.JSONObject

enum class LayerType {
    POINT,
    LINE,
    POLYGON
}

data class FASCoordinate(
    val lat: Double,
    val lng: Double
) {
    override fun toString(): String {
        return "$lat,$lng"
    }

    companion object {
        fun fromString(str: String): FASCoordinate? {
            val parts = str.split(",")
            if (parts.size >= 2) {
                val lat = parts[0].toDoubleOrNull()
                val lng = parts[1].toDoubleOrNull()
                if (lat != null && lng != null) {
                    return FASCoordinate(lat, lng)
                }
            }
            return null
        }
    }
}

data class LayerStyle(
    val color: String = "#3F51B5", // Hex string
    val strokeWidth: Float = 3f,
    val opacity: Float = 1.0f,
    val size: Float = 10f, // For Points
    val isFilled: Boolean = true,
    val fillColor: String = "#803F51B5" // Translucent fill
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("color", color)
        obj.put("strokeWidth", strokeWidth.toDouble())
        obj.put("opacity", opacity.toDouble())
        obj.put("size", size.toDouble())
        obj.put("isFilled", isFilled)
        obj.put("fillColor", fillColor)
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String): LayerStyle {
            return try {
                val obj = JSONObject(json)
                LayerStyle(
                    color = obj.optString("color", "#3F51B5"),
                    strokeWidth = obj.optDouble("strokeWidth", 3.0).toFloat(),
                    opacity = obj.optDouble("opacity", 1.0).toFloat(),
                    size = obj.optDouble("size", 10.0).toFloat(),
                    isFilled = obj.optBoolean("isFilled", true),
                    fillColor = obj.optString("fillColor", "#803F51B5")
                )
            } catch (e: Exception) {
                LayerStyle()
            }
        }
    }
}

data class FASFeature(
    val id: String,
    val layerId: String,
    val geometryType: LayerType,
    val coordinates: List<FASCoordinate>,
    val attributes: Map<String, String> = emptyMap(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncStatus: String = "SYNCED" // SYNCED, PENDING, FAILED
) {
    fun attributesToJson(): String {
        val obj = JSONObject()
        attributes.forEach { (key, value) ->
            obj.put(key, value)
        }
        return obj.toString()
    }

    companion object {
        fun jsonToAttributes(json: String): Map<String, String> {
            val map = mutableMapOf<String, String>()
            try {
                val obj = JSONObject(json)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = obj.optString(key, "")
                }
            } catch (e: Exception) {
                // Ignore
            }
            return map
        }
    }
}

data class FASLayer(
    val id: String,
    val name: String,
    val type: LayerType,
    val features: List<FASFeature> = emptyList(),
    val isVisible: Boolean = true,
    val style: LayerStyle = LayerStyle(),
    val sourcePath: String? = null,
    val order: Int = 0
)

data class FASProject(
    val projectName: String,
    val createdAt: String,
    val layers: List<FASLayer> = emptyList()
)
