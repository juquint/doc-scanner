package com.quint.docscanner.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.recognition.RecognizedDocument
import com.quint.docscanner.recognition.SenderMark
import com.quint.docscanner.recognition.SenderMarkType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the app suggests on the next document, after it has learned from earlier ones. */
@RunWith(AndroidJUnit4::class)
class LearnedSendersTest {
    private lateinit var database: ArchiveDatabase
    private lateinit var learnedSenders: LearnedSenders

    private val vatId = SenderMark(SenderMarkType.VAT_ID, "DE123456789")
    private val iban = SenderMark(SenderMarkType.IBAN, "DE89370400440532013000")
    private val domain = SenderMark(SenderMarkType.DOMAIN, "musterfunk.de")
    private val shopDomain = SenderMark(SenderMarkType.DOMAIN, "shop.example")
    private val recognizedName = SenderMark(SenderMarkType.RECOGNIZED_SENDER, "MUSTERFUNK")

    @Before
    fun createDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ArchiveDatabase::class.java
        ).build()
        learnedSenders = RoomLearnedSenders(database.learnedSenderDao())
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun aLearnedSender_isSuggestedAheadOfTheRecognisedOne() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban, domain))

        assertEquals(
            SenderSuggestion("Musterfunk Mobil", learnedBy = domain),
            suggestion(domain, recognizedName, recognized = "MUSTERFUNK")
        )
    }

    @Test
    fun withoutAKnownMark_theRecognisedSenderIsSuggested() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban))

        assertEquals(SenderSuggestion("Shop"), suggestion(shopDomain, recognized = "Shop"))
        assertNull(suggestion(shopDomain))
        assertNull(suggestion())
    }

    @Test
    fun theSuggestion_namesTheMostTellingMark() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(vatId, iban, domain, recognizedName))

        assertEquals(vatId, suggestion(vatId, iban, domain, recognizedName)?.learnedBy)
        assertEquals(iban, suggestion(iban, domain, recognizedName)?.learnedBy)
        assertEquals(recognizedName, suggestion(shopDomain, recognizedName)?.learnedBy)
    }

    @Test
    fun marks_areComparedWithoutCaseAndSpaces() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(SenderMark(SenderMarkType.RECOGNIZED_SENDER, "Muster Funk")))

        assertEquals("Musterfunk Mobil", suggestion(recognizedName)?.sender)
    }

    @Test
    fun aMarkOfSeveralSenders_doesNotCount() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban, domain))
        learnedSenders.learn("Muster Shop", listOf(iban, shopDomain))

        assertEquals(SenderSuggestion("Someone"), suggestion(iban, recognized = "Someone"))
        // Not named either, although it comes before the domain.
        assertEquals(SenderSuggestion("Muster Shop", shopDomain), suggestion(iban, shopDomain))
        assertEquals(SenderSuggestion("Musterfunk Mobil", domain), suggestion(iban, domain))
    }

    @Test
    fun marksOfDifferentSenders_leaveTheRecognisedOne() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban))
        learnedSenders.learn("Muster Shop", listOf(shopDomain))

        assertEquals(SenderSuggestion("Someone"), suggestion(iban, shopDomain, recognized = "Someone"))
    }

    @Test
    fun learningASenderAgain_addsTheNewMarks() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban, recognizedName))
        learnedSenders.learn(
            "MUSTERFUNK mobil",
            listOf(iban, domain, recognizedName.copy(value = "Musterfunk"))
        )

        val learned = learnedSenders.all.first().single()
        assertEquals("MUSTERFUNK mobil", learned.name)
        assertEquals(listOf(iban, domain, recognizedName), learned.marks)
    }

    @Test
    fun aNewCase_isTakenOverByTheLearnedSender() = runBlocking {
        learnedSenders.learn("überlandwerke", listOf(iban, domain))

        // Not all its marks are on this document, and still there is no second sender.
        learnedSenders.learn("Überlandwerke", listOf(domain, vatId), replaced = domain)

        val learned = learnedSenders.all.first().single()
        assertEquals("Überlandwerke", learned.name)
        assertEquals(listOf(vatId, iban, domain), learned.marks)
        assertEquals(SenderSuggestion("Überlandwerke", iban), suggestion(iban))
    }

    @Test
    fun withoutMarks_nothingIsLearned() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", emptyList())

        assertEquals(emptyList<LearnedSender>(), learnedSenders.all.first())
    }

    @Test
    fun replacingASuggestion_renamesTheLearnedSenderIfAllItsMarksAreOnTheDocument() = runBlocking {
        learnedSenders.learn("Musterfunk Service", listOf(domain, recognizedName))

        learnedSenders.learn("Musterfunk", listOf(iban, domain, recognizedName), replaced = domain)

        val learned = learnedSenders.all.first().single()
        assertEquals("Musterfunk", learned.name)
        assertEquals(listOf(iban, domain, recognizedName), learned.marks)
        assertEquals(SenderSuggestion("Musterfunk", iban), suggestion(iban))
    }

    @Test
    fun theUsersOwnIban_isNoLongerUsedOnceAnotherSenderWasCorrected() = runBlocking {
        val bankDomain = SenderMark(SenderMarkType.DOMAIN, "bank.example")
        // Printed on a direct debit from Musterfunk, but it is the user's own.
        learnedSenders.learn("Musterfunk", listOf(iban, domain))
        assertEquals(SenderSuggestion("Musterfunk", iban), suggestion(iban, shopDomain))

        learnedSenders.learn("Muster Shop", listOf(iban, shopDomain), replaced = iban)

        assertEquals(listOf("Musterfunk", "Muster Shop"), learnedSenders.all.first().map { it.name })
        assertNull(suggestion(iban))
        assertEquals(SenderSuggestion("Bank"), suggestion(iban, bankDomain, recognized = "Bank"))
        assertEquals(SenderSuggestion("Musterfunk", domain), suggestion(iban, domain))
        assertEquals(SenderSuggestion("Muster Shop", shopDomain), suggestion(iban, shopDomain))
    }

    @Test
    fun replacingASuggestionWithALearnedSender_renamesNothing() = runBlocking {
        learnedSenders.learn("Musterfunk", listOf(iban))
        learnedSenders.learn("Muster Shop", listOf(shopDomain))

        // The document has every mark of Musterfunk, but Muster Shop is no new name for it.
        learnedSenders.learn("MUSTER shop", listOf(iban, domain), replaced = iban)

        assertEquals(
            listOf("Musterfunk" to listOf(iban), "MUSTER shop" to listOf(iban, domain, shopDomain)),
            learnedSenders.all.first().map { it.name to it.marks }
        )
        assertNull(suggestion(iban))
        assertEquals("MUSTER shop", suggestion(iban, domain)?.sender)
    }

    @Test
    fun marksAreComparedWithoutCaseAndSpaces_whenRenaming() = runBlocking {
        learnedSenders.learn("Musterfunk Service", listOf(domain, recognizedName))

        learnedSenders.learn(
            "Musterfunk", listOf(domain, recognizedName.copy(value = "Muster Funk")), replaced = domain
        )

        assertEquals("Musterfunk", learnedSenders.all.first().single().name)
    }

    @Test
    fun aDeletedSender_isNoLongerSuggestedAndItsMarksAreGone() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban, domain))
        learnedSenders.learn("Muster Shop", listOf(shopDomain))

        learnedSenders.delete(idOf("Musterfunk Mobil"))

        assertEquals(listOf("Muster Shop"), learnedSenders.all.first().map { it.name })
        assertEquals(SenderSuggestion("MUSTERFUNK"), suggestion(iban, domain, recognized = "MUSTERFUNK"))
        // Learned anew, it starts with only the marks of that document.
        learnedSenders.learn("Musterfunk Mobil", listOf(vatId))
        assertEquals(listOf(vatId), learnedSenders.all.first().single { it.name == "Musterfunk Mobil" }.marks)
    }

    @Test
    fun aSharedMark_countsAgainForTheOtherSenderAfterDeletingOne() = runBlocking {
        learnedSenders.learn("Musterfunk Mobil", listOf(iban, domain))
        learnedSenders.learn("Muster Shop", listOf(iban, shopDomain))
        assertNull(suggestion(iban))

        learnedSenders.delete(idOf("Musterfunk Mobil"))

        assertEquals(SenderSuggestion("Muster Shop", iban), suggestion(iban))
    }

    private suspend fun idOf(name: String) = learnedSenders.all.first().single { it.name == name }.id

    private suspend fun suggestion(vararg marks: SenderMark, recognized: String? = null) =
        suggestSender(RecognizedDocument(sender = recognized, senderMarks = marks.toList()), learnedSenders.all.first())
}
