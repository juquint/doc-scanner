package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.quint.docscanner.recognition.SenderMark
import kotlinx.coroutines.flow.Flow

@Dao
interface LearnedSenderDao {
    @Transaction
    @Query("SELECT * FROM learned_sender ORDER BY id")
    fun observeAll(): Flow<List<LearnedSenderWithMarks>>

    @Transaction
    @Query("SELECT * FROM learned_sender ORDER BY id")
    suspend fun list(): List<LearnedSenderWithMarks>

    @Insert
    suspend fun insert(sender: LearnedSenderEntity): Long

    @Insert
    suspend fun insert(marks: List<LearnedSenderMarkEntity>)

    @Query("DELETE FROM learned_sender WHERE id = :id")
    suspend fun delete(id: Long)

    @Transaction
    suspend fun learn(name: String, marks: List<SenderMark>) {
        // Compared here, because SQLite only knows the case of the letters A to Z.
        val known = list().map { it.toLearnedSender() }.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val id = known?.id ?: insert(LearnedSenderEntity(name = name))
        insert(
            marks.filterNot { known?.has(it) == true }.map { LearnedSenderMarkEntity(id, it.type, it.value) }
        )
    }
}
