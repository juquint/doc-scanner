package com.quint.docscanner.backup

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.quint.docscanner.R
import com.quint.docscanner.UiText
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.BackedUpDocumentEntity
import com.quint.docscanner.data.BackupLocationEntity
import com.quint.docscanner.data.CopiedFile
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.UnrestoredDocumentEntity
import com.quint.docscanner.data.UnrestoredState
import com.quint.docscanner.data.hasLastingAccess
import com.quint.docscanner.data.listAllEntriesIn
import com.quint.docscanner.data.rootOf
import com.quint.docscanner.data.waitingFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.concurrent.TimeUnit

/** The backup of the current archive, as the user sees it. */
data class BackupStatus(
    val locationName: String?,
    val allowsMobileData: Boolean,
    val lastSuccessAt: Long?,
    val problem: BackupProblem?,
    val problemDetail: String?,
    /** What a run has to do. */
    val outstanding: Set<OutstandingChange>,
    /** Since when documents have been waiting without a successful run, as far as the app knows. */
    val waitingSince: Long?,
    /** Whether a run could not delete an old copy yet, although the document itself is backed up. */
    val hasLeftovers: Boolean,
    /** Whether the backup of another phone still has to be put into the archive. */
    val isRestoring: Boolean = false,
    /** Documents, as folder and name, whose PDFs were missing in the restored backup. */
    val missingDocuments: List<String> = emptyList(),
    /** All that is left to restore, once each has failed. The user can go on without it. */
    val failedDocuments: List<FailedDocument> = emptyList()
) {
    val waitingDocuments: Int get() = outstanding.count { it is OutstandingChange.Document }

    /** Whether the user has to be told that the backup has not worked for days. */
    fun isStalled(now: Long) = waitingDocuments > 0 && waitingSince != null &&
        now - waitingSince >= TimeUnit.DAYS.toMillis(DAYS_UNTIL_STALLED)

    companion object {
        const val DAYS_UNTIL_STALLED = 7L
    }
}

/** [title] is for the user: folder and name. [path] says where the PDF is in the backup location. */
data class FailedDocument(val path: String, val title: String)

/** Two are equal if one run does both. */
sealed interface OutstandingChange {
    /** A document that is not backed up in this [version]. The only kind that counts as waiting. */
    data class Document(val id: Long, val version: Any) : OutstandingChange
    data class Folders(val colors: String) : OutstandingChange

    /** The last run could not save the backup page, or another version of the app made it, or there is none yet. */
    data class Page(val version: String) : OutstandingChange

    /** A copy whose document was deleted on the phone. */
    data class Deleted(val id: Long) : OutstandingChange

    /** A copy that has been in the trash for long enough. */
    data class Expired(val id: Long) : OutstandingChange
}

/** What the user can restore from a folder that holds the backup of another phone or archive. */
data class OtherBackup(val uri: Uri, val documents: Int, val archive: Uri)

interface BackupControl {
    /** Null while the current archive has no backup location. */
    val status: Flow<BackupStatus?>

    /** Null while no run is planned. */
    val activity: Flow<BackupActivity?>

    /**
     * Fails with an [ArchiveException] if [uri] is not suitable, and then changes nothing. Also changes
     * nothing if it returns another phone's backup: ask the user, then call [restore] or [declineRestore].
     */
    suspend fun chooseLocation(uri: Uri): OtherBackup?

    /**
     * Restores [backup] into the archive it was found for, and continues it from this phone. Fails like
     * [chooseLocation], also if the user has switched to another archive since.
     */
    suspend fun restore(backup: OtherBackup)
    suspend fun declineRestore(uri: Uri)

    /** The user has seen [BackupStatus.missingDocuments]. */
    suspend fun forgetMissingDocuments()

    /**
     * Finishes the restore without those [BackupStatus.failedDocuments] that are at [paths], and then
     * backs up what is new. Their PDFs stay in the location.
     */
    suspend fun skipFailedDocuments(paths: List<String>)

    /** What is already in the location stays there. */
    suspend fun removeLocation()
    suspend fun allowMobileData(allowed: Boolean)

    /** Called when something new is [BackupStatus.outstanding], and when a copy in the trash is due. */
    suspend fun scheduleRun()

    /** Called when documents have begun or stopped waiting. */
    suspend fun noteWaiting()

    /** Called when the user opens the app. Starts a run if the last one has left something undone. */
    suspend fun retryNow()

    /** The user asks for a run. It looks at every file, even if nothing is outstanding. */
    suspend fun backUpNow()
}

@OptIn(ExperimentalCoroutinesApi::class)
class ArchiveBackup(
    context: Context,
    private val scheduler: BackupScheduler = WorkManagerBackupScheduler(context.applicationContext),
    private val patienceMillis: Long = BackupStorage.PATIENCE_MILLIS,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) : BackupControl {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val database = ArchiveDatabase.getInstance(appContext)
    private val backupDao = database.backupDao()
    private val identity = BackupIdentity(appContext)
    private val page by lazy { BackupPage(appContext) }
    private val archiveRootUri = ArchiveRepository(appContext).archiveRootUri

    override val activity: Flow<BackupActivity?> = scheduler.activity

    override val status: Flow<BackupStatus?> = archiveRootUri.flatMapLatest { archive ->
        if (archive == null) return@flatMapLatest flowOf(null)
        backupDao.observeLocation(archive.toString()).flatMapLatest { location ->
            if (location == null || !identity.owns(location)) flowOf(null) else observe(location)
        }
    }.flowOn(Dispatchers.IO)

    private fun observe(location: BackupLocationEntity): Flow<BackupStatus> = combine(
        database.documentMetadataDao().observeArchive(location.archiveUri),
        backupDao.observeDocuments(location.copiesKey),
        database.folderMetadataDao().observeArchive(location.archiveUri),
        database.documentMetadataDao().observeAllIds(),
        backupDao.observeUnrestored(location.copiesKey)
    ) { documents, copies, folders, allIds, unrestored ->
        val waiting = documents.waitingFor(copies).map { OutstandingChange.Document(it.id, it.version()) }
        val known = allIds.toSet()
        val deleted = copies.filter { it.documentId !in known && it.canGoToTrash }
            .map { OutstandingChange.Deleted(it.documentId) }
        val now = currentTimeMillis()
        val expired = copies.filter { it.isExpired(now) }
            .map { OutstandingChange.Expired(it.documentId) }
        val colors = folders.signature()
        BackupStatus(
            locationName = location.name,
            allowsMobileData = location.allowsMobileData,
            lastSuccessAt = location.lastSuccessAt,
            problem = BackupProblem.entries.find { it.name == location.problem },
            problemDetail = location.problemDetail,
            outstanding = waiting.toSet() + deleted + expired +
                setOfNotNull(OutstandingChange.Folders(colors).takeIf { colors != location.savedFolderColors }) +
                setOfNotNull(OutstandingChange.Page(page.version).takeIf { page.version != location.savedPageVersion }),
            waitingSince = location.waitingSince,
            hasLeftovers = copies.any { it.hasLeftover },
            isRestoring = location.restoresFrom != null,
            missingDocuments = location.missingDocuments?.lines().orEmpty(),
            failedDocuments = unrestored.failedIfNoneIsUndecided()
        )
    }

    /** Empty as long as a run may still bring in others by itself. */
    private fun List<UnrestoredDocumentEntity>.failedIfNoneIsUndecided(): List<FailedDocument> =
        if (any { it.state == UnrestoredState.UNDECIDED }) emptyList()
        else filter { it.state == UnrestoredState.FAILED }.map { FailedDocument(it.path, it.title) }.sortedBy { it.title }

    private fun DocumentMetadataEntity.version() = listOf(folderName, name, updatedAt, fileLastModifiedAt)

    override suspend fun chooseLocation(uri: Uri) = chooseLocation(uri, offered = null)

    override suspend fun restore(backup: OtherBackup) {
        chooseLocation(backup.uri, backup)
    }

    private suspend fun chooseLocation(uri: Uri, offered: OtherBackup?) = withContext(Dispatchers.IO) {
        val archive = archiveRootUri.first() ?: throw ArchiveException(R.string.cause_no_archive)
        val hadAccess = resolver.hasLastingAccess(uri)
        try {
            if (offered != null && offered.archive != archive) {
                throw ArchiveException(R.string.cause_backup_archive_changed)
            }
            if (resolver.overlap(archive, uri)) throw ArchiveException(R.string.cause_backup_overlaps_archive)
            resolver.takePersistableUriPermission(uri, ACCESS)
            adopt(archive, uri, restores = offered != null)
        } catch (error: Exception) {
            // Also when the user has closed the app. A location that is stored by then keeps its access.
            withContext(NonCancellable) { if (!hadAccess || offered != null) releaseUnlessUsed(uri) }
            throw when (error) {
                is CancellationException, is ArchiveException -> error
                is BackupException -> ArchiveException(UiText(error.problem.text), error)
                else -> ArchiveException(UiText(R.string.cause_backup_not_usable), error)
            }
        }
    }

    override suspend fun declineRestore(uri: Uri) = withContext(Dispatchers.IO) { releaseUnlessUsed(uri) }

    private suspend fun adopt(archive: Uri, uri: Uri, restores: Boolean): OtherBackup? {
        val storage = BackupStorage(resolver, uri, patienceMillis)
        val backupId = identity.idFor(archive.toString())
        val data = storage.readData()
        val stored = backupDao.ownLocation(archive.toString(), identity)
        val isCurrent = stored?.locationUri == uri.toString()
        // A backup that is to be restored but gone is no empty folder. It may come back.
        if (data == null && (restores || isCurrent && stored.restoresFrom != null)) {
            throw BackupException(BackupProblem.DATA_NOT_READABLE)
        }
        val isOther = data?.otherIdFor(uri, backupId, stored) != null
        if (isOther && !restores) return OtherBackup(uri, data.documents.size, archive)
        // The same folder can have several addresses, so comparing them is not enough.
        if (!isCurrent && storage.withProbe { resolver.holds(archive, it) }) {
            throw ArchiveException(R.string.cause_backup_overlaps_archive)
        }
        if (data == null) claim(storage, backupId)
        val name = storage.rootName()
        if (!isOther) {
            store(archive, uri, name, backupId, data, otherId = null)
            startRun(archive)
            return null
        }
        // The user has accepted, so closing the app does not end this. The run before is stopped already.
        withContext(NonCancellable) {
            // One that is still going on would mix its copies with those of the new restore.
            scheduler.cancel()
            try {
                BackupRunner.betweenRuns {
                    // That run may just have made the backup this phone's own.
                    storage.forgetListings()
                    val latest = storage.readData() ?: throw BackupException(BackupProblem.DATA_NOT_READABLE)
                    val otherId = latest.otherIdFor(uri, backupId, backupDao.ownLocation(archive.toString(), identity))
                    store(archive, uri, name, backupId, latest, otherId)
                }
            } finally {
                // After a failure, the backup that was there before goes on.
                startRun(archive)
            }
        }
        return null
    }

    /** Whose backup this is, unless it is the one that this phone has at [uri] or is restoring from there. */
    private fun BackupData.otherIdFor(uri: Uri, ownId: String, current: BackupLocationEntity?): String? =
        backupId.takeUnless {
            it == ownId || current?.locationUri == uri.toString() && it == current.restoresFrom
        }

    /**
     * Sets up the location with what is there, [data], or starts to restore the backup of [otherId]. It
     * reads the settings itself: the user may have switched mobile data during the slow steps before.
     */
    private suspend fun store(
        archive: Uri,
        uri: Uri,
        name: String?,
        backupId: String,
        data: BackupData?,
        otherId: String?
    ) {
        val current = backupDao.ownLocation(archive.toString(), identity)
        if (otherId == null && current?.locationUri == uri.toString()) {
            // Chosen again to renew an expired access.
            backupDao.clearProblem(current.archiveUri, current.locationUri)
            return
        }
        val location = BackupLocationEntity(
            archiveUri = archive.toString(),
            locationUri = uri.toString(),
            backupId = backupId,
            name = name,
            allowsMobileData = current?.allowsMobileData ?: false,
            restoresFrom = otherId
        )
        if (otherId != null) backupDao.startRestore(location) else backupDao.startLocation(
            location,
            data?.documents.orEmpty().map { it.asCopyIn(uri) } +
                data?.trash.orEmpty().map { it.asCopyIn(uri.toString()) }
        )
        current?.takeIf { it.locationUri != uri.toString() }?.let { releaseUnlessUsed(it.locationUri.toUri()) }
    }

    /** Starts the run of [archive] anew, unless the user has switched to another one meanwhile. */
    private suspend fun startRun(archive: Uri) {
        // Another archive has a setting of its own, and its run may be going on.
        if (archiveRootUri.first() != archive) return scheduleRun()
        backupDao.ownLocation(archive.toString(), identity)?.let { scheduler.restart(it.allowsMobileData) }
    }

    /** Takes the folder for this phone, which also shows right away whether the app can write there. */
    private suspend fun claim(storage: BackupStorage, backupId: String) {
        try {
            storage.writeData(BackupData(backupId, emptyList(), emptyList()), Instant.now())
        } catch (error: Exception) {
            withContext(NonCancellable) { runCatching { storage.deleteData() } }
            throw error
        }
    }

    /** The data file lists what this phone has put there before. The next run checks each file. */
    private fun BackupDocument.asCopyIn(location: Uri) = BackedUpDocumentEntity(
        locationUri = location.toString(),
        documentId = id,
        folderName = folder,
        name = name,
        sourceModifiedAt = fileModifiedAt,
        file = CopiedFile(path, size).takeUnless { isOutdated },
        isComplete = false,
        previous = CopiedFile(path, size).takeIf { isOutdated }
    )

    override suspend fun removeLocation() = withContext(Dispatchers.IO) {
        val archive = archiveRootUri.first()?.toString() ?: return@withContext
        val location = backupDao.ownLocation(archive, identity) ?: return@withContext
        scheduler.cancel()
        backupDao.deleteLocation(archive)
        releaseUnlessUsed(location.locationUri.toUri())
    }

    override suspend fun allowMobileData(allowed: Boolean) = withContext(Dispatchers.IO) {
        val archive = archiveRootUri.first()?.toString() ?: return@withContext
        if (backupDao.ownLocation(archive, identity) == null) return@withContext
        backupDao.setMobileData(archive, allowed)
        scheduler.restart(allowed)
    }

    override suspend fun scheduleRun() = withContext(Dispatchers.IO) {
        val location = archiveRootUri.first()?.let { backupDao.ownLocation(it.toString(), identity) }
            ?: return@withContext
        // What a restore brings is outstanding too, until its run saves the data file. The app may learn of
        // it only after that run has failed, and would start the restore again at once.
        scheduler.schedule(location.allowsMobileData, keepsNextTry = location.restoresFrom != null)
    }

    override suspend fun forgetMissingDocuments() = withContext(Dispatchers.IO) {
        val location = archiveRootUri.first()?.let { backupDao.ownLocation(it.toString(), identity) }
            ?: return@withContext
        backupDao.setMissingDocuments(location.archiveUri, location.locationUri, null)
    }

    override suspend fun skipFailedDocuments(paths: List<String>) = withContext(Dispatchers.IO) {
        val location = archiveRootUri.first()?.let { backupDao.ownLocation(it.toString(), identity) }
            ?: return@withContext
        backupDao.skipUnrestored(location, paths)
        // A run that is trying to fetch them again can take minutes.
        scheduler.restart(location.allowsMobileData)
    }

    override suspend fun noteWaiting() = withContext(Dispatchers.IO) {
        val location = archiveRootUri.first()?.let { backupDao.ownLocation(it.toString(), identity) }
            ?: return@withContext
        WaitingClock(database, currentTimeMillis).update(location)
    }

    override suspend fun retryNow() = withContext(Dispatchers.IO) {
        val status = status.first() ?: return@withContext
        if (status.problem != null || status.isRestoring || status.outstanding.isNotEmpty() || status.hasLeftovers) {
            scheduler.retry(status.allowsMobileData)
        }
    }

    override suspend fun backUpNow() = withContext(Dispatchers.IO) {
        val location = archiveRootUri.first()?.let { backupDao.ownLocation(it.toString(), identity) }
            ?: return@withContext
        scheduler.retry(location.allowsMobileData)
    }

    private suspend fun releaseUnlessUsed(uri: Uri) {
        if (backupDao.allLocations().none { it.locationUri == uri.toString() && identity.owns(it) }) release(uri)
    }

    private suspend fun release(uri: Uri) {
        if (uri == archiveRootUri.first()) return
        // It fails if Android has already withdrawn the access.
        runCatching { resolver.releasePersistableUriPermission(uri, ACCESS) }
    }

    private companion object {
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

/** Whether a file called [name] is anywhere in [archive]. */
private suspend fun ContentResolver.holds(archive: Uri, name: String): Boolean {
    val folders = ArrayDeque(listOf(rootOf(archive)))
    while (folders.isNotEmpty()) {
        val entries = try {
            listAllEntriesIn(folders.removeFirst())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw ArchiveException(UiText(R.string.cause_archive_not_read), error)
        }
        if (entries.any { it.name == name }) return true
        entries.filter { it.isDirectory }.mapTo(folders) { it.uri }
    }
    return false
}

/**
 * Whether two directories the user has picked are the same, or one lies inside the other, as far as
 * their addresses tell. A location around the archive under another address goes unnoticed. The app
 * does not show the copies there as documents, because it lists only what is in the archive's folders.
 */
private fun ContentResolver.overlap(first: Uri, second: Uri): Boolean {
    if (first.authority != second.authority) return false
    return contains(first, second) || contains(second, first)
}

private fun ContentResolver.contains(outer: Uri, inner: Uri): Boolean {
    val outerId = DocumentsContract.getTreeDocumentId(outer)
    val innerId = DocumentsContract.getTreeDocumentId(inner)
    if (innerId == outerId || innerId.startsWith("${outerId.trimEnd('/')}/")) return true
    return runCatching {
        DocumentsContract.isChildDocument(
            this,
            rootOf(outer),
            rootOf(inner)
        )
    }.getOrDefault(false)
}
