package com.quint.docscanner.data

import androidx.room.Entity

@Entity(
    tableName = "folder_metadata",
    primaryKeys = ["archiveUri", "folderName"]
)
data class FolderMetadataEntity(
    val archiveUri: String,
    val folderName: String,
    val color: String
)
