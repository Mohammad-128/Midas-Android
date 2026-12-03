package com.midas.csvsearch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.midas.csvsearch.model.MatchRow
import com.midas.csvsearch.ui.MidasViewModel
import com.midas.csvsearch.ui.ViewMode
import com.midas.csvsearch.ui.theme.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MidasTheme {
                MidasAppScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MidasAppScreen(vm: MidasViewModel = viewModel()) {
    val configuration = LocalConfiguration.current
    val isWideScreen = configuration.screenWidthDp >= 600

    LaunchedEffect(isWideScreen) {
        vm.viewMode = if (isWideScreen) ViewMode.TABLE else ViewMode.CARDS
    }

    var showAboutDialog by remember { mutableStateOf(false) }
    var detailRow by remember { mutableStateOf<MatchRow?>(null) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.addFiles(uris)
        }
    }

    val exportCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            vm.exportResultsToUri(uri)
        }
    }

    Scaffold(
        containerColor = MidasBackground,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MidasBlue,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Midas", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            vm.viewMode = if (vm.viewMode == ViewMode.TABLE) ViewMode.CARDS else ViewMode.TABLE
                        }
                    ) {
                        Icon(
                            imageVector = if (vm.viewMode == ViewMode.TABLE) Icons.Default.ViewAgenda else Icons.Default.TableChart,
                            contentDescription = "Switch View Mode"
                        )
                    }
                    IconButton(onClick = { vm.copySelectedRow() }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy Current Row")
                    }
                    IconButton(
                        onClick = {
                            if (vm.results.isEmpty()) {
                                vm.infoMessage = "There are no search results to export."
                            } else {
                                exportCsvLauncher.launch("Midas_Export.csv")
                            }
                        }
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = "Export as CSV")
                    }
                    IconButton(onClick = { showAboutDialog = true }) {
                        Icon(Icons.Default.Info, contentDescription = "About Midas")
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MidasBackground,
                border = BorderStroke(1.dp, MidasBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = vm.statusText,
                        fontSize = 12.sp,
                        color = MidasTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (vm.isSearching) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MidasBlue
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            SearchControlCard(
                vm = vm,
                isWideScreen = isWideScreen,
                onChooseFiles = {
                    filePickerLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
                }
            )

            Spacer(Modifier.height(10.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(8.dp),
                color = MidasCard,
                border = BorderStroke(1.dp, MidasBorder)
            ) {
                if (vm.results.isEmpty()) {
                    EmptyResultsPlaceholder(hasFiles = vm.selectedFiles.isNotEmpty(), isSearching = vm.isSearching)
                } else if (vm.viewMode == ViewMode.TABLE) {
                    ResultsTableView(
                        vm = vm,
                        onRowTap = { row ->
                            vm.selectedRowId = row.id
                            detailRow = row
                        }
                    )
                } else {
                    ResultsCardsView(vm = vm)
                }
            }
        }
    }

    detailRow?.let { row ->
        RowDetailsDialog(
            row = row,
            vm = vm,
            onDismiss = { detailRow = null }
        )
    }

    if (showAboutDialog) {
        AboutMidasDialog(onDismiss = { showAboutDialog = false })
    }

    vm.errorMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.errorMessage = null },
            title = { Text("Midas Error", fontWeight = FontWeight.SemiBold) },
            text = { Text(msg) },
            confirmButton = {
                Button(onClick = { vm.errorMessage = null }) { Text("OK") }
            }
        )
    }

    vm.infoMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.infoMessage = null },
            title = { Text("Midas", fontWeight = FontWeight.SemiBold) },
            text = { Text(msg) },
            confirmButton = {
                Button(onClick = { vm.infoMessage = null }) { Text("OK") }
            }
        )
    }
}

@Composable
private fun SearchControlCard(
    vm: MidasViewModel,
    isWideScreen: Boolean,
    onChooseFiles: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MidasCard,
        border = BorderStroke(1.dp, MidasBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (isWideScreen) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onChooseFiles, shape = RoundedCornerShape(6.dp)) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Choose Files…")
                    }
                    OutlinedButton(onClick = { vm.clearSelection() }, shape = RoundedCornerShape(6.dp)) {
                        Text("Clear")
                    }
                    OutlinedTextField(
                        value = vm.searchQuery,
                        onValueChange = { vm.searchQuery = it },
                        placeholder = { Text("Search pattern or regex…") },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.startSearch() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { if (vm.isSearching) vm.cancelSearch() else vm.startSearch() },
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (vm.isSearching) Color(0xFFC62828) else MidasBlue
                        )
                    ) {
                        Text(if (vm.isSearching) "Stop" else "Search", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onChooseFiles,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Choose CSV…", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { vm.clearSelection() },
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text("Clear")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = vm.searchQuery,
                        onValueChange = { vm.searchQuery = it },
                        placeholder = { Text("Search CSV…") },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.startSearch() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { if (vm.isSearching) vm.cancelSearch() else vm.startSearch() },
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (vm.isSearching) Color(0xFFC62828) else MidasBlue
                        )
                    ) {
                        Text(if (vm.isSearching) "Stop" else "Search", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val pathsSummary = when (vm.selectedFiles.size) {
                    0 -> "No files selected"
                    1 -> "File: ${vm.selectedFiles[0].displayName}"
                    else -> "Searching ${vm.selectedFiles.size} selected CSV files"
                }
                Text(
                    text = pathsSummary,
                    fontSize = 12.sp,
                    color = MidasTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = vm.useRegex,
                        onClick = { vm.useRegex = !vm.useRegex },
                        label = { Text("Regex", fontSize = 12.sp) }
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = vm.ignoreCase,
                        onClick = { vm.ignoreCase = !vm.ignoreCase },
                        label = { Text("Ignore case", fontSize = 12.sp) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultsTableView(
    vm: MidasViewModel,
    onRowTap: (MatchRow) -> Unit
) {
    val hScroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize()) {
        // Clickable Sortable Table Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(hScroll)
                .background(MidasHeaderBg)
                .border(0.5.dp, MidasBorder)
        ) {
            SortableHeaderCell(
                title = "File",
                widthDp = 160,
                isSorted = vm.sortColumnIndex == -2,
                ascending = vm.sortAscending,
                onClick = { vm.sortByColumn(-2) }
            )
            SortableHeaderCell(
                title = "Line",
                widthDp = 70,
                isSorted = vm.sortColumnIndex == -1,
                ascending = vm.sortAscending,
                onClick = { vm.sortByColumn(-1) }
            )
            for (i in 0 until vm.maxFieldCount) {
                SortableHeaderCell(
                    title = vm.columnTitle(i),
                    widthDp = 150,
                    isSorted = vm.sortColumnIndex == i,
                    ascending = vm.sortAscending,
                    onClick = { vm.sortByColumn(i) }
                )
            }
        }

        // Table Rows (tap any row to open full details modal)
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(vm.results, key = { _, row -> row.id }) { idx, row ->
                val isSelected = vm.selectedRowId == row.id
                val bg = when {
                    isSelected -> MidasBlueLight
                    idx % 2 == 1 -> MidasRowAlt
                    else -> MidasCard
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(hScroll)
                        .background(bg)
                        .clickable { onRowTap(row) }
                        .border(0.5.dp, Color(0xFFF0F0F0))
                ) {
                    TableCell(row.fileName, widthDp = 160, mono = true)
                    TableCell(row.lineNumber.toString(), widthDp = 70, mono = true)
                    for (i in 0 until vm.maxFieldCount) {
                        TableCell(row.fields.getOrElse(i) { "" }, widthDp = 150, mono = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun SortableHeaderCell(
    title: String,
    widthDp: Int,
    isSorted: Boolean,
    ascending: Boolean,
    onClick: () -> Unit
) {
    val indicator = when {
        !isSorted -> ""
        ascending -> " ▲"
        else -> " ▼"
    }
    Row(
        modifier = Modifier
            .width(widthDp.dp)
            .clickable(onClick = onClick)
            .background(if (isSorted) MidasBlueLight else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title + indicator,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isSorted) MidasBlue else MidasTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TableCell(
    text: String,
    widthDp: Int,
    mono: Boolean = false
) {
    Text(
        text = text,
        modifier = Modifier
            .width(widthDp.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        fontSize = 13.sp,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        color = MidasTextPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun RowDetailsDialog(
    row: MatchRow,
    vm: MidasViewModel,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Row Details", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(
                    text = "${row.fileName}  •  Line ${row.lineNumber}",
                    fontSize = 12.sp,
                    color = MidasBlue
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.fields.forEachIndexed { colIndex, value ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(6.dp),
                        color = MidasBackground,
                        border = BorderStroke(1.dp, MidasBorder)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Text(
                                text = vm.columnTitle(colIndex),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MidasTextSecondary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = value.ifBlank { "—" },
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MidasTextPrimary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Close")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = {
                vm.copyRow(row)
                onDismiss()
            }) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy Row")
            }
        }
    )
}

@Composable
private fun ResultsCardsView(vm: MidasViewModel) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(vm.results, key = { _, row -> row.id }) { _, row ->
            val isSelected = vm.selectedRowId == row.id
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { vm.selectedRowId = row.id },
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) MidasBlueLight else MidasCard,
                border = BorderStroke(1.dp, if (isSelected) MidasBlue else MidasBorder)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${row.fileName}  •  Line ${row.lineNumber}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MidasBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { vm.copyRow(row) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "Copy Row",
                                modifier = Modifier.size(16.dp),
                                tint = MidasTextSecondary
                            )
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = Color(0xFFEEEEEE))
                    row.fields.forEachIndexed { colIndex, value ->
                        if (value.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${vm.columnTitle(colIndex)}: ",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MidasTextSecondary
                                )
                                Text(
                                    text = value,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MidasTextPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyResultsPlaceholder(hasFiles: Boolean, isSearching: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                imageVector = if (hasFiles) Icons.Default.ManageSearch else Icons.Default.UploadFile,
                contentDescription = null,
                tint = MidasBlue.copy(alpha = 0.6f),
                modifier = Modifier.size(48.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    isSearching -> "Searching CSV datasets…"
                    !hasFiles -> "Tap 'Choose CSV…' to select one or more company CSV files"
                    else -> "Enter a keyword or Regex and tap Search"
                },
                color = MidasTextSecondary,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun AboutMidasDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Midas", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("Version 1.0.0 (Android)", fontSize = 12.sp, color = MidasTextSecondary)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Midas is a high-performance mobile database & text search engine designed for rapid querying of CSV datasets and structured files.",
                    fontSize = 13.sp
                )
                Text("Midas Core Engine Features:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("• Fast byte-level multi-threaded search engine for large CSV files.", fontSize = 12.sp, color = MidasTextSecondary)
                Text("• Responsive Card & Sortable Table views with full row detail modal.", fontSize = 12.sp, color = MidasTextSecondary)
                Text("• Regex & Fixed-String search, Clipboard copy, and UTF-8 CSV export.", fontSize = 12.sp, color = MidasTextSecondary)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("OK")
            }
        }
    )
}
