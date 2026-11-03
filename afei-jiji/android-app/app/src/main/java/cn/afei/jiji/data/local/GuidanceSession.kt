package cn.afei.jiji.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** Bounded discussion state; business records are saved only through RecordService after confirmation. */
@Serializable
@Entity(tableName = "guidance_sessions", indices = [Index("updatedAt")])
data class GuidanceSession(
    @PrimaryKey val id: String,
    val epoch: String,
    val generation: Long,
    val topic: String,
    val goalMessageId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val stage: String = "clarifying",
    val clarificationRounds: Int = 0,
    val summary: String = "",
    val sourcesJson: String = "[]",
    val findingsJson: String = "[]",
    val lastQuestionTurnId: String? = null,
    val revision: Long = 1,
    @ColumnInfo(defaultValue = "'{}'") val briefJson: String = "{}",
)
