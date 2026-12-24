package com.quint.docscanner.data

import com.quint.docscanner.recognition.RecognizedDocument
import com.quint.docscanner.recognition.SenderMark
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A sender the user has entered or corrected, with its marks, the most telling first. */
data class LearnedSender(val id: Long, val name: String, val marks: List<SenderMark>) {
    fun has(mark: SenderMark) = marks.any { it.isSameAs(mark) }
}

/** What the app has learned from the user. It applies to every archive. */
interface LearnedSenders {
    /** Always up to date. */
    val all: Flow<List<LearnedSender>>

    /** Adds [marks] to the sender called [name], apart from case. Without marks, nothing is learned. */
    suspend fun learn(name: String, marks: List<SenderMark>)

    /** Forgets the sender with its marks. Documents keep it. */
    suspend fun delete(id: Long)
}

class RoomLearnedSenders(private val dao: LearnedSenderDao) : LearnedSenders {
    override val all: Flow<List<LearnedSender>> =
        dao.observeAll().map { senders -> senders.map(LearnedSenderWithMarks::toLearnedSender) }

    override suspend fun learn(name: String, marks: List<SenderMark>) {
        if (marks.isNotEmpty()) dao.learn(name, marks)
    }

    override suspend fun delete(id: Long) = dao.delete(id)
}

/** A sender for the pending scan. [learnedBy] is null if the app recognised it by itself. */
data class SenderSuggestion(val sender: String, val learnedBy: SenderMark? = null)

/**
 * The learned sender that all marks of the document point to, or else the one the app recognised. A
 * mark that several learned senders share says nothing and is left out.
 */
fun suggestSender(document: RecognizedDocument, learned: List<LearnedSender>): SenderSuggestion? {
    val counting = document.senderMarks.mapNotNull { mark ->
        learned.filter { it.has(mark) }.singleOrNull()?.let { sender -> SenderSuggestion(sender.name, mark) }
    }
    return counting.distinctBy { it.sender }.singleOrNull()
        ?: document.sender?.let { SenderSuggestion(it) }
}
