package com.example

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@Entity(tableName = "layers")
data class FASLayerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String, // POINT, LINE, POLYGON
    val style: String, // JSON
    val isVisible: Int, // 1 for true, 0 for false
    val zOrder: Int
) {
    fun toDomain(features: List<FASFeature> = emptyList()): FASLayer {
        return FASLayer(
            id = id,
            name = name,
            type = LayerType.valueOf(type),
            features = features,
            isVisible = isVisible == 1,
            style = LayerStyle.fromJson(style),
            order = zOrder
        )
    }

    companion object {
        fun fromDomain(layer: FASLayer): FASLayerEntity {
            return FASLayerEntity(
                id = layer.id,
                name = layer.name,
                type = layer.type.name,
                style = layer.style.toJson(),
                isVisible = if (layer.isVisible) 1 else 0,
                zOrder = layer.order
            )
        }
    }
}

@Entity(tableName = "features")
data class FASFeatureEntity(
    @PrimaryKey val id: String,
    val layerId: String,
    val geometryType: String,
    val coordinatesStr: String, // format: "lat,lng;lat,lng;..."
    val attributesJson: String,
    val createdAt: Long,
    val updatedAt: Long,
    val syncStatus: String
) {
    fun toDomain(): FASFeature {
        val coords = coordinatesStr.split(";").mapNotNull { FASCoordinate.fromString(it) }
        return FASFeature(
            id = id,
            layerId = layerId,
            geometryType = LayerType.valueOf(geometryType),
            coordinates = coords,
            attributes = FASFeature.jsonToAttributes(attributesJson),
            createdAt = createdAt,
            updatedAt = updatedAt,
            syncStatus = syncStatus
        )
    }

    companion object {
        fun fromDomain(feature: FASFeature): FASFeatureEntity {
            val coordsStr = feature.coordinates.joinToString(";") { it.toString() }
            return FASFeatureEntity(
                id = feature.id,
                layerId = feature.layerId,
                geometryType = feature.geometryType.name,
                coordinatesStr = coordsStr,
                attributesJson = feature.attributesToJson(),
                createdAt = feature.createdAt,
                updatedAt = feature.updatedAt,
                syncStatus = feature.syncStatus
            )
        }
    }
}

@Dao
interface FASDao {
    // Layers
    @Query("SELECT * FROM layers ORDER BY zOrder ASC")
    fun getAllLayers(): Flow<List<FASLayerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLayer(layer: FASLayerEntity)

    @Update
    suspend fun updateLayer(layer: FASLayerEntity)

    @Query("DELETE FROM layers WHERE id = :layerId")
    suspend fun deleteLayer(layerId: String)

    @Query("DELETE FROM layers")
    suspend fun deleteAllLayers()

    // Features
    @Query("SELECT * FROM features WHERE layerId = :layerId")
    fun getFeaturesForLayer(layerId: String): Flow<List<FASFeatureEntity>>

    @Query("SELECT * FROM features")
    fun getAllFeatures(): Flow<List<FASFeatureEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFeature(feature: FASFeatureEntity)

    @Query("DELETE FROM features WHERE id = :featureId")
    suspend fun deleteFeature(featureId: String)

    @Query("DELETE FROM features WHERE layerId = :layerId")
    suspend fun deleteFeaturesForLayer(layerId: String)

    @Query("DELETE FROM features")
    suspend fun deleteAllFeatures()
}

@Database(entities = [FASLayerEntity::class, FASFeatureEntity::class], version = 1, exportSchema = false)
abstract class FASDatabase : RoomDatabase() {
    abstract fun fasDao(): FASDao

    companion object {
        @Volatile
        private var INSTANCE: FASDatabase? = null

        fun getDatabase(context: Context): FASDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    FASDatabase::class.java,
                    "fasmaps_database"
                ).fallbackToDestructiveMigration().build()
                INSTANCE = instance
                instance
            }
        }
    }
}

class FASRepository(private val fasDao: FASDao) {
    
    // Get full layers with features reactively
    val layersWithFeatures: Flow<List<FASLayer>> = fasDao.getAllLayers().combine(fasDao.getAllFeatures()) { layerEntities, featureEntities ->
        val featureGrouped = featureEntities.map { it.toDomain() }.groupBy { it.layerId }
        layerEntities.map { layerEntity ->
            val features = featureGrouped[layerEntity.id] ?: emptyList()
            layerEntity.toDomain(features)
        }
    }

    suspend fun insertLayer(layer: FASLayer) {
        fasDao.insertLayer(FASLayerEntity.fromDomain(layer))
        // Insert features
        layer.features.forEach { feature ->
            fasDao.insertFeature(FASFeatureEntity.fromDomain(feature))
        }
    }

    suspend fun updateLayerVisibility(layerId: String, isVisible: Boolean, order: Int, name: String, type: LayerType, style: LayerStyle) {
        val entity = FASLayerEntity(
            id = layerId,
            name = name,
            type = type.name,
            style = style.toJson(),
            isVisible = if (isVisible) 1 else 0,
            zOrder = order
        )
        fasDao.insertLayer(entity)
    }

    suspend fun deleteLayer(layerId: String) {
        fasDao.deleteLayer(layerId)
        fasDao.deleteFeaturesForLayer(layerId)
    }

    suspend fun insertFeature(feature: FASFeature) {
        fasDao.insertFeature(FASFeatureEntity.fromDomain(feature))
    }

    suspend fun deleteFeature(featureId: String) {
        fasDao.deleteFeature(featureId)
    }

    suspend fun clearAll() {
        fasDao.deleteAllLayers()
        fasDao.deleteAllFeatures()
    }
}
