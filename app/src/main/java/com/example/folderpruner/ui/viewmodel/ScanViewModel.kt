package com.example.folderpruner.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.folderpruner.data.apk.ApkMetadataReader
import com.example.folderpruner.data.deletion.UriDeletionRepository
import com.example.folderpruner.data.hasher.Sha256Hasher
import com.example.folderpruner.data.uri.SafUriRepository
import com.example.folderpruner.domain.model.DuplicateGroup
import com.example.folderpruner.domain.model.GroupType
import com.example.folderpruner.domain.pipeline.DuplicateEngine
import com.example.folderpruner.domain.pipeline.toggleSelection
import com.example.folderpruner.ui.util.formatBytes
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { HOME, SCANNING, REVIEW }

data class UiState(
    val phase: Phase = Phase.HOME,
    val includeSubfolders: Boolean = true,
    val status: String = "",
    val progress: Float? = null,
    val filesScanned: Int = 0,
    val groups: List<DuplicateGroup> = emptyList(),
    val selected: Set<String> = emptySet(),
    val deleting: Boolean = false,
    val message: String? = null,
) {
    val selectedFiles
        get() = groups.flatMap { g -> g.rankedFiles.map { it.entry } }
            .distinctBy { it.uri }.filter { it.uri in selected }
}

class ScanViewModel(application: Application) : AndroidViewModel(application) {
    private val resolver = application.contentResolver
    private val files = SafUriRepository(application)
    private val hasher = Sha256Hasher(resolver)
    private val apkReader = ApkMetadataReader(application)
    private val deleter = UriDeletionRepository(resolver)
    private var scanJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    fun setIncludeSubfolders(value: Boolean) = _state.update { it.copy(includeSubfolders = value) }
    fun showMessage(text: String) = _state.update { it.copy(message = text) }
    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun goHome() {
        scanJob?.cancel()
        _state.update { UiState(includeSubfolders = it.includeSubfolders) }
    }

    fun scan(tree: Uri) {
        scanJob?.cancel()
        runCatching {
            resolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val recurse = _state.value.includeSubfolders
        _state.value = UiState(phase = Phase.SCANNING, includeSubfolders = recurse, status = "Looking through your folder")
        scanJob = viewModelScope.launch {
            try {
                var total = 0
                val result = withContext(Dispatchers.IO) {
                    val entries = files.buildFileTree(tree, recurse) { n ->
                        ensureActive()
                        _state.update { it.copy(filesScanned = n) }
                    }
                    total = entries.size
                    val toCompare = entries.filter { it.isReadable && it.sizeBytes > 0 }
                        .groupBy { it.sizeBytes }.values.filter { it.size > 1 }.sumOf { it.size }
                    var done = 0
                    DuplicateEngine.defaultPipeline(
                        hasher = { entry ->
                            ensureActive()
                            done++
                            _state.update { it.copy(status = "Comparing file contents", progress = done.toFloat() / toCompare) }
                            hasher.hash(Uri.parse(entry.uri))
                        },
                        apkMetadata = { entry ->
                            ensureActive()
                            _state.update { it.copy(status = "Checking app versions", progress = null) }
                            val uri = Uri.parse(entry.uri)
                            if (entry.extension == "apk") apkReader.readMetadata(uri) else apkReader.readBundle(uri)
                        },
                    ).scan(entries, tree.toString())
                }
                ensureActive()
                _state.update {
                    it.copy(phase = Phase.REVIEW, filesScanned = total, groups = result.groups, selected = suggested(result.groups))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    UiState(includeSubfolders = recurse, message = "Couldn't scan that folder. Please try again or choose another.")
                }
            }
        }
    }

    /** Only byte-identical extra copies are pre-selected. Versions are matched by name, so you choose. */
    private fun suggested(groups: List<DuplicateGroup>): Set<String> =
        groups.filter { it.groupType == GroupType.EXACT_DUPLICATE }
            .flatMap { g -> g.rankedFiles.drop(1).map { it.entry.uri } }.toSet()

    fun toggle(uri: String) = _state.update {
        val next = toggleSelection(it.selected, uri, it.groups)
        if (next == it.selected) it.copy(message = "Keep at least one file in each group")
        else it.copy(selected = next)
    }

    fun selectSuggested(shown: List<DuplicateGroup>) = _state.update { s ->
        var next = s.selected
        shown.flatMap { g -> g.rankedFiles.drop(1) }.map { it.entry.uri }.forEach { uri ->
            if (uri !in next) next = toggleSelection(next, uri, s.groups)
        }
        s.copy(selected = next)
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    fun deleteSelected() {
        val targets = _state.value.selectedFiles
        if (targets.isEmpty() || _state.value.deleting) return
        _state.update { it.copy(deleting = true) }
        scanJob = viewModelScope.launch {
            val results = withContext(Dispatchers.IO) { deleter.delete(targets.map { Uri.parse(it.uri) }) }
            val gone = results.filterValues { it }.keys.map { it.toString() }.toSet()
            val freed = targets.filter { it.uri in gone }.sumOf { it.sizeBytes }
            val failed = targets.size - gone.size
            _state.update { s ->
                val left = s.groups.mapNotNull { g ->
                    val rest = g.rankedFiles.filter { it.entry.uri !in gone }
                    if (rest.size < 2) null else g.copy(rankedFiles = rest)
                }
                val remaining = left.flatMap { g -> g.rankedFiles.map { it.entry.uri } }.toSet()
                s.copy(
                    groups = left,
                    selected = s.selected.intersect(remaining),
                    deleting = false,
                    message = "Deleted ${gone.size} file(s), freed ${formatBytes(freed)}" +
                        if (failed > 0) ". $failed couldn't be deleted." else "",
                )
            }
        }
    }
}
