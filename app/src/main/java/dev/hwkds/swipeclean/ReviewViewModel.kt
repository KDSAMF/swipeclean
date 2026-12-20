package dev.hwkds.swipeclean

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.hwkds.swipeclean.data.GalleryFilter
import dev.hwkds.swipeclean.data.GalleryPhoto
import dev.hwkds.swipeclean.data.MediaRepository
import dev.hwkds.swipeclean.data.ReviewDatabase
import dev.hwkds.swipeclean.data.ReviewEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReviewState(
    val photos: List<GalleryPhoto> = emptyList(),
    val index: Int = 0,
    val kept: Int = 0,
    val deleted: Int = 0,
    val reviewed: Int = 0,
    val pendingCount: Int = 0,
    val pendingBytes: Long = 0L,
    val loading: Boolean = true,
    val error: String? = null
) {
    val remaining: Int get() = (photos.size - reviewed).coerceAtLeast(0)
    val complete: Boolean get() = !loading && error == null && photos.isNotEmpty() && index >= photos.size
}

data class SwipeRecord(val uri: String, val status: String, val previousIndex: Int, val size: Long)

data class DeletionOutcome(val deletedCount: Int, val deletedBytes: Long, val failedCount: Int)

class ReviewViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = ReviewDatabase.get(app).reviewDao()
    private val repository = MediaRepository(app)
    private val _state = MutableStateFlow(ReviewState())
    val state: StateFlow<ReviewState> = _state
    private val undoStack = ArrayDeque<SwipeRecord>()
    private var newestFirst = true
    private var filter = GalleryFilter.ALL
    private var reviewedUris: Set<String> = emptySet()

    fun load() = viewModelScope.launch {
        _state.value = _state.value.copy(loading = true, error = null)
        try {
            val loaded = withContext(Dispatchers.IO) {
                val photos = repository.load(filter, newestFirst)
                val allUris = if (filter == GalleryFilter.ALL) photos.map { it.uri }.toSet() else repository.existingImageUris()
                val reviews = dao.all()
                // Forget decisions for photos that no longer exist in the gallery (deleted or moved).
                if (allUris.isNotEmpty()) {
                    reviews.filter { it.uri !in allUris }.forEach { dao.remove(it.uri) }
                }
                val live = reviews.filter { it.uri in allUris }.associateBy { it.uri }
                val relevant = photos.mapNotNull { photo -> live[photo.uri]?.let { photo to it } }
                val kept = relevant.count { it.second.status == "KEEP" }
                val deletedInList = relevant.count { it.second.status == "DELETE" }
                val pendingAll = live.values.filter { it.status == "DELETE" }
                val sizes = photos.associate { it.uri to it.size }
                val pendingBytes = pendingAll.sumOf { row ->
                    (if (row.size > 0L) row.size else sizes[row.uri] ?: 0L).coerceAtLeast(0L)
                }
                val reviewed = relevant.map { it.first.uri }.toSet()
                val next = photos.indexOfFirst { it.uri !in reviewed }.let { if (it < 0) photos.size else it }
                Loaded(photos, next, kept, deletedInList, reviewed.size, pendingAll.size, pendingBytes, reviewed)
            }
            reviewedUris = loaded.reviewedUris
            _state.value = ReviewState(
                photos = loaded.photos,
                index = loaded.next,
                kept = loaded.kept,
                deleted = loaded.deletedInList,
                reviewed = loaded.reviewedCount,
                pendingCount = loaded.pendingCount,
                pendingBytes = loaded.pendingBytes,
                loading = false,
                error = null
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(loading = false, error = e.message ?: "Unable to read gallery")
        }
    }

    fun decide(keep: Boolean) {
        val s = _state.value
        val photo = s.photos.getOrNull(s.index) ?: return
        if (photo.uri in reviewedUris) return
        val status = if (keep) "KEEP" else "DELETE"
        undoStack.addLast(SwipeRecord(photo.uri, status, s.index, photo.size))
        reviewedUris = reviewedUris + photo.uri
        viewModelScope.launch(Dispatchers.IO) {
            dao.put(ReviewEntity(photo.uri, status, System.currentTimeMillis(), photo.size))
        }
        val next = (s.index + 1 until s.photos.size).firstOrNull { s.photos[it].uri !in reviewedUris } ?: s.photos.size
        _state.value = s.copy(
            index = next,
            kept = s.kept + if (keep) 1 else 0,
            deleted = s.deleted + if (keep) 0 else 1,
            reviewed = s.reviewed + 1,
            pendingCount = s.pendingCount + if (keep) 0 else 1,
            pendingBytes = s.pendingBytes + if (keep) 0L else photo.size.coerceAtLeast(0L)
        )
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val record = undoStack.removeLast()
        reviewedUris = reviewedUris - record.uri
        viewModelScope.launch(Dispatchers.IO) { dao.remove(record.uri) }
        val s = _state.value
        _state.value = s.copy(
            index = record.previousIndex,
            kept = (s.kept - if (record.status == "KEEP") 1 else 0).coerceAtLeast(0),
            deleted = (s.deleted - if (record.status == "DELETE") 1 else 0).coerceAtLeast(0),
            reviewed = (s.reviewed - 1).coerceAtLeast(0),
            pendingCount = (s.pendingCount - if (record.status == "DELETE") 1 else 0).coerceAtLeast(0),
            pendingBytes = (s.pendingBytes - if (record.status == "DELETE") record.size.coerceAtLeast(0L) else 0L).coerceAtLeast(0L)
        )
    }

    /** Every live photo currently queued for deletion, across all gallery categories. */
    suspend fun getPendingDeletes(): List<String> = withContext(Dispatchers.IO) {
        val pending = dao.pendingDeletes()
        if (pending.isEmpty()) return@withContext emptyList()
        if (!hasImagePermission(getApplication())) return@withContext pending.map { it.uri }
        val existing = repository.existingImageUris()
        // Drop queue entries for photos that are already gone from the gallery.
        pending.filter { it.uri !in existing }.forEach { dao.remove(it.uri) }
        pending.map { it.uri }.filter { it in existing }
    }

    /**
     * After Android's deletion dialog returns, verify which of the requested photos are really gone
     * from MediaStore. Only those are removed from the queue; anything still present stays queued
     * so the user can retry. Never reports space as freed unless Android actually removed the file.
     */
    suspend fun reconcileDeletion(requested: List<String>): DeletionOutcome = withContext(Dispatchers.IO) {
        if (requested.isEmpty()) return@withContext DeletionOutcome(0, 0, 0)
        if (!hasImagePermission(getApplication())) return@withContext DeletionOutcome(0, 0, requested.size)
        val existing = repository.existingImageUris()
        val gone = requested.filter { it !in existing }
        val failed = requested.filter { it in existing }
        val queued = dao.pendingDeletes().associateBy { it.uri }
        var freed = 0L
        for (uri in gone) {
            freed += (queued[uri]?.size ?: 0L).coerceAtLeast(0L)
            dao.remove(uri)
        }
        DeletionOutcome(gone.size, freed, failed.size)
    }

    fun refreshAfterDeletion() {
        undoStack.clear()
        load()
    }

    fun setFilter(value: GalleryFilter) { filter = value; undoStack.clear(); load() }
    fun setSort(newest: Boolean) { newestFirst = newest; undoStack.clear(); load() }
    fun reset() = viewModelScope.launch(Dispatchers.IO) {
        dao.clear()
        reviewedUris = emptySet()
        undoStack.clear()
        load()
    }

    private data class Loaded(
        val photos: List<GalleryPhoto>,
        val next: Int,
        val kept: Int,
        val deletedInList: Int,
        val reviewedCount: Int,
        val pendingCount: Int,
        val pendingBytes: Long,
        val reviewedUris: Set<String>
    )
}
