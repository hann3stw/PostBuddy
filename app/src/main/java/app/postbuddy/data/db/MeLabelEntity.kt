package app.postbuddy.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Deine Korrektur am Foto: "Das bin ich" oder "Das bin ich nicht". Die App
 * lernt daraus für ähnliche Gesichter (siehe FaceIdentity.recognize).
 *
 * Das Embedding wird mitgespeichert, weil eine Neu-Analyse die Gesichter eines
 * Fotos ersetzt. Wird ein Ereignis entfernt, bleibt das Beispiel zum Lernen erhalten.
 */
@Entity(
    tableName = "me_labels",
    foreignKeys = [
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["id"],
            childColumns = ["photo_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("photo_id")],
)
data class MeLabelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "photo_id") val photoId: Long?,
    /** null = "Ich bin drauf", ohne erkennbares Gesicht (z. B. von hinten). */
    val embedding: ByteArray?,
    @ColumnInfo(name = "is_me") val isMe: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
