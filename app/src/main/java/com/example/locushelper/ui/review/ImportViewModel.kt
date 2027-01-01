package com.example.locushelper.ui.review

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.locushelper.data.GpxImportPreparer
import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.export.GroupExporter
import com.example.locushelper.data.model.GeoObject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the whole import pipeline: SAF parsing → classification → user review state →
 * per-group export. The UI layer only reads [state] and calls the adjustment methods;
 * no business logic lives in composables (AGENTS.md 架构约束).
 */
@HiltViewModel
class ImportViewModel @Inject constructor(
    private val preparer: GpxImportPreparer,
    private val exporter: GroupExporter,
) : ViewModel() {

    data class UiState(
        val parentFolder: String = GroupExporter.DEFAULT_PARENT_FOLDER,
        val preparing: Boolean = false,
        val files: List<GpxImportPreparer.PreparedFile> = emptyList(),
        val review: ReviewState = ReviewState(),
        val exporting: Boolean = false,
        val exported: List<GroupExporter.ExportEntry> = emptyList(),
        val exportErrors: List<String> = emptyList(),
    ) {
        val hasParsedFiles: Boolean get() = files.any { it.status is GpxImportPreparer.FileStatus.Parsed }
        val okFileCount: Int get() = files.count { !it.isError && it.status != GpxImportPreparer.FileStatus.Empty }
        val hasPendingFiles: Boolean get() = files.any { it.status is GpxImportPreparer.FileStatus.Pending }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Selection stage only: list the files, do not read or parse them yet. */
    fun onFilesSelected(uris: List<Uri>) {
        viewModelScope.launch {
            val currentUris = _state.value.files.mapTo(mutableSetOf()) { it.uri }
            val newUris = uris.filter { currentUris.add(it) }
            if (newUris.isEmpty()) return@launch
            val registered = withContext(Dispatchers.IO) {
                if (_state.value.files.isEmpty()) preparer.clearStaleImports()
                newUris.map(preparer::register)
            }
            _state.update { it.copy(files = it.files + registered) }
        }
    }

    /** Parses every registered-but-unparsed file, then rebuilds the classification. */
    fun parsePendingFiles() {
        val pending = _state.value.files
            .filter { it.status is GpxImportPreparer.FileStatus.Pending }
            .map { it.uri }
        if (pending.isEmpty() || _state.value.preparing) return
        viewModelScope.launch {
            _state.update { it.copy(preparing = true) }
            for (uri in pending) {
                val prepared = preparer.prepare(uri)
                _state.update { s ->
                    s.copy(files = s.files.map { if (it.uri == uri) prepared else it })
                }
            }
            val parsed = _state.value.files
                .mapNotNull { (it.status as? GpxImportPreparer.FileStatus.Parsed)?.geoFile }
            val classification = withContext(Dispatchers.Default) {
                Classifier().classify(parsed)
            }
            val review = withContext(Dispatchers.Default) {
                ReviewState.fromClassification(classification)
            }
            _state.update {
                it.copy(preparing = false, review = review)
            }
        }
    }

    fun setParentFolder(name: String) {
        _state.update { it.copy(parentFolder = name) }
    }

    /** Drops one prepared file and any groups classified from it. */
    fun removeFile(uri: Uri) {
        _state.update { s ->
            val target = s.files.firstOrNull { it.uri == uri } ?: return@update s
            s.copy(
                files = s.files.filter { it.uri != uri },
                review = s.review.copy(
                    groups = s.review.groups.filter { it.sourceName != target.displayName },
                ),
            )
        }
    }

    fun toggleGroup(groupId: String) = updateReview { it.toggle(groupId) }
    fun selectAllGroups() = updateReview { it.selectAll() }
    fun deselectAllGroups() = updateReview { it.deselectAll() }
    fun renameGroup(groupId: String, name: String) = updateReview { it.rename(groupId, name) }
    fun assignPoint(groupId: String, waypoint: GeoObject.Waypoint) =
        updateReview { it.assign(groupId, waypoint) }
    fun unassignPoint(groupId: String, waypoint: GeoObject.Waypoint) =
        updateReview { it.unassign(groupId, waypoint) }

    private inline fun updateReview(transform: (ReviewState) -> ReviewState) {
        _state.update { it.copy(review = transform(it.review)) }
    }

    /**
     * Confirms the current selection: exports each selected group as an independent GPX
     * under [outputDir] and returns the file → target-folder mapping for the automation.
     */
    fun confirmSelection(outputDir: File) {
        val current = _state.value
        if (current.exporting || !current.hasParsedFiles) return
        viewModelScope.launch {
            _state.update { it.copy(exporting = true, exported = emptyList(), exportErrors = emptyList()) }
            val parent = current.parentFolder.trim().ifBlank { GroupExporter.DEFAULT_PARENT_FOLDER }
            val result = withContext(Dispatchers.IO) {
                val selectedIds = current.review.selectedGroups.map { it.id }.toSet()
                val classification = current.review.toClassification().let { value ->
                    Classifier.Classification(groups = value.groups.filter { it.id in selectedIds })
                }
                exporter.export(classification, outputDir, parentFolder = parent)
            }
            _state.update {
                it.copy(
                    exporting = false,
                    exported = result.entries,
                    exportErrors = result.errors,
                )
            }
        }
    }

    /** Deselected groups are dropped, not kept unselected, per AGENTS.md §4 confirmation. */
    private fun onlySelected(classification: Classifier.Classification): Classifier.Classification {
        val selected = _state.value.review.selectedGroups.map { it.id }.toSet()
        return Classifier.Classification(
            groups = classification.groups.filter { it.id in selected },
        )
    }
}
