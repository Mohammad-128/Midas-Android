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

        val compiledRegex: Pattern? = if (useRegex) {
            try {
                val flags = if (caseInsensitive) {
                    Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                } else {
                    0
                }
                Pattern.compile(pattern, flags)
            } catch (e: Exception) {
                onError("Invalid Regex pattern: ${e.message}")
                return@withContext
            }
        } else {
            null
        }

        val idGen = AtomicLong(0L)
        val totalMatches = AtomicLong(0L)
        val batchMutex = Mutex()
        var pendingBatch = ArrayList<MatchRow>(100)
        var lastFlushMs = System.currentTimeMillis()
        val batchSize = 100
        val flushIntervalMs = 100L

        suspend fun flushIfNeeded(force: Boolean = false) {
            val toEmit: List<MatchRow>? = batchMutex.withLock {
                val now = System.currentTimeMillis()
                if (pendingBatch.isNotEmpty() && (force || pendingBatch.size >= batchSize || now - lastFlushMs >= flushIntervalMs)) {
                    val copy = pendingBatch
                    pendingBatch = ArrayList(batchSize)
                    lastFlushMs = now
                    copy
                } else {
                    null
                }
            }
            if (toEmit != null) {
                onBatch(toEmit)
            }
        }

        try {
            coroutineScope {
                val jobs = files.map { file ->
                    async(Dispatchers.IO) {
                        contentResolver.openInputStream(file.uri)?.use { stream ->
                            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 131072).use { reader ->
                                var lineNumber = 0
                                var line = reader.readLine()
                                while (line != null && isActive) {
                                    lineNumber++
                                    val cleanLine = if (lineNumber == 1) line.removePrefix("\uFEFF") else line

                                    var matchStart = -1
                                    var matchEnd = -1

                                    if (compiledRegex != null) {
                                        val matcher = compiledRegex.matcher(cleanLine)
                                        if (matcher.find()) {
                                            matchStart = matcher.start()
                                            matchEnd = matcher.end()
                                        }
                                    } else {
                                        val idx = cleanLine.indexOf(pattern, ignoreCase = caseInsensitive)
                                        if (idx >= 0) {
                                            matchStart = idx
                                            matchEnd = idx + pattern.length
                                        }
                                    }

                                    if (matchStart >= 0) {
                                        totalMatches.incrementAndGet()
                                        val row = MatchRow(
                                            id = idGen.incrementAndGet(),
                                            fileName = file.displayName,
                                            fileUri = file.uri.toString(),
                                            lineNumber = lineNumber,
                                            lineText = cleanLine,
                                            matchStart = matchStart,
                                            matchEnd = matchEnd
                                        )
                                        batchMutex.withLock {
                                            pendingBatch.add(row)
                                        }
                                        flushIfNeeded(force = false)
                                    }

                                    line = reader.readLine()
                                }
                            }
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
}
