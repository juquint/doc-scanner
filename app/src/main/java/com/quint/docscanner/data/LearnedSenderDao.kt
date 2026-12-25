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

    @Query("UPDATE learned_sender SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM learned_sender WHERE id = :id")
    suspend fun delete(id: Long)

    @Transaction
    suspend fun learn(name: String, marks: List<SenderMark>, replaced: SenderMark?) {
        val learned = list().map { it.toLearnedSender() }
        // Compared here, because SQLite only knows the case of the letters A to Z.
        val known = learned.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: replaced?.let { learned.senderOf(it) }
                ?.takeIf { sender -> sender.marks.all { mark -> marks.any(mark::isSameAs) } }
        if (known != null && known.name != name) rename(known.id, name)
        val id = known?.id ?: insert(LearnedSenderEntity(name = name))
        insert(
            marks.filterNot { known?.has(it) == true }.map { LearnedSenderMarkEntity(id, it.type, it.value) }
        )
    }
}
