package com.quint.docscanner.acceptance

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.app.UiModeManager
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.quint.docscanner.ArchiveUiState
import com.quint.docscanner.ArchiveViewModel
import com.quint.docscanner.ColorTheme
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.RoomLearnedSenders
import com.quint.docscanner.reading.RoomTextSearch
import com.quint.docscanner.data.ImportStore
import com.quint.docscanner.MainActivity
import com.quint.docscanner.R
import com.quint.docscanner.UiText
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.reading.DocumentReadingWorker
import com.quint.docscanner.reading.PdfTextReader
import com.quint.docscanner.reading.WorkManagerReadingScheduler
import com.quint.docscanner.recognition.DocumentRecognizer
import com.quint.docscanner.recognition.TextLine
import com.quint.docscanner.viewer.PdfLoader
import com.quint.docscanner.viewer.ViewerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowUIModeManager
import java.io.File

/**
 * Runs the real [MainActivity] against a fresh [SampleArchive]. Only what needs a device is replaced: the folder picker
 * ([openSampleArchive]), the file picker ([pickPdf]), the scanner ([finishScan]), reading the pages of a PDF ([pdfs]), drawing them
 * for an import ([drawer]) and for the viewer ([viewer]).
 */
class AcceptanceRule : TestRule {
    val compose = createAndroidComposeRule<MainActivity>()
    lateinit var archive: SampleArchive
        private set

    lateinit var backupLocation: SampleBackupLocation
        private set

    /** What there is to import. */
    lateinit var files: SampleFiles
        private set

    private var scans = 0

    /** The file that the scanner returned last. It gives every scan a file of its own. */
    val scan: File get() = File(temporaryFolder.root, "scan-$scans.pdf")

    /** Reads the pages of saved PDFs in place of the recognition, which needs a device. */
    val pdfs = SamplePdfTextReader()

    /** Draws the pages of imports and reads them, in place of Android and the recognition. */
    val drawer = SamplePdfPageDrawer()

    /** Draws the PDFs in the viewer in place of Android, which needs a device. */
    val viewer = SamplePdfOpener()

    /** How far the clock is ahead for the runs that read documents. */
    @Volatile
    var readingClockAhead = 0L

    private val temporaryFolder = TemporaryFolder()
    private val freshInstall = object : ExternalResource() {
        override fun before() {
            forgetProcessSingletons()
            archive = SampleArchive(temporaryFolder.root)
            backupLocation = SampleBackupLocation(temporaryFolder.root)
            files = SampleFiles(temporaryFolder.newFolder())
            // Runs background work only once a test says that its conditions are met.
            val configuration = Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .setWorkerFactory(ReaderForWorkers(pdfs) { System.currentTimeMillis() + readingClockAhead })
                .build()
            WorkManagerTestInitHelper.initializeTestWorkManager(RuntimeEnvironment.getApplication(), configuration)
            RuntimeEnvironment.getApplication().registerActivityLifecycleCallbacks(useStandIns)
        }

        override fun after() = RuntimeEnvironment.getApplication().unregisterActivityLifecycleCallbacks(useStandIns)
    }

    /** Each time the activity is created, before it shows anything. */
    private val useStandIns = object : NoActivityCallbacks() {
        /**
         * Creates the model before the activity does, which then gets this one. Replacing its parts later would
         * be too late for an import that it brings back while it is created.
         */
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val context = activity.applicationContext
            val database = ArchiveDatabase.getInstance(context)
            val factory = ArchiveViewModel.Factory(
                ArchiveRepository(context),
                DocumentRecognizer(drawer.reader),
                RoomLearnedSenders(database.learnedSenderDao()),
                RoomTextSearch(database.documentTextDao()),
                ImportStore(context),
                drawer
            )
            ViewModelProvider(activity as? MainActivity ?: return, factory)[ArchiveViewModel::class.java]
        }

        override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
            val models = ViewModelProvider(activity as? MainActivity ?: return)
            replace(models[ViewerViewModel::class.java], "loader", PdfLoader(activity.applicationContext, viewer))
        }
    }

    private fun replace(owner: Any, field: String, value: Any) = owner.javaClass.getDeclaredField(field).run {
        isAccessible = true
        set(owner, value)
    }

    override fun apply(base: Statement, description: Description): Statement =
        RuleChain.outerRule(temporaryFolder).around(freshInstall).around(compose)
            .apply(base, description)

    /** Taps through first-run setup and picks the sample archive in place of the system picker. */
    fun openSampleArchive() {
        pickSampleArchive(R.string.setup_choose)
        waitForText("Car policy")
    }

    /** Taps the [button] with this text or description, which opens the system picker, and picks the sample archive. */
    fun pickSampleArchive(@StringRes button: Int) = pickDirectory(button, archive.uri)

    /** Like [pickSampleArchive] for any directory. */
    fun pickDirectory(@StringRes button: Int, uri: Uri) {
        val matcher = hasText(text(button)) or hasContentDescription(text(button))
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        shadowOf(RuntimeEnvironment.getApplication()).clearNextStartedActivities()
        compose.onNode(matcher).performScrollTo().performClick()
        val picker = shadowOf(compose.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, picker.intent.action)
        compose.runOnUiThread {
            shadowOf(compose.activity).receiveResult(picker.intent, Activity.RESULT_OK, Intent().setData(uri))
        }
    }

    /**
     * Continues from the moment the scanner has returned a PDF. [readPages] stands in for the text
     * recognition, which needs a device, and returns the lines of the scanned page.
     */
    fun finishScan(readPages: suspend () -> List<String> = { emptyList() }) {
        returnScan(readPages)
        waitForText(text(R.string.name_scan_title))
    }

    /** Like [finishScan], but does not expect the dialog that names the scan. */
    fun returnScan(readPages: suspend () -> List<String> = { emptyList() }) {
        scans++
        scan.writeBytes(samplePdf("Scan"))
        compose.runOnUiThread {
            val viewModel = ViewModelProvider(compose.activity)[ArchiveViewModel::class.java]
            val recognizer = DocumentRecognizer({
                readPages().mapIndexed { i, text -> TextLine(text, 0, i * 60, 900, i * 60 + 40) }
            })
            replace(viewModel, "documentRecognizer", recognizer)
            viewModel.prepareScannedPdf(Uri.fromFile(scan), listOf(Uri.fromFile(scan)))
        }
    }

    /** Continues from the moment the user has opened the scanner, which then lies in front of the app. */
    fun openScanner() = compose.runOnUiThread { viewModel().scannerOpened() }

    /** The user leaves the scanner without a scan. */
    fun cancelScan() = compose.runOnUiThread { viewModel().scannerClosed(UiText(R.string.scan_cancelled)) }

    /** Taps the button for importing and picks the file at [uri] in place of the system's file picker, or none with null. */
    fun pickPdf(uri: Uri?) = pickPdfs(listOfNotNull(uri))

    /** The same for several files, which the user can select there. */
    fun pickPdfs(uris: List<Uri>) {
        val picker = openPdfPicker()
        compose.runOnUiThread { answerPdfPicker(picker, uris) }
    }

    /** What the button for importing asks Android for. */
    fun openPdfPicker(): Intent {
        compose.onNodeWithText(text(R.string.import_pdf)).performClick()
        val picker = shadowOf(compose.activity).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)
        assertTrue(picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        return picker
    }

    /** Like Android, which gives a single file in another place than several. */
    fun answerPdfPicker(picker: Intent, uris: List<Uri>) = shadowOf(compose.activity).receiveResult(
        picker,
        if (uris.isEmpty()) Activity.RESULT_CANCELED else Activity.RESULT_OK,
        when (uris.size) {
            0 -> null
            1 -> Intent().setData(uris.single())
            else -> Intent().apply {
                clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            }
        }
    )

    /** Picks a PDF and waits for the dialog that names it. */
    fun importPdf(uri: Uri) {
        pickPdf(uri)
        waitForText(text(R.string.name_import_title))
    }

    /**
     * What another app does when the user shares the file at [uri] with this one: Android starts the activity that
     * takes it, and that brings the main screen to the front again.
     */
    fun share(uri: Uri?): ActivityController<out Activity> =
        share(Intent(Intent.ACTION_SEND).setType("application/pdf").apply { uri?.let { putExtra(Intent.EXTRA_STREAM, it) } })

    /** The same for several files at once, which are of different types if not told otherwise. */
    fun shareSeveral(uris: List<Uri>, type: String = "*/*"): ActivityController<out Activity> = share(
        Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    )

    private fun share(intent: Intent): ActivityController<out Activity> {
        val target = RuntimeEnvironment.getApplication().packageManager.queryIntentActivities(intent, 0).single().activityInfo
        val screen = Class.forName(target.name).asSubclass(Activity::class.java)
        return Robolectric.buildActivity(screen, intent.setClassName(target.packageName, target.name)).setup().pause().stop()
    }

    /** The copies of files that are being imported. */
    fun importCopies(): List<File> =
        File(RuntimeEnvironment.getApplication().noBackupFilesDir, "imports").listFiles().orEmpty().toList()

    /** What the app has stored about the document with this file name. */
    fun document(name: String): ArchiveDocument = documents().single { it.name == name }

    /** The same for each of those with this file name, in any folder. */
    fun documents(name: String): List<ArchiveDocument> = documents().filter { it.name == name }

    /** The file names of all documents the app has loaded. */
    fun documentNames(): List<String> = documents().map { it.name }

    /** The colour the app shows for the folder with this name. */
    fun folderColor(name: String): FolderColor = state().folders.single { it.name == name }.color

    /** Until the app waits for the listing that [SampleArchive.makeSlow] holds back. */
    fun waitForSlowListing() = compose.waitUntil(TIMEOUT_MILLIS) {
        // The load starts on the main thread, which runs only when asked to.
        compose.waitForIdle()
        archive.isListingWaiting()
    }

    /** Lets that listing through and waits until the app has loaded. */
    fun finishSlowListing() {
        archive.makeReadable()
        waitUntilLoaded()
    }

    private fun waitUntilLoaded() = compose.waitUntil(TIMEOUT_MILLIS) { !state().isLoading }

    private fun documents(): List<ArchiveDocument> = state().documents

    private fun state(): ArchiveUiState = compose.runOnUiThread<ArchiveUiState> { viewModel().uiState }

    private fun viewModel() = ViewModelProvider(compose.activity)[ArchiveViewModel::class.java]

    /** A text of the app in the language it currently has. */
    fun text(@StringRes id: Int, vararg args: Any): String = compose.activity.getString(id, *args)

    /**
     * Does what Android does after the app's language was set, which Robolectric leaves out: gives
     * the app the new language and recreates the activity.
     */
    fun deliverLanguageChange() {
        compose.waitForIdle()
        val chosen = RuntimeEnvironment.getApplication()
            .getSystemService(LocaleManager::class.java).applicationLocales
        recreateWith("+" + if (chosen.isEmpty) "en-rUS" else chosen[0].language)
    }

    /** Chooses the [language], such as "de", as the user can in Android or the app, or none with null. */
    fun switchLanguage(language: String?) {
        RuntimeEnvironment.getApplication().getSystemService(LocaleManager::class.java).applicationLocales =
            language?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
        deliverLanguageChange()
    }

    /**
     * The same for light and dark: gives the app the appearance it has set with Android, or the
     * phone's if it has set none, and recreates the activity.
     */
    fun deliverAppearanceChange(phoneIsDark: Boolean = false) {
        compose.waitForIdle()
        val uiModeManager = RuntimeEnvironment.getApplication().getSystemService(UiModeManager::class.java)
        val dark = when (Shadow.extract<ShadowUIModeManager>(uiModeManager).applicationNightMode) {
            UiModeManager.MODE_NIGHT_YES -> true
            UiModeManager.MODE_NIGHT_NO -> false
            else -> phoneIsDark
        }
        recreateWith(if (dark) "+night" else "+notnight")
    }

    fun isScreenLight(): Boolean = Color(screenBackground()).luminance() > 0.5f

    /** The background, taken from the left edge, where nothing else is drawn. */
    fun screenBackground(): Int {
        val image = takeScreenshot()
        return image.getPixel(2, image.height / 2)
    }

    fun waitForText(text: String) = compose.waitUntil(TIMEOUT_MILLIS) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** Until the dialog has the [field] with this label, which says otherwise while recognising. */
    fun waitForField(label: String) = compose.waitUntil(TIMEOUT_MILLIS) {
        compose.onAllNodes(field(label)).fetchSemanticsNodes().isNotEmpty()
    }

    fun waitForTextPart(text: String) = compose.waitUntil(TIMEOUT_MILLIS) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Not by touch, because a message or the button for scanning may lie above the button of the menu. */
    fun openDocumentMenu(document: String) {
        compose.onNodeWithContentDescription(text(R.string.document_options, "$document.pdf"))
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    /** Renames through the menu of the document; both names are without ".pdf". */
    fun renameDocument(from: String, to: String) {
        openDocumentMenu(from)
        compose.onNodeWithText(text(R.string.rename)).performClick()
        compose.onNodeWithText(text(R.string.pdf_name)).performTextReplacement(to)
        compose.onNode(hasText(text(R.string.rename)) and hasClickAction()).performClick()
    }

    /** Deletes through the menu of the [document], which is without ".pdf", and confirms it. */
    fun deleteDocument(document: String) {
        openDocumentMenu(document)
        compose.onNodeWithText(text(R.string.delete)).performClick()
        compose.onNode(hasText(text(R.string.delete)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
    }

    /** Creates a folder through the dialog that the folder page opens. Blue stays chosen without a [color]. */
    fun createFolder(name: String, @StringRes color: Int? = null) {
        openNewFolder()
        compose.onNodeWithText(text(R.string.folder_name)).performTextReplacement(name)
        color?.let { compose.onNodeWithContentDescription(text(it)).performClick() }
        compose.onNodeWithText(text(R.string.create)).performClick()
    }

    /** Goes to the folder page and taps the button for a new folder. */
    fun openNewFolder() {
        compose.onNode(hasText(text(R.string.folders)) and hasClickAction()).performClick()
        compose.onNodeWithContentDescription(text(R.string.new_folder)).performClick()
    }

    /** Opens "Filter and sort" with the button in the search field, which has to be in view. */
    fun openFilterSheet() {
        compose.onNodeWithContentDescription(text(R.string.filter_and_sort), substring = true).performClick()
        waitForText(text(R.string.sort_order))
    }

    /** Closes it with the back gesture. */
    fun closeFilterSheet() {
        // A choice in front of it has to be gone first, or that gets the gesture.
        compose.waitForIdle()
        Espresso.pressBack()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithText(text(R.string.sort_order)).fetchSemanticsNodes().isEmpty()
        }
    }

    /** Tells Android's scheduler that the battery is not low and the network has no data limit. */
    fun letReadingStart() {
        val context = RuntimeEnvironment.getApplication()
        fun waiting() = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(WorkManagerReadingScheduler.NAME).get()
            .firstOrNull { it.state == WorkInfo.State.ENQUEUED }
        compose.waitUntil(TIMEOUT_MILLIS) { waiting() != null }
        val run = waiting()!!
        assertTrue(run.constraints.requiresBatteryNotLow())
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(run.id)
    }

    /** Closes the app and starts it again, so that only what is stored is left. */
    fun restartApp() {
        compose.runOnUiThread { compose.activity.viewModelStore.clear() }
        compose.activityRule.scenario.recreate()
        waitForText("Car policy")
        waitUntilLoaded()
    }

    /**
     * Android ends the app in the background, and the user returns to it. [afterLeaving] happens once Android
     * has saved the state of the screen, which is all that is left apart from what is stored.
     */
    fun returnAfterAndroidEndedTheApp(afterLeaving: () -> Unit = {}) {
        val application = RuntimeEnvironment.getApplication()
        val end = object : NoActivityCallbacks() {
            override fun onActivityPostSaveInstanceState(activity: Activity, outState: Bundle) {
                afterLeaving()
                (activity as MainActivity).viewModelStore.clear()
            }
        }
        application.registerActivityLifecycleCallbacks(end)
        compose.activityRule.scenario.recreate()
        application.unregisterActivityLifecycleCallbacks(end)
        compose.waitForIdle()
    }

    /** Sets what Android says about the installed app, as after a new installation of this [version]. */
    fun installNew(version: String) = install(version, updatedAt = INSTALLED_AT)

    /** The same after an update. Like Android, it ends the app, so the next step is to start it. */
    fun installUpdate(version: String) = install(version, updatedAt = INSTALLED_AT + 1)

    /** The same for a user or work profile added later. Android keeps the time of the update for all of them together. */
    fun installForAnotherUser(version: String) = install(version, updatedAt = INSTALLED_AT - 1)

    private fun install(version: String, updatedAt: Long) {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).apply {
            versionName = version
            firstInstallTime = INSTALLED_AT
            lastUpdateTime = updatedAt
        }
    }

    /** Chooses the location again that the archive has, which loads it anew. */
    fun chooseSameLocation() = chooseLocation(archive.uri)

    /** Chooses the location of the archive in the settings and closes them. */
    fun chooseLocation(uri: Uri) {
        compose.onNodeWithContentDescription(text(R.string.settings)).performClick()
        pickDirectory(R.string.archive, uri)
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
    }

    /** Chooses the [option] of the setting with this [title] in the open settings. */
    fun chooseSetting(@StringRes title: Int, option: String) {
        openSetting(title)
        compose.onNode(option(option)).performClick()
    }

    /** Shows the options of the setting with this [title] in the open settings. */
    fun openSetting(@StringRes title: Int) {
        compose.onNode(hasText(text(title)) and hasClickAction()).performScrollTo().performClick()
    }

    /** That the row of the setting shows this value, as one element for screen readers. */
    fun assertSetting(@StringRes title: Int, value: String) {
        compose.onNode(hasText(text(title)) and hasClickAction()).performScrollTo()
            .assertIsDisplayed().assertTextEquals(text(title), value)
    }

    /** Loads the archive again, so that [document] shows what is stored. */
    fun reloadArchive() {
        archive.makeReadable()
        reloadDisturbedArchive()
    }

    /** Like [reloadArchive], but the storage provider keeps the disturbances set in [archive]. */
    fun reloadDisturbedArchive() {
        archive.makeSlow()
        chooseSameLocation()
        waitForSlowListing()
        archive.endSlowListing()
        waitUntilLoaded()
    }

    /** Saves what is on screen, dialogs included, to `app/build/acceptance/<name>.png`. */
    fun screenshot(name: String) {
        val image = takeScreenshot()
        val target = File("build/acceptance/$name.png").apply { parentFile?.mkdirs() }
        target.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun recreateWith(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    private fun takeScreenshot(): Bitmap {
        compose.waitForIdle()
        return InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val INSTALLED_AT = 1_800_000_000_000L
    }
}

private abstract class NoActivityCallbacks : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/** Gives the worker that reads documents [pdfs] and leaves the others to Android. */
class ReaderForWorkers(
    private val pdfs: PdfTextReader,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
        if (workerClassName == DocumentReadingWorker::class.java.name) {
            DocumentReadingWorker(appContext, workerParameters, pdfs, currentTimeMillis)
        } else {
            null
        }
}

/** The field with this label in the open dialog. The filters behind it are called the same. */
fun field(label: String): SemanticsMatcher = hasText(label) and hasAnyAncestor(isDialog())

/** An option in the open dialog of a setting. The row behind it can show the same. */
fun option(name: String): SemanticsMatcher = hasText(name) and isSelectable() and hasAnyAncestor(isDialog())

/** What the settings call the theme. */
val ColorTheme.label: Int
    @StringRes get() = when (this) {
        ColorTheme.PAPER -> R.string.color_theme_paper
        ColorTheme.PLUM -> R.string.color_theme_plum
        ColorTheme.PHONE -> R.string.color_theme_phone
    }

/**
 * Robolectric gives every test its own app storage but keeps statics, so the database and
 * settings singletons would still point at the previous test's files.
 */
fun forgetProcessSingletons() {
    ArchiveDatabase::class.java.getDeclaredField("instance").apply {
        isAccessible = true
        (get(null) as ArchiveDatabase?)?.close()
        set(null, null)
    }
    val settings = Class.forName("com.quint.docscanner.data.ArchiveRepositoryKt")
        .getDeclaredField("archiveDataStore\$delegate")
        .apply { isAccessible = true }
        .get(null)
    settings.javaClass.getDeclaredField("INSTANCE").apply {
        isAccessible = true
        set(settings, null)
    }
}
