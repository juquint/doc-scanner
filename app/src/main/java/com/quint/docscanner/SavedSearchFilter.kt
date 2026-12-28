package com.quint.docscanner

import android.os.Bundle
import androidx.core.os.bundleOf
import java.time.LocalDate

private const val QUERY = "query"
private const val FOLDER = "folder"
private const val DATE_FIELD = "date_field"
private const val DATE_FROM = "date_from"
private const val DATE_UNTIL = "date_until"
private const val SORT_ORDER = "sort_order"
private const val KINDS = "kinds"
private const val SENDERS = "senders"

/** To have the search again after Android has ended the app. */
fun DocumentSearchFilter.toBundle(): Bundle = bundleOf(
    QUERY to query,
    FOLDER to folderName,
    DATE_FIELD to dateFilter?.field?.name,
    DATE_FROM to dateFilter?.from?.toEpochDay(),
    DATE_UNTIL to dateFilter?.untilExclusive?.toEpochDay(),
    SORT_ORDER to sortOrder.name,
    KINDS to ArrayList(kinds.values),
    SENDERS to ArrayList(senders.values)
)

/** Null if [bundle] is empty. What another version of the app has stored and this one does not know is left out. */
fun searchFilterFrom(bundle: Bundle) = if (bundle.isEmpty) null else DocumentSearchFilter(
    query = bundle.getString(QUERY).orEmpty(),
    folderName = bundle.getString(FOLDER),
    dateFilter = DocumentDateField.entries.find { it.name == bundle.getString(DATE_FIELD) }?.let {
        DocumentDateFilter(
            field = it,
            from = LocalDate.ofEpochDay(bundle.getLong(DATE_FROM)),
            untilExclusive = LocalDate.ofEpochDay(bundle.getLong(DATE_UNTIL))
        )
    },
    sortOrder = DocumentSortOrder.entries.find { it.name == bundle.getString(SORT_ORDER) }
        ?: DocumentSortOrder.FILE_NEWEST,
    kinds = DetailFilter(bundle.getStringArrayList(KINDS).orEmpty().toList<String?>()),
    senders = DetailFilter(bundle.getStringArrayList(SENDERS).orEmpty().toList<String?>())
)
