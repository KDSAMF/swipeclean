package dev.hwkds.swipeclean.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

data class GalleryPhoto(
    val uri: String,
    val dateAdded: Long,
    val size: Long,
    val bucket: String,
    val displayName: String
)

enum class GalleryFilter { ALL, SCREENSHOTS, CAMERA, DOWNLOADS }

class MediaRepository(private val context: Context) {
    fun load(filter: GalleryFilter, newestFirst: Boolean): List<GalleryPhoto> {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DISPLAY_NAME
        )
        val selection: String? = when (filter) {
            GalleryFilter.ALL -> null
            GalleryFilter.SCREENSHOTS -> "LOWER(${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE ?"
            GalleryFilter.CAMERA -> "LOWER(${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE ?"
            GalleryFilter.DOWNLOADS -> "LOWER(${MediaStore.Images.Media.BUCKET_DISPLAY_NAME}) LIKE ? OR LOWER(${MediaStore.Images.Media.RELATIVE_PATH}) LIKE ?"
        }
        val args = when (filter) {
            GalleryFilter.SCREENSHOTS -> arrayOf("%screenshot%", "%screenshots/%")
            GalleryFilter.CAMERA -> arrayOf("%camera%", "%dcim/camera/%")
            GalleryFilter.DOWNLOADS -> arrayOf("%download%", "%download/%")
            GalleryFilter.ALL -> null
        }
        val order = "${MediaStore.Images.Media.DATE_ADDED} ${if (newestFirst) "DESC" else "ASC"}, ${MediaStore.Images.Media._ID} DESC"
        val result = ArrayList<GalleryPhoto>()
        context.contentResolver.query(collection, projection, selection, args, order)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                result.add(
                    GalleryPhoto(
                        ContentUris.withAppendedId(collection, id).toString(),
                        cursor.getLong(dateCol),
                        cursor.getLong(sizeCol).coerceAtLeast(0L),
                        cursor.getString(bucketCol).orEmpty(),
                        cursor.getString(nameCol) ?: "Photo"
                    )
                )
            }
        }
        return result.distinctBy { it.uri }
    }

    /** All image URIs the app can currently see in MediaStore. Used to verify deletions. */
    fun existingImageUris(): Set<String> {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val out = HashSet<String>()
        context.contentResolver.query(collection, arrayOf(MediaStore.Images.Media._ID), null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            while (cursor.moveToNext()) {
                out.add(ContentUris.withAppendedId(collection, cursor.getLong(idCol)).toString())
            }
        }
        return out
    }
}
