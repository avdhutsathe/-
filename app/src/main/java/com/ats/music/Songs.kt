package com.ats.music

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.util.Locale

data class Song(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val folder: String,
    val duration: Long,
    val size: Long,
    val added: Long
) {
    val artUri: Uri get() = ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artUri)
                .build()
        )
        .build()
}

/** फोनमधील सर्व गाणी (MP3, M4A, WAV, FLAC, OGG …) – इंटरनेटशिवाय. */
object Songs {

    fun load(ctx: Context): List<Song> {
        val out = ArrayList<Song>()
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val proj = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DISPLAY_NAME
        )
        // 20 सेकंदांपेक्षा लहान (ringtone, notification आवाज) वगळा
        val sel = "${MediaStore.Audio.Media.DURATION} >= 20000"
        try {
            ctx.contentResolver.query(base, proj, sel, null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val path = c.getString(8) ?: ""
                    val name = c.getString(9) ?: ""
                    val folder = path.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { "इतर" }
                    var title = c.getString(1) ?: name
                    if (title.isBlank()) title = name.substringBeforeLast('.')
                    val artist = (c.getString(2) ?: "").let { if (it == "<unknown>" || it.isBlank()) "अज्ञात कलाकार" else it }
                    out += Song(
                        id, ContentUris.withAppendedId(base, id), title, artist,
                        c.getString(3) ?: "", c.getLong(4), folder,
                        c.getLong(5), c.getLong(6), c.getLong(7)
                    )
                }
            }
        } catch (_: Exception) { }
        return out
    }

    private val arts = object : LruCache<Long, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
    }
    private val noArt = HashSet<Long>()

    fun cachedArt(s: Song): Bitmap? = arts.get(s.albumId)
    fun hasNoArt(s: Song) = s.albumId in noArt

    @Suppress("DEPRECATION")
    fun art(ctx: Context, s: Song): Bitmap? {
        arts.get(s.albumId)?.let { return it }
        if (s.albumId in noArt) return null
        val b = try {
            if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(s.uri, Size(160, 160), null)
            else ctx.contentResolver.openInputStream(s.artUri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) { null }
        if (b != null) arts.put(s.albumId, b) else noArt += s.albumId
        return b
    }

    fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }
}
