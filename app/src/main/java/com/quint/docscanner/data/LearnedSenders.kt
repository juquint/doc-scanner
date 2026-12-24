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

    /**
     * Adds the [marks] of a document to the sender called [name]. If it is known in a different case,
     * it takes this one. Without marks, nothing is learned.
     *
     * If the user has replaced the suggestion of a learned sender, [replaced] is the mark it was
     * recognised by. That sender is renamed if [name] is new and the document has all its marks.
     * Otherwise there are two senders, and the marks they share stop counting.
     */
    suspend fun learn(name: String, marks: List<SenderMark>, replaced: SenderMark? = null)

    /** Forgets the sender with its marks. Documents keep it. */
    suspend fun delete(id: Long)
}

class RoomLearnedSenders(private val dao: LearnedSenderDao) : LearnedSenders {
    override val all: Flow<List<LearnedSender>> =
        dao.observeAll().map { senders -> senders.map(LearnedSenderWithMarks::toLearnedSender) }

    override suspend fun learn(name: String, marks: List<SenderMark>, replaced: SenderMark?) {
        if (marks.isNotEmpty()) dao.learn(name, marks, replaced)
    }

    override suspend fun delete(id: Long) = dao.delete(id)
}

/** A sender for the pending scan. [learnedBy] is null if the app recognised it by itself. */
data class SenderSuggestion(val sender: String, val learnedBy: SenderMark? = null)

/** The one that has [mark]. A mark that several share says nothing. */
fun List<LearnedSender>.senderOf(mark: SenderMark): LearnedSender? = filter { it.has(mark) }.singleOrNull()

/**
 * The learned sender that all marks of the document point to, or else the one the app recognised.
 * Marks that several learned senders share are left out.
 */
fun suggestSender(document: RecognizedDocument, learned: List<LearnedSender>): SenderSuggestion? {
    val counting = document.senderMarks.mapNotNull { mark ->
        learned.senderOf(mark)?.let { sender -> SenderSuggestion(sender.name, mark) }
    }
    return counting.distinctBy { it.sender }.singleOrNull()
        ?: document.sender?.let { SenderSuggestion(it) }
}
