package app.postbuddy.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.postbuddy.place.Place
import kotlinx.coroutines.flow.Flow

/**
 * Aufnahmezeit und Ort aus den EXIF-Daten eines Fotos. Eigene Tabelle, weil
 * dafür das Bild nicht neu analysiert werden muss. Bleibt auf dem Gerät.
 */
@Entity(
    tableName = "photo_meta",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PhotoMetaEntity(
    @PrimaryKey @ColumnInfo(name = "photo_id") val photoId: Long,
    /** [app.postbuddy.place.PhotoMetaRepository.VERSION] beim Einlesen. */
    @ColumnInfo(name = "read_version") val readVersion: Int,
    /** Ortszeit der Aufnahme "2026-08-15T18:42" (null = keine EXIF-Zeit). */
    @ColumnInfo(name = "taken_local") val takenLocal: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Ort wie in GeoNames, null = unbekannt. */
    val place: String? = null,
    /** Ländercode, null = kein Ort im Foto. */
    val country: String? = null,
    /** In der Nähe von [place], nicht darin. */
    val near: Boolean = false,
) {
    fun toPlace(): Place? = country?.let { Place(place, it, near) }
}

/** Wie viele Fotos einen Ort enthalten (für die Einstellungen). */
data class PlaceCounts(
    val read: Int,
    @ColumnInfo(name = "with_place") val withPlace: Int,
)

@Dao
interface PhotoMetaDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: List<PhotoMetaEntity>)

    /** Fotos, deren EXIF-Daten noch nicht (oder mit älterer Version) gelesen wurden. */
    @Query(
        "SELECT p.* FROM photos p JOIN photo_analysis a ON a.photo_id = p.id LEFT JOIN photo_meta m ON m.photo_id = p.id " +
            "WHERE p.missing = 0 AND (m.photo_id IS NULL OR m.read_version < :version) LIMIT :limit",
    )
    suspend fun missing(version: Int, limit: Int): List<PhotoEntity>

    @Query("SELECT * FROM photo_meta WHERE photo_id IN (:photoIds)")
    suspend fun forPhotos(photoIds: List<Long>): List<PhotoMetaEntity>

    @Query("SELECT * FROM photo_meta WHERE photo_id = :photoId")
    fun observe(photoId: Long): Flow<PhotoMetaEntity?>

    /** Die Bilder eines Posts in Reihenfolge. */
    @Query(
        "SELECT m.* FROM photo_meta m JOIN post_photos pp ON pp.photo_id = m.photo_id " +
            "WHERE pp.post_id = :postId ORDER BY pp.position",
    )
    fun observeForPost(postId: Long): Flow<List<PhotoMetaEntity>>

    @Query(
        "SELECT COUNT(*) AS read, COUNT(m.country) AS with_place " +
            "FROM photo_meta m JOIN photos p ON p.id = m.photo_id WHERE p.missing = 0",
    )
    fun observeCounts(): Flow<PlaceCounts>
}
