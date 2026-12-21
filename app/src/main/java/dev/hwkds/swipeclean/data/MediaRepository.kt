package dev.hwkds.swipeclean.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

data class GalleryMedia(
    val uri: String,
    val thumbnailUri: String?,
    val dateAdded: Long,
    val size: Long,
    val bucket: String,
    val displayName: String,
    val mediaType: MediaType,
    val durationMs: Long = 0L
)

enum class MediaType { PHOTO, VIDEO }

enum class GalleryFilter { ALL, PHOTOS, VIDEOS, SCREENSHOTS, CAMERA, DOWNLOADS }

class MediaRepository(private val context: Context) {
    fun load(filter: GalleryFilter, newestFirst: Boolean): List<GalleryMedia> {
        val results = mutableListOf<GalleryMedia>()

        val includePhotos = filter == GalleryFilter.ALL ||
            filter == GalleryFilter.PHOTOS ||
            filter == GalleryFilter.SCREENSHOTS ||
            filter == GalleryFilter.CAMERA ||
            filter == GalleryFilter.DOWNLOADS
        val includeVideos = filter == GalleryFilter.ALL ||
            filter == GalleryFilter.VIDEOS ||
            filter == GalleryFilter.CAMERA ||
            filter == GalleryFilter.DOWNLOADS

        if (includePhotos) results.addAll(loadImages(filter, newestFirst))
        if (includeVideos) results.addAll(loadVideos(filter, newestFirst))

        results.sortByDescending { it.dateAdded }
        if (!newestFirst) results = results.reversed()

        return results.distinctBy { it.uri }
    }

    private fun loadImages(filter: GalleryFilter, newestFirst: Boolean): List<GalleryMedia> {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DISPLAY_NAME
        )
        val selection = buildSelection(filter)
        val args = buildArgs(filter)
        val order = "${MediaStore.Images.Media.DATE_ADDED} ${if (newestFirst) "DESC" else "ASC"}"

        val result = mutableListOf<GalleryMedia>()
        context.contentResolver.query(collection, projection, selection, args, order)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                result.add(
                    GalleryMedia(
                        uri = ContentUris.withAppendedId(collection, id).toString(),
                        thumbnailUri = null,
                        dateAdded = cursor.getLong(dateCol),
                        size = cursor.getLong(sizeCol).coerceAtLeast(0L),
                        bucket = cursor.getString(bucketCol).orEmpty(),
                        displayName = cursor.getString(nameCol) ?: "Photo",
                        mediaType = MediaType.PHOTO
                    )
                )
            }
        }
        return result
    }

    private fun loadVideos(filter: GalleryFilter, newestFirst: Boolean): List<GalleryMedia> {
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION
        )
        val selection = buildVideoSelection(filter)
        val args = buildVideoArgs(filter)
        val order = "${MediaStore.Video.Media.DATE_ADDED} ${if (newestFirst) "DESC" else "ASC"}"

        val result = mutableListOf<GalleryMedia>()
        context.contentResolver.query(collection, projection, selection, args, order)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                result.add(
                    GalleryMedia(
                        uri = ContentUris.withAppendedId(collection, id).toString(),
                        thumbnailUri = ContentUris.withAppendedId(
                            MediaStore.Video.Thumbnails.getContentUri(MediaStore.VOLUME_EXTERNAL),
                            id
                        ).toString(),
                        dateAdded = cursor.getLong(dateCol),
                        size = cursor.getLong(sizeCol).coerceAtLeast(0L),
                        bucket = cursor.getString(bucketCol).orEmpty(),
                        displayName = cursor.getString(nameCol) ?: "Video",
                        mediaType = MediaType.VIDEO,
                        durationMs = cursor.getLong(durCol).coerceAtLeast(0L)
                    )
                )
            }
        }
        return result
    }

    private fun buildSelection(filter: GalleryFilter): String? = when (filter) {
        GalleryFilter.ALL -> null
        GalleryFilter.PHOTOS -> null
        GalleryFilter.VIDEOS -> null
        GalleryFilter.SCREENSHOTS ->
            "LOWER(${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE ?"
        GalleryFilter.CAMERA ->
            "LOWER(${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE ?"
        GalleryFilter.DOWNLOADS ->
            "LOWER(${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE ?"
    }

    private fun buildArgs(filter: GalleryFilter): Array<String>? = when (filter) {
        GalleryFilter.ALL -> null
        GalleryFilter.PHOTOS -> null
        GalleryFilter.VIDEOS -> null
        GalleryFilter.SCREENSHOTS -> arrayOf("%screenshot%", "%screenshots/%")
        GalleryFilter.CAMERA -> arrayOf("%camera%", "%dcim/camera/%")
        GalleryFilter.DOWNLOADS -> arrayOf("%download%", "%download/%")
    }

    private fun buildVideoSelection(filter: GalleryFilter): String? = when (filter) {
        GalleryFilter.ALL -> null
        GalleryFilter.PHOTOS -> null
        GalleryFilter.VIDEOS -> null
        GalleryFilter.SCREENSHOTS -> null
        GalleryFilter.CAMERA ->
            "LOWER(${MediaStore.Video.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Video.Media.RELATIVE_PATH}) LIKE ?"
        GalleryFilter.DOWNLOADS ->
            "LOWER(${MediaStore.Video.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Video.Media.RELATIVE_PATH}) LIKE ?"
    }

    private fun buildVideoArgs(filter: GalleryFilter): Array<String>? = when (filter) {
        GalleryFilter.ALL -> null
        GalleryFilter.PHOTOS -> null
        GalleryFilter.VIDEOS -> null
        GalleryFilter.SCREENSHOTS -> null
        GalleryFilter.CAMERA -> arrayOf("%camera%", "%dcim/camera/%")
        GalleryFilter.DOWNLOADS -> arrayOf("%download%", "%download/%")
    }

    /** All media URIs the app can currently see in MediaStore. Used to verify deletions. */
    fun existingMediaUris(): Set<String> {
        val out = HashSet<String>()

        val imageCollection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        context.contentResolver.query(imageCollection, arrayOf(MediaStore.Images.Media._ID), null, null, null)
            ?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (cursor.moveToNext()) {
                    out.add(ContentUris.withAppendedId(imageCollection, cursor.getLong(idCol)).toString())
                }
            }

        val videoCollection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        context.contentResolver.query(videoCollection, arrayOf(MediaStore.Video.Media._ID), null, null, null)
            ?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                while (cursor.moveToNext()) {
                    out.add(ContentUris.withAppendedId(videoCollection, cursor.getLong(idCol)).toString())
                }
            }

        return out
    }
}
