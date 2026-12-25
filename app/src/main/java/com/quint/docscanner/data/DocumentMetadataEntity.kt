package com.quint.docscanner.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo

@Entity(
    tableName = "document_metadata",
    indices = [
        Index(value = ["archiveUri", "documentUri"], unique = true),
        Index(value = ["archiveUri", "folderName"]),
        Index(value = ["archiveUri", "documentDateEpochDay"]),
        Index(value = ["archiveUri", "createdAt"]),
        Index(value = ["archiveUri", "updatedAt"])
    ]
)
data class DocumentMetadataEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val archiveUri: String,
    val documentUri: String,
    val name: String,
    val folderName: String,
    val documentDateEpochDay: Long?,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "1")
    val createdAtFromFile: Boolean,
    val updatedAt: Long,
    val fileLastModifiedAt: Long?,
    val kind: String? = null,
    val sender: String? = null
)
