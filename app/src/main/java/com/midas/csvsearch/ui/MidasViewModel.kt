package com.midas.csvsearch.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.midas.csvsearch.model.MatchRow
import com.midas.csvsearch.model.SelectedCsvFile
import com.midas.csvsearch.service.ColumnFilter
import com.midas.csvsearch.service.CsvSearchEngine
import com.midas.csvsearch.util.CsvLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets

enum class ViewMode { TABLE, CARDS }

class MidasViewModel(application: Application) : AndroidViewModel(application) {
    private val engine = CsvSearchEngine(application.contentResolver)
    private var searchJob: Job? = null
    private var nextFilterId = 1L

    val selectedFiles = mutableStateListOf<SelectedCsvFile>()
    val results = mutableStateListOf<MatchRow>()
    val columnFilters = mutableStateListOf<ColumnFilter>()

    var headerNames by mutableStateOf<List<String>>(emptyList())
        private set
    var maxFieldCount by mutableStateOf(0)
        private set

    var searchQuery by mutableStateOf("")
    var useRegex by mutableStateOf(false)
    var ignoreCase by mutableStateOf(true)
    var isSearching by mutableStateOf(false)
        private set
    var statusText by mutableStateOf("Midas Ready.")
        private set
    var selectedRowId by mutableStateOf<Long?>(null)
    var viewMode by mutableStateOf(ViewMode.CARDS)
    var errorMessage by mutableStateOf<String?>(null)
    var infoMessage by mutableStateOf<String?>(null)

    var sortColumnIndex by mutableStateOf<Int?>(null)
        private set
    var sortAscending by mutableStateOf(true)
        private set

    val selectedRow: MatchRow?
        get() = results.firstOrNull { it.id == selectedRowId }

    fun addColumnFilter() {
        val defaultCol = if (headerNames.isNotEmpty()) 0 else -1
        columnFilters.add(ColumnFilter(id = nextFilterId++, columnIndex = defaultCol, query = ""))
    }

    fun updateFilterColumn(id: Long, newColumnIndex: Int) {
        val idx = columnFilters.indexOfFirst { it.id == id }
        if (idx >= 0) {
            columnFilters[idx] = columnFilters[idx].copy(columnIndex = newColumnIndex)
        }
    }

    fun updateFilterQuery(id: Long, newQuery: String) {
        val idx = columnFilters.indexOfFirst { it.id == id }
        if (idx >= 0) {
            columnFilters[idx] = columnFilters[idx].copy(query = newQuery)
        }
    }

    fun removeColumnFilter(id: Long) {
        columnFilters.removeAll { it.id == id }
    }

    fun sortByColumn(colIndex: Int) {
        if (results.isEmpty()) return

        if (sortColumnIndex == colIndex) {
            sortAscending = !sortAscending
        } else {
            sortColumnIndex = colIndex
            sortAscending = true
        }

        val asc = sortAscending
        val sorted = results.sortedWith { a, b ->
            val cmp = when (colIndex) {
                -2 -> a.fileName.compareTo(b.fileName, ignoreCase = true)
                -1 -> a.lineNumber.compareTo(b.lineNumber)
                else -> {
                    val va = a.fields.getOrElse(colIndex) { "" }.trim()
                    val vb = b.fields.getOrElse(colIndex) { "" }.trim()
                    val na = va.toDoubleOrNull()
                    val nb = vb.toDoubleOrNull()
                    if (na != null && nb != null) {
                        na.compareTo(nb)
                    } else {
                        va.compareTo(vb, ignoreCase = true)
                    }
                }
            }
            if (asc) cmp else -cmp
        }

        results.clear()
        results.addAll(sorted)

        val colLabel = when (colIndex) {
            -2 -> "File"
            -1 -> "Line"
            else -> columnTitle(colIndex)
        }
        statusText = "Sorted by $colLabel (${if (asc) "A→Z" else "Z→A"})."
    }

    fun addFiles(uris: List<Uri>) {
        val resolver = getApplication<Application>().contentResolver
        for (uri in uris) {
            try {
                resolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            if (selectedFiles.none { it.uri == uri }) {
                val name = resolveDisplayName(uri)
                selectedFiles.add(SelectedCsvFile(uri, name))
            }
        }
        // Immediately load headers so column filter dropdowns show real column names
        val snapshot = selectedFiles.toList()
        viewModelScope.launch(Dispatchers.IO) {
            val headers = engine.readFirstCsvHeader(snapshot)
            withContext(Dispatchers.Main) {
                headerNames = headers
            }
        }
        statusText = when (selectedFiles.size) {
            0 -> "Midas Ready."
            1 -> "Selected: ${selectedFiles[0].displayName}"
            else -> "${selectedFiles.size} CSV files selected."
        }
    }

    fun clearSelection() {
        cancelSearch()
        selectedFiles.clear()
        results.clear()
        columnFilters.clear()
        headerNames = emptyList()
        maxFieldCount = 0
        selectedRowId = null
        sortColumnIndex = null
        statusText = "Selection cleared. Choose CSV files to search."
    }

    fun startSearch() {
        cancelSearch()
        results.clear()
        selectedRowId = null
        sortColumnIndex = null
        maxFieldCount = 0
        if (headerNames.isEmpty()) {
            headerNames = engine.readFirstCsvHeader(selectedFiles.toList())
        }
        isSearching = true
        statusText = "Midas Searching…"

        val query = searchQuery
        val filtersSnapshot = columnFilters.toList()
        val filesSnapshot = selectedFiles.toList()
        val ci = ignoreCase
        val rx = useRegex

        searchJob = viewModelScope.launch {
            engine.search(
                pattern = query,
                filters = filtersSnapshot,
                files = filesSnapshot,
                caseInsensitive = ci,
                useRegex = rx,
                onBatch = { batch ->
                    withContext(Dispatchers.Main) {
                        var maxCols = maxFieldCount
                        for (row in batch) {
                            if (row.fields.size > maxCols) maxCols = row.fields.size
                        }
                        maxFieldCount = maxCols
                        results.addAll(batch)
                        statusText = "Midas: ${results.size} match(es) so far…"
                    }
                },
                onFinished = { total ->
                    withContext(Dispatchers.Main) {
                        isSearching = false
                        statusText = if (total == 0) {
                            "Midas: No matches found."
                        } else {
                            "Midas: $total match(es) found."
                        }
                    }
                },
                onError = { msg ->
                    withContext(Dispatchers.Main) {
                        isSearching = false
                        errorMessage = msg
                        statusText = "Midas Search failed."
                    }
                }
            )
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        if (isSearching) {
            isSearching = false
            statusText = "Midas: Search cancelled (${results.size} match(es))."
        }
    }

    fun copySelectedRow() {
        val row = selectedRow
        if (row == null) {
            infoMessage = "Please tap a result row first."
            return
        }
        copyToClipboard("Midas Row", row.toTabSeparatedRow())
        statusText = "Midas: Copied selected row to clipboard."
    }

    fun copyRow(row: MatchRow) {
        copyToClipboard("Midas Row", row.toTabSeparatedRow())
        statusText = "Midas: Copied row #${row.lineNumber} to clipboard."
    }

    fun exportResultsToUri(uri: Uri) {
        if (results.isEmpty()) {
            infoMessage = "There are no search results to export."
            return
        }
        val rowsSnapshot = results.toList()
        val headersSnapshot = headerNames
        val maxCols = maxFieldCount

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val resolver = getApplication<Application>().contentResolver
                resolver.openOutputStream(uri)?.use { out ->
                    OutputStreamWriter(out, StandardCharsets.UTF_8).use { writer ->
                        writer.write("\uFEFF")

                        val headerCols = ArrayList<String>(maxCols + 2)
                        headerCols.add("File")
                        headerCols.add("Line")
                        for (i in 0 until maxCols) {
                            val title = headersSnapshot.getOrNull(i)?.takeIf { it.isNotBlank() }
                                ?: "Field_${i + 1}"
                            headerCols.add(title)
                        }
                        writer.write(headerCols.joinToString(",") { CsvLine.escapeField(it) })
                        writer.write("\r\n")

                        for (row in rowsSnapshot) {
                            val vals = ArrayList<String>(maxCols + 2)
                            vals.add(row.fileName)
                            vals.add(row.lineNumber.toString())
                            for (i in 0 until maxCols) {
                                vals.add(row.fields.getOrElse(i) { "" })
                            }
                            writer.write(vals.joinToString(",") { CsvLine.escapeField(it) })
                            writer.write("\r\n")
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    statusText = "Midas: Exported ${rowsSnapshot.size} row(s) to CSV."
                    infoMessage = "Successfully exported ${rowsSnapshot.size} row(s)."
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    errorMessage = "Failed to export CSV: ${e.message}"
                }
            }
        }
    }

    fun columnTitle(index: Int): String {
        if (index < 0) return "All Columns"
        return headerNames.getOrNull(index)?.takeIf { it.isNotBlank() }
            ?: "Field ${index + 1}"
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun resolveDisplayName(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment ?: "database.csv"
    }
}
