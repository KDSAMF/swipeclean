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
    val pendingBytes: Long = 0L,
    val loading: Boolean = true,
    val error: String? = null
) {
    val remaining: Int get() = (photos.size - reviewed).coerceAtLeast(0)
    val complete: Boolean get() = !loading && error == null && photos.isNotEmpty() && index >= photos.size
}

data class SwipeRecord(val uri: String, val status: String, val previousIndex: Int, val size: Long)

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
            val photos = withContext(Dispatchers.IO) { repository.load(filter, newestFirst) }
            val reviews = withContext(Dispatchers.IO) { dao.all() }
            val byUri = reviews.associateBy { it.uri }
            val relevant = photos.mapNotNull { photo -> byUri[photo.uri]?.let { photo to it } }
            reviewedUris = relevant.map { it.first.uri }.toSet()
            val kept = relevant.count { it.second.status == "KEEP" }
            val deleted = relevant.count { it.second.status == "DELETE" }
            val pendingBytes = relevant.filter { it.second.status == "DELETE" }.sumOf { it.first.size.coerceAtLeast(0L) }
            val next = photos.indexOfFirst { it.uri !in reviewedUris }.let { if (it < 0) photos.size else it }
            _state.value = ReviewState(photos, next, kept, deleted, relevant.size, pendingBytes, false, null)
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
            dao.put(ReviewEntity(photo.uri, status, System.currentTimeMillis()))
        }
        val next = (s.index + 1 until s.photos.size).firstOrNull { s.photos[it].uri !in reviewedUris } ?: s.photos.size
        _state.value = s.copy(
            index = next,
            kept = s.kept + if (keep) 1 else 0,
            deleted = s.deleted + if (keep) 0 else 1,
            reviewed = s.reviewed + 1,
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
            pendingBytes = (s.pendingBytes - if (record.status == "DELETE") record.size.coerceAtLeast(0L) else 0L).coerceAtLeast(0L)
        )
    }

    suspend fun getPendingDeletes(): List<String> = withContext(Dispatchers.IO) {
        val currentUris = _state.value.photos.map { it.uri }.toSet()
        dao.pendingDeletes().map { it.uri }.filter { it in currentUris }
    }

    fun markDeleted(uris: List<String>) = viewModelScope.launch(Dispatchers.IO) {
        uris.forEach { dao.remove(it) }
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
}
