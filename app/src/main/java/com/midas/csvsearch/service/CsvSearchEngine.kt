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
        files: List<SelectedCsvFile>,
        caseInsensitive: Boolean,
        useRegex: Boolean,
        onBatch: suspend (List<MatchRow>) -> Unit,
        onFinished: suspend (Int) -> Unit,
        onError: suspend (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (pattern.isBlank()) {
            onFinished(0)
            return@withContext
        }
        if (files.isEmpty()) {
            onError("Please choose at least one CSV file to search.")
            return@withContext
        }

        // If regex is checked but pattern has no regex metacharacters, use fast byte search
        val effectivelyRegex = useRegex && hasRegexMeta(pattern)

        val compiledRegex: Pattern? = if (effectivelyRegex) {
            try {
                val flags = if (caseInsensitive) {
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                } else 0
                Pattern.compile(pattern, flags)
            } catch (e: Exception) {
                onError("Invalid Regex pattern: ${e.message}")
                return@withContext
            }
        } else null

        val needleBytes = if (!effectivelyRegex) {
            val p = if (caseInsensitive && isAscii(pattern)) pattern.lowercase() else pattern
            p.toByteArray(StandardCharsets.UTF_8)
        } else ByteArray(0)
        val asciiCaseFold = !effectivelyRegex && caseInsensitive && isAscii(pattern)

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

        try {
            coroutineScope {
                val jobs = files.map { file ->
                    async(Dispatchers.IO) {
                        if (!effectivelyRegex) {
                            searchFileFastBytes(
                                file = file,
                                needle = needleBytes,
                                asciiCaseFold = asciiCaseFold,
                                pattern = pattern,
                                caseInsensitive = caseInsensitive,
                                isActiveCheck = { isActive },
                                onMatch = { lineNum, lineText, start, end ->
                                    totalMatches.incrementAndGet()
                                    val row = MatchRow(
                                        id = idGen.incrementAndGet(),
                                        fileName = file.displayName,
                                        fileUri = file.uri.toString(),
                                        lineNumber = lineNum,
                                        lineText = lineText,
                                        matchStart = start,
                                        matchEnd = end
                                    )
                                    batchMutex.withLock { pendingBatch.add(row) }
                                    flushIfNeeded(false)
                                }
                            )
                        } else {
                            searchFileRegex(
                                file = file,
                                regex = compiledRegex!!,
                                isActiveCheck = { isActive },
                                onMatch = { lineNum, lineText, start, end ->
                                    totalMatches.incrementAndGet()
                                    val row = MatchRow(
                                        id = idGen.incrementAndGet(),
                                        fileName = file.displayName,
                                        fileUri = file.uri.toString(),
                                        lineNumber = lineNum,
                                        lineText = lineText,
                                        matchStart = start,
                                        matchEnd = end
                                    )
                                    batchMutex.withLock { pendingBatch.add(row) }
                                    flushIfNeeded(false)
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
        pattern: String,
        caseInsensitive: Boolean,
        isActiveCheck: () -> Boolean,
        onMatch: suspend (Int, String, Int, Int) -> Unit
    ) {
        if (needle.isEmpty()) return
        val bufSize = 1024 * 1024 // 1 MB chunk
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
                        if (data[i] == 10.toByte()) { // '\n'
                            lineNumber++
                            val lineEnd = if (i > lineStart && data[i - 1] == 13.toByte()) i - 1 else i
                            val lineLen = lineEnd - lineStart
                            if (lineLen >= needle.size && containsBytes(data, lineStart, lineEnd, needle, asciiCaseFold)) {
                                val text = String(data, lineStart, lineLen, StandardCharsets.UTF_8)
                                    .let { if (lineNumber == 1) it.removePrefix("\uFEFF") else it }
                                val idx = text.indexOf(pattern, ignoreCase = caseInsensitive).coerceAtLeast(0)
                                onMatch(lineNumber, text, idx, (idx + pattern.length).coerceAtMost(text.length))
                            }
                            lineStart = i + 1
                        }
                        i++
                    }

                    if (lineStart < dataLen) {
                        leftover = data.copyOfRange(lineStart, dataLen)
                    }
                }

                // Process final line without trailing newline
                if (leftover.isNotEmpty() && isActiveCheck()) {
                    lineNumber++
                    val end = if (leftover.last() == 13.toByte()) leftover.size - 1 else leftover.size
                    if (end >= needle.size && containsBytes(leftover, 0, end, needle, asciiCaseFold)) {
                        val text = String(leftover, 0, end, StandardCharsets.UTF_8)
                            .let { if (lineNumber == 1) it.removePrefix("\uFEFF") else it }
                        val idx = text.indexOf(pattern, ignoreCase = caseInsensitive).coerceAtLeast(0)
                        onMatch(lineNumber, text, idx, (idx + pattern.length).coerceAtMost(text.length))
                    }
                }
            }
        }
    }

    private suspend fun searchFileRegex(
        file: SelectedCsvFile,
        regex: Pattern,
        isActiveCheck: () -> Boolean,
        onMatch: suspend (Int, String, Int, Int) -> Unit
    ) {
        contentResolver.openInputStream(file.uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 512 * 1024).use { reader ->
                var lineNumber = 0
                var line = reader.readLine()
                while (line != null && isActiveCheck()) {
                    lineNumber++
                    val clean = if (lineNumber == 1) line.removePrefix("\uFEFF") else line
                    val matcher = regex.matcher(clean)
                    if (matcher.find()) {
                        onMatch(lineNumber, clean, matcher.start(), matcher.end())
                    }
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
