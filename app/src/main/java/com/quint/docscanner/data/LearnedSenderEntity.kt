package com.quint.docscanner.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.quint.docscanner.recognition.SenderMark
import com.quint.docscanner.recognition.SenderMarkType

@Entity(tableName = "learned_sender", indices = [Index(value = ["name"], unique = true)])
data class LearnedSenderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String
)

/** A mark can belong to several senders. It goes with its sender when that is deleted. */
@Entity(
    tableName = "learned_sender_mark",
    primaryKeys = ["senderId", "type", "value"],
    foreignKeys = [
        ForeignKey(
            entity = LearnedSenderEntity::class,
            parentColumns = ["id"],
            childColumns = ["senderId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LearnedSenderMarkEntity(
    val senderId: Long,
    val type: SenderMarkType,
    val value: String
)

data class LearnedSenderWithMarks(
    @Embedded
    val sender: LearnedSenderEntity,
    @Relation(parentColumn = "id", entityColumn = "senderId")
    val marks: List<LearnedSenderMarkEntity>
) {
    fun toLearnedSender() = LearnedSender(
        id = sender.id,
        name = sender.name,
        marks = marks.map { SenderMark(it.type, it.value) }.sortedWith(compareBy(SenderMark::type, SenderMark::value))
    )
}
