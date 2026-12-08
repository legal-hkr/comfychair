package sh.hnet.comfychair.cache

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.util.Obfuscator

/** A gallery thumbnail read, or why there is none. */
sealed interface Thumb {
    data class Image(val bitmap: Bitmap) : Thumb

    /** The file came, but isn't a picture or a video that can be read: kept until the next refresh. */
    data object Broken : Thumb

    /** The file couldn't be had: offline and not stored, or the server didn't answer. Asked again next time. */
    data object Unavailable : Thumb
}

/**
 * The Gallery's thumbnails, as the family's Gallery keeps them: decoded at the tile's size (the shorter side, rounded up
 * to a few steps, so the grid's steps share what was read) rather than full images scaled down while drawing, and kept
 * in memory only as hardware bitmaps, in an LRU of half the app's memory class (graphics memory, not the heap). The
 * file comes through [MediaCache]: its memory or disk, depending on the storage mode, else the server. The viewer
 * still loads full images.
 */
object GalleryThumbnails {
    private const val TAG = "GalleryThumbnails"

    /** What a thumbnail is read from. */
    data class Source(val key: MediaCacheKey, val isVideo: Boolean, val subfolder: String, val type: String)

    // 768 for the largest tiles (two columns, ~540 px on a phone; 512 would be stretched)
    private val STEPS = intArrayOf(128, 256, 384, 512, 768)

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 2).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    /** Files that came but couldn't be decoded, by the thumbnail's key: not read again until the next refresh. */
    private val broken = ConcurrentHashMap.newKeySet<String>()

    /** Thumbnails being read, by key: a tile and the prefetch asking for the same one share the reading. */
    private val reading = ConcurrentHashMap<String, CompletableDeferred<Thumb>>()

    /** Four decoded at a time; downloads wait for the network, not for this. */
    private val decoding = Dispatchers.IO.limitedParallelism(4)

    /** The size actually read for a cell of [px] pixels. */
    fun sizeFor(px: Int): Int = STEPS.firstOrNull { it >= px } ?: STEPS.last()

    private fun key(key: MediaCacheKey, px: Int) = "${key.keyString}@${sizeFor(px)}"

    /** What is known without reading: the thumbnail in memory, [Thumb.Broken], or null. */
    fun peek(key: MediaCacheKey, px: Int): Thumb? {
        val thumbKey = key(key, px)
        cache.get(thumbKey)?.let { return Thumb.Image(it) }
        return if (thumbKey in broken) Thumb.Broken else null
    }

    /** An item deleted: its thumbnails at every size let go. */
    fun forget(key: MediaCacheKey) {
        for (size in STEPS) {
            val thumbKey = key(key, size)
            cache.remove(thumbKey)
            broken.remove(thumbKey)
        }
    }

    /** The largest thumbnail of the item in memory at any size: stands in while another size is read. */
    fun peekAny(key: MediaCacheKey): Thumb? {
        for (size in STEPS.reversed()) cache.get(key(key, size))?.let { return Thumb.Image(it) }
        return null
    }

    /**
     * The thumbnail for a cell of [px] pixels: from memory, or read. Canceling one caller (a tile scrolled away) doesn't
     * cancel the reading for another asking for the same; the one reading takes over when that is canceled.
     */
    suspend fun load(source: Source, px: Int): Thumb {
        peek(source.key, px)?.let { return it }
        val thumbKey = key(source.key, px)
        while (true) {
            val mine = CompletableDeferred<Thumb>()
            val running = reading.putIfAbsent(thumbKey, mine)
            if (running != null) {
                try {
                    return running.await()
                } catch (e: CancellationException) {
                    // Canceled here: gone. Else the one reading was (its tile scrolled away): read it here
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            // Out of the map before the waiters resume: one taking over then starts a reading of its own
            try {
                val thumb = read(source, px, thumbKey)
                reading.remove(thumbKey, mine)
                mine.complete(thumb)
                return thumb
            } catch (e: Throwable) {
                reading.remove(thumbKey, mine)
                mine.completeExceptionally(e)
                throw e
            }
        }
    }

    private suspend fun read(source: Source, px: Int, thumbKey: String): Thumb {
        val generation = MediaCache.generation
        val size = sizeFor(px)
        // A full image in memory already (opened in the viewer): scaled from it, nothing fetched
        val full = MediaCache.getBitmap(source.key)?.takeIf { it.config != Bitmap.Config.HARDWARE }
        // In disk-first mode a stored file is read from the disk, not into memory whole
        val onDisk = if (full == null) withContext(Dispatchers.IO) { MediaCache.diskFile(source.key, source.isVideo) } else null
        val thumb = if (full != null) {
            withContext(decoding) { Thumb.Image(stored(scaled(full, size))) }
        } else if (source.isVideo) {
            val from: (MediaMetadataRetriever) -> Unit = if (onDisk != null) {
                { it.setDataSource(onDisk.path) }
            } else {
                val bytes = MediaCache.fetchVideoBytes(source.key, source.subfolder, source.type) ?: return Thumb.Unavailable
                ({ it.setDataSource(InMemoryVideo.ByteArrayMediaDataSource(bytes)) })
            }
            withContext(decoding) { videoFrame(source.key, size, from)?.let { Thumb.Image(stored(it)) } ?: Thumb.Broken }
        } else {
            val from = if (onDisk != null) {
                ImageDecoder.createSource(onDisk)
            } else {
                val bytes = MediaCache.fetchImageBytes(source.key, source.subfolder, source.type) ?: return Thumb.Unavailable
                ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            }
            withContext(decoding) { decode(from, size)?.let { Thumb.Image(stored(it)) } ?: Thumb.Broken }
        }
        // Cleared meanwhile (a refresh, a disconnect): shown, not kept
        if (generation == MediaCache.generation) {
            when (thumb) {
                is Thumb.Image -> cache.put(thumbKey, thumb.bitmap)
                Thumb.Broken -> broken.add(thumbKey)
                Thumb.Unavailable -> Unit
            }
        }
        return thumb
    }

    /** Everything dropped (a refresh, a disconnect, a change of storage): tiles read again ([MediaCache.generation]). */
    internal fun clear() {
        cache.evictAll()
        broken.clear()
        reading.clear()
    }

    /** The picture with its shorter side at [size] (smaller only when the picture is): the tile crops the middle. */
    private fun decode(from: ImageDecoder.Source, size: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(from) { decoder, info, _ ->
            val scale = minOf(1f, size.toFloat() / minOf(info.size.width, info.size.height))
            if (scale < 1f) {
                decoder.setTargetSize(maxOf(1, (info.size.width * scale).roundToInt()), maxOf(1, (info.size.height * scale).roundToInt()))
            }
            // Software here; kept as a hardware bitmap ([stored])
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: Exception) {
        DebugLogger.w(TAG, "Thumbnail not decoded: ${Obfuscator.error(e)}")
        null
    }

    /** The video's first frame with its shorter side at [size]; its length and dimensions kept for the tile and the viewer. */
    private fun videoFrame(key: MediaCacheKey, size: Int, from: (MediaMetadataRetriever) -> Unit): Bitmap? = try {
        MediaMetadataRetriever().use { retriever ->
            from(retriever)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (width > 0 && height > 0) MediaCache.putVideoDimensions(key, VideoDimensions(width, height, durationMs))
            if (width > 0 && height > 0) {
                val scale = minOf(1f, size.toFloat() / minOf(width, height))
                // The frame is fitted in the box, keeping its proportions
                retriever.getScaledFrameAtTime(
                    0,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxOf(1, (width * scale).roundToInt()),
                    maxOf(1, (height * scale).roundToInt())
                )
            } else {
                retriever.getFrameAtTime(0)?.let { scaled(it, size) }
            }
        }
    } catch (e: Exception) {
        DebugLogger.w(TAG, "Video thumbnail not read: ${Obfuscator.error(e)}")
        null
    }

    /** A software bitmap with its shorter side at [size] (as it is when already that small). */
    private fun scaled(bitmap: Bitmap, size: Int): Bitmap {
        val scale = size.toFloat() / minOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        return Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * scale).roundToInt()), maxOf(1, (bitmap.height * scale).roundToInt()), true)
    }

    /**
     * The thumbnail as kept: a hardware bitmap, uploaded to the GPU here, off the screen's threads, instead of by the
     * render thread the first time a tile is drawn while scrolling. Kept as it is where the copy fails. The software one
     * is let go unless it is the full image in [MediaCache] (scaled returns it when already small).
     */
    private fun stored(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.HARDWARE) return bitmap
        return bitmap.copy(Bitmap.Config.HARDWARE, false) ?: bitmap
    }
}
