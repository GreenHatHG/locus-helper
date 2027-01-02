package com.example.locushelper.ui.review

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.locushelper.data.GpxImportPreparer
import com.example.locushelper.data.GpxImportPreparer.FileStatus
import com.example.locushelper.data.GpxImportPreparer.PreparedFile
import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.export.GroupExporter
import com.example.locushelper.data.media.AttachmentRepository
import com.example.locushelper.data.media.DownloadedImage
import com.example.locushelper.data.media.withLocalImages
import com.example.locushelper.data.model.GeoObject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val preparer: GpxImportPreparer,
    private val exporter: GroupExporter,
    private val attachmentRepository: AttachmentRepository,
) : ViewModel() {
    data class UiState(
        val parentFolder: String = GroupExporter.DEFAULT_PARENT_FOLDER,
        val preparing: Boolean = false,
        val files: List<GpxImportPreparer.PreparedFile> = emptyList(),
        val review: ReviewState = ReviewState(),
        val exporting: Boolean = false,
        val exported: List<GroupExporter.ExportEntry> = emptyList(),
        val exportErrors: List<String> = emptyList(),
        val attachmentCheck: AttachmentCheck = AttachmentCheck(),
    ) {
        val hasParsedFiles get() = files.any { it.status is GpxImportPreparer.FileStatus.Parsed }
        val okFileCount get() = files.count { !it.isError && it.status != GpxImportPreparer.FileStatus.Empty }
        val hasPendingFiles get() = files.any { it.status is GpxImportPreparer.FileStatus.Pending }
    }

    data class AttachmentCheck(
        val files: List<AttachmentFile> = emptyList(),
        val total: Int = 0,
        val downloaded: Int = 0,
        val processed: Int = 0,
        val attemptTotal: Int = 0,
        val downloading: Boolean = false,
        val cancelling: Boolean = false,
        val failures: Map<String, String> = emptyMap(),
    )

    data class AttachmentFile(val name: String, val count: Int)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var downloadJob: Job? = null
    private var downloadedBytes = 0L

    fun onFilesSelected(uris: List<Uri>) {
        viewModelScope.launch {
            val existing = _state.value.files.mapTo(mutableSetOf()) { it.uri }
            val newUris = uris.filter { existing.add(it) }
            if (newUris.isEmpty()) return@launch
            val registered = withContext(Dispatchers.IO) {
                if (_state.value.files.isEmpty()) preparer.clearStaleImports()
                newUris.map(preparer::register)
            }
            _state.update { it.copy(files = it.files + registered) }
        }
    }

    fun parsePendingFiles() {
        val pending = _state.value.files.filter { it.status is GpxImportPreparer.FileStatus.Pending }.map { it.uri }
        if (pending.isEmpty() || _state.value.preparing) return
        viewModelScope.launch {
            _state.update { it.copy(preparing = true) }
            for (uri in pending) {
                val prepared = preparer.prepare(uri)
                _state.update { s -> s.copy(files = s.files.map { if (it.uri == uri) prepared else it }) }
            }
            rebuildReview()
            _state.update { s -> s.copy(preparing = false) }
        }
    }

    fun openAttachmentCheck(): Boolean {
        val current = _state.value
        val files = current.files.mapNotNull { file ->
            val geo = (file.status as? FileStatus.Parsed)?.geoFile ?: return@mapNotNull null
            val count = geo.remoteMediaUrls.size + geo.objects.filterIsInstance<GeoObject.Waypoint>()
                .sumOf { it.downloadedImages.size }
            if (count > 0) AttachmentFile(file.displayName, count) else null
        }
        val total = current.files.mapNotNull { (it.status as? FileStatus.Parsed)?.geoFile }
            .sumOf { geo -> geo.remoteMediaUrls.size + geo.objects.filterIsInstance<GeoObject.Waypoint>()
                .sumOf { it.downloadedImages.size } }
        _state.update { it.copy(attachmentCheck = AttachmentCheck(files, total), exported = emptyList(), exportErrors = emptyList()) }
        return total > 0
    }

    fun downloadAttachments() {
        val state = _state.value
        val urls = sourceUrls(state.files)
        if (urls.isEmpty() || state.attachmentCheck.downloading) return
        val attempt = urls.take(MAX_PER_ATTEMPT)
        val images = linkedMapOf<String, DownloadedImage>()
        val failures = linkedMapOf<String, String>()
        _state.update { it.copy(attachmentCheck = it.attachmentCheck.copy(
            downloading = true, processed = 0, attemptTotal = attempt.size, failures = emptyMap(),
        )) }
        downloadJob = viewModelScope.launch {
            try {
                val finished = withTimeoutOrNull(BATCH_TIMEOUT_MS) {
                    var processed = 0
                    for (batch in attempt.chunked(MAX_CONCURRENT_DOWNLOADS)) {
                        val results = coroutineScope {
                            batch.map { url ->
                                async {
                                    try {
                                        url to attachmentRepository.downloadOne(url)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        url to error
                                    }
                                }
                            }.map { it.await() }
                        }
                        for ((url, result) in results) {
                            if (result is DownloadedImage) {
                                if (downloadedBytes + result.bytes.size > MAX_SELECTION_BYTES) {
                                    failures[url] = "本次所选文件的附件已达到 40 MB 上限"
                                } else {
                                    images[url] = result
                                    downloadedBytes += result.bytes.size
                                }
                            } else {
                                failures[url] = (result as? Exception)?.message ?: "下载失败"
                            }
                            processed++
                        }
                        _state.update { s -> s.copy(attachmentCheck = s.attachmentCheck.copy(
                            processed = processed, downloaded = state.attachmentCheck.downloaded + images.size,
                            failures = failures.toMap(),
                        )) }
                        if (downloadedBytes >= MAX_SELECTION_BYTES) break
                    }
                    true
                }
                val fallback = when {
                    finished == null -> "本轮下载超时，可重试"
                    downloadedBytes >= MAX_SELECTION_BYTES -> "本次所选文件的附件已达到 40 MB 上限"
                    else -> "本轮尚未下载，可继续下载"
                }
                urls.filterNot { it in images }.forEach { failures.putIfAbsent(it, fallback) }
            } finally {
                withContext(NonCancellable) {
                    applyDownloadedImages(images)
                    _state.update { s -> s.copy(attachmentCheck = s.attachmentCheck.copy(
                        downloading = false, cancelling = false,
                        downloaded = state.attachmentCheck.total - sourceUrls(s.files).size,
                        failures = failures.toMap(),
                    )) }
                }
            }
        }
    }

    fun cancelDownload() {
        if (!_state.value.attachmentCheck.downloading) return
        _state.update { it.copy(attachmentCheck = it.attachmentCheck.copy(cancelling = true)) }
        downloadJob?.cancel()
    }

    private suspend fun applyDownloadedImages(images: Map<String, DownloadedImage>) {
        if (images.isEmpty()) return
        val updated = _state.value.files.map { file ->
            val parsed = file.status as? FileStatus.Parsed ?: return@map file
            file.copy(status = parsed.copy(geoFile = parsed.geoFile.withLocalImages(images)))
        }
        _state.update { s ->
            val replacements = updated.flatMap { changed ->
                val oldFile = s.files.firstOrNull { it.uri == changed.uri }
                val before = (oldFile?.status as? FileStatus.Parsed)?.geoFile?.objects.orEmpty()
                val after = (changed.status as? FileStatus.Parsed)?.geoFile?.objects.orEmpty()
                before.zip(after).mapNotNull { (old, new) ->
                    if (old is GeoObject.Waypoint && new is GeoObject.Waypoint) old to new else null
                }
            }.toMap()
            s.copy(
                files = updated,
                review = s.review.copy(
                    groups = s.review.groups.map { it.copy(points = it.points.map { p -> replacements[p] ?: p }) },
                    unassigned = s.review.unassigned.map { replacements[it] ?: it },
                ),
            )
        }
    }

    private fun PreparedFile.remoteImages() = (status as? FileStatus.Parsed)?.geoFile?.remoteMediaUrls.orEmpty()
    private fun sourceUrls(files: List<PreparedFile>) = files.flatMap { file ->
        val geo = (file.status as? FileStatus.Parsed)?.geoFile ?: return@flatMap emptyList()
        geo.remoteMediaUrls
    }.distinct()

    private suspend fun rebuildReview() {
        val parsed = _state.value.files.mapNotNull { (it.status as? GpxImportPreparer.FileStatus.Parsed)?.geoFile }
        val classification = withContext(Dispatchers.Default) { Classifier().classify(parsed) }
        val review = withContext(Dispatchers.Default) { ReviewState.fromClassification(classification) }
        _state.update { it.copy(review = review) }
    }

    fun setParentFolder(name: String) { _state.update { it.copy(parentFolder = name) } }
    fun removeFile(uri: Uri) {
        _state.update { s ->
            val parsed = s.files.firstOrNull { it.uri == uri }?.status as? FileStatus.Parsed
            val source = parsed?.geoFile?.sourceName
            val files = s.files.filterNot { it.uri == uri }
            if (files.isEmpty()) downloadedBytes = 0L
            s.copy(files = files, review = s.review.copy(
                groups = s.review.groups.filterNot { it.sourceName == source },
                unassigned = s.review.unassigned.filterNot { it in parsed?.geoFile?.objects.orEmpty() },
            ))
        }
    }
    fun toggleGroup(groupId: String) = updateReview { it.toggle(groupId) }
    fun selectAllGroups() = updateReview { it.selectAll() }
    fun deselectAllGroups() = updateReview { it.deselectAll() }
    fun renameGroup(groupId: String, name: String) = updateReview { it.rename(groupId, name) }
    fun assignPoint(groupId: String, waypoint: GeoObject.Waypoint) = updateReview { it.assign(groupId, waypoint) }
    fun unassignPoint(groupId: String, waypoint: GeoObject.Waypoint) = updateReview { it.unassign(groupId, waypoint) }

    private inline fun updateReview(transform: (ReviewState) -> ReviewState) {
        _state.update { it.copy(review = transform(it.review)) }
    }

    fun confirmSelection(outputDir: File) {
        val current = _state.value
        if (current.exporting || !current.hasParsedFiles) return
        viewModelScope.launch {
            _state.update { it.copy(exporting = true, exported = emptyList(), exportErrors = emptyList()) }
            val parent = current.parentFolder.trim().ifBlank { GroupExporter.DEFAULT_PARENT_FOLDER }
            val result = withContext(Dispatchers.IO) {
                val selected = current.review.selectedGroups.map { it.id }.toSet()
                val groups = current.review.toClassification().groups.filter { it.id in selected }
                exporter.export(Classifier.Classification(groups), outputDir, parent)
            }
            _state.update { it.copy(exporting = false, exported = result.entries, exportErrors = result.errors) }
        }
    }

    private companion object {
private val MAX_IMAGE_BYTES = 10 * 1024 * 1024
        const val MAX_PER_ATTEMPT = 60
        const val MAX_CONCURRENT_DOWNLOADS = 3
        const val MAX_SELECTION_BYTES = 40L * 1024 * 1024
        const val BATCH_TIMEOUT_MS = 180_000L
    }
}
