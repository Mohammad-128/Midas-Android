package com.midas.csvsearch.model

import android.net.Uri
import com.midas.csvsearch.util.CsvLine

data class SelectedCsvFile(
    val uri: Uri,
    val displayName: String
)

data class MatchRow(
    val id: Long,
    val fileName: String,
    val fileUri: String,
    val lineNumber: Int,
    val lineText: String,
    val matchStart: Int,
    val matchEnd: Int,
    val fields: List<String> = CsvLine.split(lineText)
) {
    val matchedText: String
        get() = if (matchStart in 0..matchEnd && matchEnd <= lineText.length) {
            lineText.substring(matchStart, matchEnd)
        } else {
            ""
        }

    fun toTabSeparatedRow(): String {
        val all = ArrayList<String>(fields.size + 2)
        all.add(fileName)
        all.add(lineNumber.toString())
        all.addAll(fields)
        return all.joinToString("\t")
    }
}
