@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.folderpruner.ui.screen

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.folderpruner.domain.model.DuplicateGroup
import com.example.folderpruner.domain.model.GroupType
import com.example.folderpruner.domain.pipeline.FileCategory
import com.example.folderpruner.domain.pipeline.SortOrder
import com.example.folderpruner.domain.pipeline.filterGroups
import com.example.folderpruner.ui.util.formatBytes
import com.example.folderpruner.ui.viewmodel.Phase
import com.example.folderpruner.ui.viewmodel.ScanViewModel
import com.example.folderpruner.ui.viewmodel.UiState
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun PrunerApp(viewModel: ScanViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var confirm by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.scan(uri)
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissMessage()
        }
    }
    BackHandler(enabled = state.phase != Phase.HOME) { if (!state.deleting) viewModel.goHome() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.phase == Phase.REVIEW) "Review files" else "Folder Pruner") },
                navigationIcon = {
                    if (state.phase != Phase.HOME) {
                        IconButton(onClick = viewModel::goHome, enabled = !state.deleting) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (state.phase == Phase.REVIEW && state.groups.isNotEmpty()) {
                BottomBar(state) { confirm = true }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val body = Modifier.padding(padding).fillMaxSize()
        when (state.phase) {
            Phase.HOME -> Centered(body) {
                Text("Free up space safely", style = MaterialTheme.typography.headlineMedium)
                Text("Pick a folder. You review every file, and nothing is deleted until you confirm.", textAlign = TextAlign.Center)
                Row(
                    Modifier.toggleable(state.includeSubfolders, role = Role.Switch, onValueChange = viewModel::setIncludeSubfolders).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Include subfolders")
                    Spacer(Modifier.width(16.dp))
                    Switch(checked = state.includeSubfolders, onCheckedChange = null)
                }
                Button(onClick = {
                    try {
                        picker.launch(null)
                    } catch (e: ActivityNotFoundException) {
                        viewModel.showMessage("No file manager found on this device")
                    }
                }) { Text("Choose folder") }
                Text(
                    "Android may not allow the whole Download folder or storage root. Pick a folder inside it.",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
            Phase.SCANNING -> Centered(body) {
                Text(state.status, style = MaterialTheme.typography.titleMedium)
                val p = state.progress
                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                Text("${state.filesScanned} files found")
                OutlinedButton(onClick = viewModel::goHome) { Text("Cancel") }
            }
            Phase.REVIEW -> if (state.groups.isEmpty()) {
                Centered(body) {
                    Text("All tidy", style = MaterialTheme.typography.headlineMedium)
                    Text("No duplicates or older versions left. Files checked: ${state.filesScanned}", textAlign = TextAlign.Center)
                    Button(onClick = viewModel::goHome) { Text("Scan another folder") }
                }
            } else {
                Review(state, viewModel, body)
            }
        }
    }

    if (confirm) {
        val chosen = state.selectedFiles
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${chosen.size} file(s)?") },
            text = { Text("This frees ${formatBytes(chosen.sumOf { it.sizeBytes })}. Deleted files can't be recovered from this app.") },
            confirmButton = {
                TextButton(onClick = { confirm = false; viewModel.deleteSelected() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

@Composable
private fun BottomBar(state: UiState, onDelete: () -> Unit) {
    val chosen = state.selectedFiles
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.deleting) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("${chosen.size} selected, ${formatBytes(chosen.sumOf { it.sizeBytes })}")
            Button(onClick = onDelete, enabled = chosen.isNotEmpty() && !state.deleting, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.deleting) "Deleting" else "Delete selected")
            }
        }
    }
}

@Composable
private fun Review(state: UiState, viewModel: ScanViewModel, modifier: Modifier) {
    var type by remember { mutableStateOf<GroupType?>(null) }
    var category by remember { mutableStateOf<FileCategory?>(null) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(SortOrder.BIGGEST) }
    val shown = filterGroups(state.groups, type, category, query, sort)
    val present = state.groups.flatMap { g -> g.rankedFiles.map { FileCategory.of(it.entry.extension) } }.toSet()
    // A category can vanish after deleting; don't stay stuck on an empty filter.
    if (category != null && category !in present) category = null
    val visible = shown.flatMap { g -> g.rankedFiles.map { it.entry.uri } }.toSet()
    val hidden = state.selected.count { it !in visible }

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search file or folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ChipRow(listOf<Pair<FileCategory?, String>>(null to "All types") + FileCategory.values().filter { it in present }.map { it to it.label }, category) { category = it }
                ChipRow(listOf(null to "All matches", GroupType.EXACT_DUPLICATE to "Exact copies", GroupType.OLDER_VERSION to "Older versions"), type) { type = it }
                Text("Sort by", style = MaterialTheme.typography.labelMedium)
                ChipRow(SortOrder.values().map { it to it.label }, sort) { sort = it }
                Row {
                    TextButton(onClick = { viewModel.selectSuggested(shown) }, enabled = !state.deleting) { Text("Select suggested shown") }
                    TextButton(onClick = viewModel::clearSelection, enabled = !state.deleting) { Text("Clear all") }
                }
                if (hidden > 0) Text("$hidden selected file(s) are hidden by your filters and will also be deleted", color = MaterialTheme.colorScheme.error)
                if (shown.isEmpty()) Text("Nothing matches these filters")
            }
        }
        items(shown, key = { it.groupId }) { group -> GroupCard(group, state, viewModel::toggle) }
    }
}

@Composable
private fun <T> ChipRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

private val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

@Composable
private fun GroupCard(group: DuplicateGroup, state: UiState, onToggle: (String) -> Unit) {
    val exact = group.groupType == GroupType.EXACT_DUPLICATE
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(if (exact) "Identical contents" else "Similar names, please check", style = MaterialTheme.typography.titleMedium)
                if (!exact) Text("These may be different versions of one file", style = MaterialTheme.typography.bodySmall)
            }
            group.rankedFiles.forEachIndexed { index, ranked ->
                val file = ranked.entry
                val checked = file.uri in state.selected
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(checked, enabled = !state.deleting, role = Role.Checkbox) { onToggle(file.uri) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(file.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val date = if (file.lastModified.toEpochMilli() == 0L) "Unknown date"
                        else dates.format(file.lastModified.atZone(ZoneId.systemDefault()))
                        Text("${formatBytes(file.sizeBytes)}, $date", style = MaterialTheme.typography.bodySmall)
                        Text(file.directory, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (index == 0) {
                            Text("Suggested to keep", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
