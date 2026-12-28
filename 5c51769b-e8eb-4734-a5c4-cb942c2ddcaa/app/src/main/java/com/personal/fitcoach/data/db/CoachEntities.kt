package com.personal.fitcoach.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One chat message. [role] is "user" or "model". [isError] marks a local error note. */
@Entity(tableName = "coach_message")
data class CoachMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val text: String,
    val isError: Boolean = false,
    val createdAtMs: Long
)

/**
 * The full Gemini `contents` array of the saved chat (one row, id = 1), as JSON.
 * It holds the model parts unchanged, thought signatures included, so the next turn
 * continues the same conversation.
 */
@Entity(tableName = "coach_state")
data class CoachStateEntity(
    @PrimaryKey val id: Int = 1,
    val contentsJson: String
)

@Dao
interface CoachDao {
    @Query("SELECT * FROM coach_message ORDER BY id")
    fun observeMessages(): Flow<List<CoachMessageEntity>>

    @Insert
    suspend fun insertMessage(message: CoachMessageEntity): Long

    @Query("DELETE FROM coach_message")
    suspend fun clearMessages()

    @Query("SELECT * FROM coach_state WHERE id = 1")
    suspend fun state(): CoachStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(state: CoachStateEntity)

    @Query("DELETE FROM coach_state")
    suspend fun clearState()
}
