package com.midas.csvsearch.service

import android.content.ContentResolver
import com.midas.csvsearch.model.MatchRow
import com.midas.csvsearch.model.SelectedCsvFile
import com.midas.csvsearch.util.CsvLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern

data class ColumnFilter(
    val id: Long,
    val columnIndex: Int, // -1 = All Columns, 0..N = specific CSV column
    val query: String
)

class CsvSearchEngine(private val contentResolver: ContentResolver) {

    fun readFirstCsvHeader(files: List<SelectedCsvFile>): List<String> {
        val first = files.firstOrNull() ?: return emptyList()
        return try {
            contentResolver.openInputStream(first.uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 65536).use { reader ->
                    val firstLine = reader.readLine()?.removePrefix("\uFEFF") ?: return emptyList()
                    CsvLine.split(firstLine)
                }
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun search(
        pattern: String,
        filters: List<ColumnFilter>,
        files: List<SelectedCsvFile>,
        caseInsensitive: Boolean,
        useRegex: Boolean,
        onBatch: suspend (List<MatchRow>) -> Unit,
        onFinished: suspend (Int) -> Unit,
        onError: suspend (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val activeFilters = filters.filter { it.query.isNotBlank() }
        val hasMainQuery = pattern.isNotBlank()

        if (!hasMainQuery && activeFilters.isEmpty()) {
            onFinished(0)
            return@withContext
        }
        if (files.isEmpty()) {
            onError("Please choose at least one CSV file to search.")
            return@withContext
        }

        // Build unified list of conditions (main query is treated as an All-Columns condition)
        val allConditions = ArrayList<ColumnFilter>(activeFilters.size + 1)
        if (hasMainQuery) {
            allConditions.add(ColumnFilter(id = -1L, columnIndex = -1, query = pattern))
        }
        allConditions.addAll(activeFilters)

        val compiledRegexMap = HashMap<Int, Pattern>()
        if (useRegex) {
            val flags = if (caseInsensitive) {
                Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
            } else 0
            for (idx in allConditions.indices) {
                val q = allConditions[idx].query
                if (hasRegexMeta(q)) {
                    try {
                        compiledRegexMap[idx] = Pattern.compile(q, flags)
                    } catch (e: Exception) {
                        onError("Invalid Regex pattern \"$q\": ${e.message}")
                        return@withContext
                    }
                }
            }
        }

        // Pick the longest plain-text condition as the ultra-fast byte-level pre-filter
        val preFilterQuery: String? = allConditions
            .mapIndexedNotNull { idx, cond ->
                if (compiledRegexMap.containsKey(idx)) null else cond.query
            }
            .maxByOrNull { it.length }

        val idGen = AtomicLong(0L)
        val totalMatches = AtomicLong(0L)
        val batchMutex = Mutex()
        var pendingBatch = ArrayList<MatchRow>(100)
        var lastFlushMs = System.currentTimeMillis()

        suspend fun flushIfNeeded(force: Boolean = false) {
            val toEmit: List<MatchRow>? = batchMutex.withLock {
                val now = System.currentTimeMillis()
                if (pendingBatch.isNotEmpty() && (force || pendingBatch.size >= 100 || now - lastFlushMs >= 150L)) {
                    val copy = pendingBatch
                    pendingBatch = ArrayList(100)
                    lastFlushMs = now
                    copy
                } else null
            }
            if (toEmit != null) onBatch(toEmit)
        }

        fun evaluateLine(cleanLine: String): Pair<Int, Int>? {
            var fields: List<String>? = null
            var firstStart = -1
            var firstEnd = -1

            for (idx in allConditions.indices) {
                val cond = allConditions[idx]
                val regex = compiledRegexMap[idx]

                val targetText: String = if (cond.columnIndex < 0) {
                    cleanLine
                } else {
                    if (fields == null) fields = CsvLine.split(cleanLine)
                    fields!!.getOrNull(cond.columnIndex) ?: return null
                }

                if (regex != null) {
                    val m = regex.matcher(targetText)
                    if (!m.find()) return null
                    if (firstStart < 0 && cond.columnIndex < 0) {
                        firstStart = m.start()
                        firstEnd = m.end()
                    }
                } else {
                    val found = targetText.indexOf(cond.query, ignoreCase = caseInsensitive)
                    if (found < 0) return null
                    if (firstStart < 0 && cond.columnIndex < 0) {
                        firstStart = found
                        firstEnd = found + cond.query.length
                    }
                }
            }

            return Pair(firstStart.coerceAtLeast(0), firstEnd.coerceAtLeast(0))
        }

        try {
            coroutineScope {
                val jobs = files.map { file ->
                    async(Dispatchers.IO) {
                        if (preFilterQuery != null) {
                            val asciiCaseFold = caseInsensitive && isAscii(preFilterQuery)
                            val needle = (if (asciiCaseFold) preFilterQuery.lowercase() else preFilterQuery)
                                .toByteArray(StandardCharsets.UTF_8)

                            searchFileFastBytes(
                                file = file,
                                needle = needle,
                                asciiCaseFold = asciiCaseFold,
                                isActiveCheck = { isActive },
                                onCandidateLine = { lineNum, text ->
                                    val matchSpan = evaluateLine(text)
                                    if (matchSpan != null) {
                                        totalMatches.incrementAndGet()
                                        val row = MatchRow(
                                            id = idGen.incrementAndGet(),
                                            fileName = file.displayName,
                                            fileUri = file.uri.toString(),
                                            lineNumber = lineNum,
                                            lineText = text,
                                            matchStart = matchSpan.first,
                                            matchEnd = matchSpan.second
                                        )
                                        batchMutex.withLock { pendingBatch.add(row) }
                                        flushIfNeeded(false)
                                    }
                                }
                            )
                        } else {
                            searchFileLineByLine(
                                file = file,
                                isActiveCheck = { isActive },
                                onLine = { lineNum, text ->
                                    val matchSpan = evaluateLine(text)
                                    if (matchSpan != null) {
                                        totalMatches.incrementAndGet()
                                        val row = MatchRow(
                                            id = idGen.incrementAndGet(),
                                            fileName = file.displayName,
                                            fileUri = file.uri.toString(),
                                            lineNumber = lineNum,
                                            lineText = text,
                                            matchStart = matchSpan.first,
                                            matchEnd = matchSpan.second
                                        )
                                        batchMutex.withLock { pendingBatch.add(row) }
                                        flushIfNeeded(false)
                                    }
                                }
                            )
                        }
                    }
                }
                jobs.awaitAll()
            }

            flushIfNeeded(force = true)
            onFinished(totalMatches.toInt())
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            onError("Search failed: ${e.message ?: "Unknown error"}")
        }
    }

    private suspend fun searchFileFastBytes(
        file: SelectedCsvFile,
        needle: ByteArray,
        asciiCaseFold: Boolean,
        isActiveCheck: () -> Boolean,
        onCandidateLine: suspend (Int, String) -> Unit
    ) {
        if (needle.isEmpty()) return
        val bufSize = 1024 * 1024
        val buffer = ByteArray(bufSize)
        var leftover = ByteArray(0)
        var lineNumber = 0

        contentResolver.openInputStream(file.uri)?.use { raw ->
            BufferedInputStream(raw, bufSize).use { input ->
                while (isActiveCheck()) {
                    val read = input.read(buffer)
                    if (read == -1) break

                    val data: ByteArray
                    val dataLen: Int
                    if (leftover.isEmpty()) {
                        data = buffer
                        dataLen = read
                    } else {
                        data = ByteArray(leftover.size + read)
                        System.arraycopy(leftover, 0, data, 0, leftover.size)
                        System.arraycopy(buffer, 0, data, leftover.size, read)
                        dataLen = data.size
                        leftover = ByteArray(0)
                    }

                    var lineStart = 0
                    var i = 0
                    while (i < dataLen) {
                        if (data[i] == 10.toByte()) {
                            lineNumber++
                            val lineEnd = if (i > lineStart && data[i - 1] == 13.toByte()) i - 1 else i
                            val lineLen = lineEnd - lineStart
                            if (lineLen >= needle.size && containsBytes(data, lineStart, lineEnd, needle, asciiCaseFold)) {
                                val text = String(data, lineStart, lineLen, StandardCharsets.UTF_8)
                                    .let { if (lineNumber == 1) it.removePrefix("\uFEFF") else it }
                                onCandidateLine(lineNumber, text)
                            }
                            lineStart = i + 1
                        }
                        i++
                    }

                    if (lineStart < dataLen) {
                        leftover = data.copyOfRange(lineStart, dataLen)
                    }
                }

                if (leftover.isNotEmpty() && isActiveCheck()) {
                    lineNumber++
                    val end = if (leftover.last() == 13.toByte()) leftover.size - 1 else leftover.size
                    if (end >= needle.size && containsBytes(leftover, 0, end, needle, asciiCaseFold)) {
                        val text = String(leftover, 0, end, StandardCharsets.UTF_8)
                            .let { if (lineNumber == 1) it.removePrefix("\uFEFF") else it }
                        onCandidateLine(lineNumber, text)
                    }
                }
            }
        }
    }

    private suspend fun searchFileLineByLine(
        file: SelectedCsvFile,
        isActiveCheck: () -> Boolean,
        onLine: suspend (Int, String) -> Unit
    ) {
        contentResolver.openInputStream(file.uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 512 * 1024).use { reader ->
                var lineNumber = 0
                var line = reader.readLine()
                while (line != null && isActiveCheck()) {
                    lineNumber++
                    val clean = if (lineNumber == 1) line.removePrefix("\uFEFF") else line
                    onLine(lineNumber, clean)
                    line = reader.readLine()
                }
            }
        }
    }

    private fun containsBytes(
        data: ByteArray,
        start: Int,
        end: Int,
        needle: ByteArray,
        asciiCaseFold: Boolean
    ): Boolean {
        val nLen = needle.size
        val limit = end - nLen
        val first = needle[0]

        var i = start
        if (!asciiCaseFold) {
            while (i <= limit) {
                if (data[i] == first) {
                    var j = 1
                    while (j < nLen && data[i + j] == needle[j]) j++
                    if (j == nLen) return true
                }
                i++
            }
        } else {
            while (i <= limit) {
                if (toLowerAscii(data[i]) == first) {
                    var j = 1
                    while (j < nLen && toLowerAscii(data[i + j]) == needle[j]) j++
                    if (j == nLen) return true
                }
                i++
            }
        }
        return false
    }

    private fun toLowerAscii(b: Byte): Byte {
        val v = b.toInt()
        return if (v in 65..90) (v + 32).toByte() else b
    }

    private fun isAscii(s: String): Boolean {
        for (c in s) if (c.code > 127) return false
        return true
    }

    private fun hasRegexMeta(s: String): Boolean {
        for (c in s) {
            if (c in ".^$*+?()[]{}\\|") return true
        }
        return false
    }
}
