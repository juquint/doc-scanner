package com.quint.docscanner.backup

import com.quint.docscanner.data.FolderColor
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/**
 * What the data file in a backup location says: whose backup it is, and what the PDFs do not contain
 * themselves. Other phones and programs read this file, so its format must stay readable.
 */
data class BackupData(
    /** Differs between phones and between archives, see [BackupIdentity]. */
    val backupId: String,
    val folders: List<BackupFolder>,
    val documents: List<BackupDocument>,
    /** Copies of documents that were deleted on the phone. Not part of the archive any more. */
    val trash: List<TrashedDocument> = emptyList()
) {
    /** When the file was written, if that is known. Not compared, because it says nothing about the content. */
    var savedAt: Instant? = null

    fun toJson(savedAt: Instant): String = JSONObject()
        .put("format", FORMAT)
        .put("backupId", backupId)
        .put("savedAt", savedAt.toString())
        .put("folders", JSONArray(folders.map { JSONObject().put("name", it.name).put("color", it.color.name) }))
        .put("documents", JSONArray(documents.map { it.toJson() }))
        .put("trash", JSONArray(trash.map { it.toJson() }))
        .toString(2)

    companion object {
        const val FILE_NAME = "docscanner-backup.json"
        private const val FORMAT = 1

        /**
         * Throws a [JSONException] if [json] is damaged, and a [BackupException] if a later version of
         * the app has written it, whose backup must stay as it is.
         */
        fun fromJson(json: String): BackupData {
            val root = JSONObject(json)
            if (root.getInt("format") != FORMAT) throw BackupException(BackupProblem.DATA_NOT_READABLE)
            return BackupData(
                backupId = root.getString("backupId"),
                folders = root.getJSONArray("folders").objects().map { folder ->
                    BackupFolder(
                        folder.getString("name"),
                        FolderColor.of(folder.getString("color"))
                    )
                },
                documents = root.getJSONArray("documents").objects().map(BackupDocument::fromJson),
                // Missing in files from before there was a trash.
                trash = root.optJSONArray("trash")?.objects().orEmpty().map(TrashedDocument::fromJson)
            ).apply { savedAt = runCatching { Instant.parse(root.getString("savedAt")) }.getOrNull() }
        }
    }
}

data class BackupFolder(val name: String, val color: FolderColor)

data class BackupDocument(
    /** The document's id in the database of the phone that made the backup. */
    val id: Long,
    val folder: String,
    val name: String,
    /** Where the PDF is, relative to the data file. It can differ from [folder] and [name]. */
    val path: String,
    val size: Long,
    val documentDate: LocalDate?,
    val kind: String?,
    val sender: String?,
    val addedAt: Long,
    val updatedAt: Long,
    /** When the PDF was last modified on the phone. Null if that is unknown. */
    val fileModifiedAt: Long?,
    /** Whether the PDF at [path] is still an older version, or under an older name, than on the phone. */
    val isOutdated: Boolean = false
) {
    // Putting null leaves the key out.
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("folder", folder)
        .put("name", name)
        .put("path", path)
        .put("size", size)
        .put("documentDate", documentDate?.toString())
        .put("kind", kind)
        .put("sender", sender)
        .put("addedAt", addedAt)
        .put("updatedAt", updatedAt)
        .put("fileModifiedAt", fileModifiedAt)
        .put("outdated", true.takeIf { isOutdated })

    companion object {
        fun fromJson(json: JSONObject) = BackupDocument(
            id = json.getLong("id"),
            folder = json.getString("folder"),
            name = json.getString("name"),
            path = json.getString("path"),
            size = json.getLong("size"),
            documentDate = json.stringOrNull("documentDate")?.let(LocalDate::parse),
            kind = json.stringOrNull("kind"),
            sender = json.stringOrNull("sender"),
            addedAt = json.getLong("addedAt"),
            updatedAt = json.getLong("updatedAt"),
            fileModifiedAt = if (json.isNull("fileModifiedAt")) null else json.getLong("fileModifiedAt"),
            isOutdated = json.optBoolean("outdated")
        )
    }
}

data class TrashedDocument(
    val id: Long,
    /** Folder and name the document had on the phone. */
    val folder: String,
    val name: String,
    val path: String,
    val size: Long,
    val trashedAt: Long
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("folder", folder)
        .put("name", name)
        .put("path", path)
        .put("size", size)
        .put("trashedAt", trashedAt)

    companion object {
        /** The folder in the backup location. Fixed, or a change of language would make a second one. */
        const val FOLDER = "docscanner-trash"

        fun fromJson(json: JSONObject) = TrashedDocument(
            id = json.getLong("id"),
            folder = json.getString("folder"),
            name = json.getString("name"),
            path = json.getString("path"),
            size = json.getLong("size"),
            trashedAt = json.getLong("trashedAt")
        )
    }
}

private fun JSONObject.stringOrNull(key: String) = if (isNull(key)) null else getString(key)

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
