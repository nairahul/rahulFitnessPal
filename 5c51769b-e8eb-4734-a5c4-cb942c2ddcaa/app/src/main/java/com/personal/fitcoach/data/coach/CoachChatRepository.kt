package com.personal.fitcoach.data.coach

import androidx.room.withTransaction
import com.personal.fitcoach.data.db.AppDatabase
import com.personal.fitcoach.data.db.CoachMessageEntity
import com.personal.fitcoach.data.db.CoachStateEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import javax.inject.Inject
import javax.inject.Singleton

enum class CoachChatRole { USER, MODEL }

data class CoachChatMessage(
    val id: Long,
    val role: CoachChatRole,
    val text: String,
    val isError: Boolean
)

/** Saves the chat messages and the Gemini `contents` history of the coach. */
@Singleton
class CoachChatRepository @Inject constructor(
    private val database: AppDatabase
) {
    private val dao = database.coachDao()

    fun observeMessages(): Flow<List<CoachChatMessage>> = dao.observeMessages().map { rows ->
        rows.map { row ->
            CoachChatMessage(
                id = row.id,
                role = if (row.role == ROLE_USER) CoachChatRole.USER else CoachChatRole.MODEL,
                text = row.text,
                isError = row.isError
            )
        }
    }

    suspend fun append(role: CoachChatRole, text: String, isError: Boolean = false) {
        dao.insertMessage(
            CoachMessageEntity(
                role = if (role == CoachChatRole.USER) ROLE_USER else ROLE_MODEL,
                text = text,
                isError = isError,
                createdAtMs = System.currentTimeMillis()
            )
        )
    }

    /** The saved Gemini `contents` array, or an empty array before the first question. */
    suspend fun contents(): JsonArray {
        val json = dao.state()?.contentsJson ?: return JsonArray(emptyList())
        return try {
            Json.parseToJsonElement(json) as? JsonArray ?: JsonArray(emptyList())
        } catch (_: Throwable) {
            JsonArray(emptyList())
        }
    }

    suspend fun saveContents(contents: JsonArray) {
        dao.upsertState(CoachStateEntity(id = 1, contentsJson = contents.toString()))
    }

    /** Removes the messages and the model history. */
    suspend fun clear() {
        database.withTransaction {
            dao.clearMessages()
            dao.clearState()
        }
    }

    private companion object {
        const val ROLE_USER = "user"
        const val ROLE_MODEL = "model"
    }
}
