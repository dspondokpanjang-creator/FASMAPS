package com.example

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

object ProjectManager {

    fun exportProject(projectName: String, layers: List<FASLayer>): String {
        val root = JSONObject()
        root.put("projectName", projectName)
        
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        root.put("createdAt", sdf.format(Date()))

        val layersArr = JSONArray()
        for (layer in layers) {
            val layerObj = JSONObject()
            layerObj.put("id", layer.id)
            layerObj.put("name", layer.name)
            layerObj.put("type", layer.type.name)
            layerObj.put("isVisible", layer.isVisible)
            layerObj.put("order", layer.order)
            layerObj.put("style", layer.style.toJson())

            val featuresArr = JSONArray()
            for (feature in layer.features) {
                val fObj = JSONObject()
                fObj.put("id", feature.id)
                fObj.put("layerId", feature.layerId)
                fObj.put("geometryType", feature.geometryType.name)
                fObj.put("createdAt", feature.createdAt)
                fObj.put("updatedAt", feature.updatedAt)
                fObj.put("syncStatus", feature.syncStatus)

                // Coordinates
                val coordsArr = JSONArray()
                for (coord in feature.coordinates) {
                    val cObj = JSONObject()
                    cObj.put("lat", coord.lat)
                    cObj.put("lng", coord.lng)
                    coordsArr.put(cObj)
                }
                fObj.put("coordinates", coordsArr)

                // Attributes
                fObj.put("attributes", feature.attributesToJson())
                featuresArr.put(fObj)
            }
            layerObj.put("features", featuresArr)
            layersArr.put(layerObj)
        }
        root.put("layers", layersArr)

        return root.toString(2)
    }

    fun importProject(jsonStr: String): FASProject? {
        return try {
            val root = JSONObject(jsonStr)
            val projectName = root.optString("projectName", "Untitled Project")
            val createdAt = root.optString("createdAt", "")

            val layersList = mutableListOf<FASLayer>()
            val layersArr = root.optJSONArray("layers")
            if (layersArr != null) {
                for (i in 0 until layersArr.length()) {
                    val lObj = layersArr.getJSONObject(i)
                    val id = lObj.getString("id")
                    val name = lObj.getString("name")
                    val type = try {
                        LayerType.valueOf(lObj.getString("type").uppercase())
                    } catch (e: Exception) {
                        LayerType.POINT
                    }
                    val isVisible = lObj.optBoolean("isVisible", true)
                    val order = lObj.optInt("order", 0)
                    
                    val styleObj = lObj.opt("style")
                    val styleStr = when (styleObj) {
                        is JSONObject -> styleObj.toString()
                        is String -> styleObj
                        else -> "{}"
                    }

                    val featuresList = mutableListOf<FASFeature>()
                    val featuresArr = lObj.optJSONArray("features")
                    if (featuresArr != null) {
                        for (j in 0 until featuresArr.length()) {
                            val fObj = featuresArr.getJSONObject(j)
                            val fId = fObj.getString("id")
                            val fLayerId = fObj.getString("layerId")
                            val fGeomType = try {
                                LayerType.valueOf(fObj.getString("geometryType").uppercase())
                            } catch (e: Exception) {
                                LayerType.POINT
                            }
                            val fCreatedAt = fObj.optLong("createdAt", System.currentTimeMillis())
                            val fUpdatedAt = fObj.optLong("updatedAt", System.currentTimeMillis())
                            val fSyncStatus = fObj.optString("syncStatus", "SYNCED")

                            val coordsList = mutableListOf<FASCoordinate>()
                            val coordsArr = fObj.getJSONArray("coordinates")
                            for (k in 0 until coordsArr.length()) {
                                val cObj = coordsArr.getJSONObject(k)
                                coordsList.add(
                                    FASCoordinate(
                                        lat = cObj.getDouble("lat"),
                                        lng = cObj.getDouble("lng")
                                    )
                                )
                            }

                            val attributesObj = fObj.opt("attributes")
                            val attributesJson = when (attributesObj) {
                                is JSONObject -> attributesObj.toString()
                                is String -> attributesObj
                                else -> "{}"
                            }

                            featuresList.add(
                                FASFeature(
                                    id = fId,
                                    layerId = fLayerId,
                                    geometryType = fGeomType,
                                    coordinates = coordsList,
                                    attributes = FASFeature.jsonToAttributes(attributesJson),
                                    createdAt = fCreatedAt,
                                    updatedAt = fUpdatedAt,
                                    syncStatus = fSyncStatus
                                )
                            )
                        }
                    }

                    layersList.add(
                        FASLayer(
                            id = id,
                            name = name,
                            type = type,
                            features = featuresList,
                            isVisible = isVisible,
                            style = LayerStyle.fromJson(styleStr),
                            order = order
                        )
                    )
                }
            }

            FASProject(
                projectName = projectName,
                createdAt = createdAt,
                layers = layersList
            )
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}
