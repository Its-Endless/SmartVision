package com.smartvision.app.db

import android.content.Context
import androidx.room.*

@Entity(tableName = "faces")
data class FaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    /**
     * Face embedding stored as Base64-encoded binary float array (48×48 = 2304 floats).
     * ~12KB per entry. For 20 people with 3 samples each = ~720KB total in DB.
     */
    val embedding: String,
    val createdAt: Long = System.currentTimeMillis()
) {
    /** Decode Base64 binary → FloatArray */
    fun embeddingFloatArray(): FloatArray {
        return try {
            val bytes = android.util.Base64.decode(embedding, android.util.Base64.NO_WRAP)
            val buf   = java.nio.ByteBuffer.wrap(bytes)
            FloatArray(bytes.size / 4) { buf.float }
        } catch (e: Exception) {
            FloatArray(0)
        }
    }

    companion object {
        /** Encode FloatArray → Base64 binary string */
        fun floatArrayToEmbedding(floats: FloatArray): String {
            val buf = java.nio.ByteBuffer.allocate(floats.size * 4)
            for (f in floats) buf.putFloat(f)
            return android.util.Base64.encodeToString(buf.array(), android.util.Base64.NO_WRAP)
        }
    }
}

@Dao
interface FaceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFace(face: FaceEntity)

    @Query("SELECT * FROM faces")
    suspend fun getAllFaces(): List<FaceEntity>

    @Query("SELECT * FROM faces WHERE name = :name LIMIT 1")
    suspend fun getFaceByName(name: String): FaceEntity?

    @Delete
    suspend fun deleteFace(face: FaceEntity)

    @Query("DELETE FROM faces WHERE name = :name")
    suspend fun deleteFaceByName(name: String)

    @Query("SELECT COUNT(*) FROM faces")
    suspend fun getFaceCount(): Int
}

@Database(entities = [FaceEntity::class], version = 2, exportSchema = false)
abstract class FaceDatabase : RoomDatabase() {
    abstract fun faceDao(): FaceDao

    companion object {
        @Volatile private var INSTANCE: FaceDatabase? = null

        fun getDatabase(context: Context): FaceDatabase =
            INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(context.applicationContext, FaceDatabase::class.java, "face_db")
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
