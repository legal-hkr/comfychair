package sh.hnet.comfychair.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import sh.hnet.comfychair.ComfyUIClient
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.util.Obfuscator

/**
 * Stable cache key for media items.
 * Uses promptId + filename to survive index changes during deletions.
 */
data class MediaCacheKey(
    val promptId: String,
    val filename: String
) {
    val keyString: String get() = "${promptId}_$filename"

    /** Obfuscated form for the debug log, which users may export and share. */
    val logString: String get() = "${Obfuscator.promptId(promptId)}/${Obfuscator.filename(filename)}"
    override fun toString(): String = logString
}

/**
 * Cached video dimensions.
 * Used to avoid repeated MediaMetadataRetriever calls in VideoPlayer.
 */
data class VideoDimensions(
    val width: Int,
    val height: Int,
    // The video's length, for the duration badge on its tile (Gallery, source sheet); null if the file doesn't say
    val durationMs: Long? = null
)

/**
 * Prefetch priority levels - lower value = higher priority
 */
enum class PrefetchPriority(val value: Int) {
    ADJACENT(1),    // N±1 from current
    NEARBY(2),      // N±2 from current
    DISTANT(3)      // N±3 from current
}

/**
 * Identifies which screen is currently controlling cache priorities.
 * MediaViewer takes precedence when open.
 */
enum class ActiveView {
    GALLERY,
    MEDIA_VIEWER
}

/**
 * Prefetch request with priority ordering
 */
data class PrefetchRequest(
    val key: MediaCacheKey,
    val isVideo: Boolean,
    val subfolder: String,
    val type: String,
    val priority: PrefetchPriority,
    val timestamp: Long = System.currentTimeMillis(),
    // The Gallery's: its thumbnail at this tile size (GalleryThumbnails), not the full image; 0 for the viewer's
    val thumbPx: Int = 0
) : Comparable<PrefetchRequest> {
    override fun compareTo(other: PrefetchRequest): Int {
        val priorityCompare = priority.value.compareTo(other.priority.value)
        return if (priorityCompare != 0) priorityCompare
        else timestamp.compareTo(other.timestamp)
    }
}

/**
 * Centralized media cache singleton for Gallery and MediaViewer.
 *
 * Supports two caching modes:
 * - Memory-first (default): In-memory caching with priority-based eviction and prefetching
 * - Disk-first: Write to disk cache, read from disk when needed (minimal RAM for low-end devices)
 *
 * Provides:
 * - A bitmap cache of full images for the viewer (the Gallery's tiles have their own thumbnails, GalleryThumbnails),
 *   and in memory-first mode the files as they came, so a tile's picture opens without fetching it again
 * - Priority-based eviction to protect items near current view position
 * - Smart prefetching with priority queue
 */
object MediaCache {

    private const val TAG = "MediaCache"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Accessor for shared client from ConnectionManager
    private val comfyUIClient: ComfyUIClient?
        get() = ConnectionManager.clientOrNull

    // Context for temp file operations (set once when first needed)
    private var applicationContext: Context? = null
    private var isPrefetchWorkersStarted = false

    // Caching mode - true for memory-first (default), false for disk-first
    // Read from IO threads; a switch to memory-only must be seen by a write about to happen
    @Volatile
    private var isMemoryFirstMode = true

    // Memory budget: 1/4 of max heap for full images (the viewer's; the grid draws GalleryThumbnails), 1/8 for video
    // bytes, 1/6 for image files as they came
    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val bitmapCacheSize = maxMemoryKb / 4
    private val videoCacheSize = maxMemoryKb / 8

    // Full images, for the viewer
    private val bitmapCache = PriorityLruCache<String, Bitmap>(
        maxSize = bitmapCacheSize,
        sizeOf = { _, bitmap -> bitmap.byteCount / 1024 }
    )

    // Video bytes cache (separate data type)
    private val videoCache = PriorityLruCache<String, ByteArray>(
        maxSize = videoCacheSize,
        sizeOf = { _, bytes -> bytes.size / 1024 }
    )

    // Image files as they came (memory-first mode): the Gallery's thumbnails are decoded from them, and the viewer
    // opens a tile's picture from them without fetching it again. Compressed, a fraction of the decoded image
    // By the Gallery's priorities, so the files of the tiles on screen outlast those of the rows prefetched around them
    private val encodedCache = PriorityLruCache<String, ByteArray>(
        maxSize = maxMemoryKb / 6,
        sizeOf = { _, bytes -> maxOf(1, bytes.size / 1024) }
    )

    // The Gallery's last priorities by key (updateGalleryPosition), for files kept after it set them
    @Volatile
    private var galleryPriorities: Map<String, Int> = emptyMap()

    // Full images being loaded, by key: the viewer's page and its current item ask at once, and decode it once
    private val imageLoads = ConcurrentHashMap<String, Deferred<Bitmap?>>()

    // Disk cache directory name
    private const val DISK_CACHE_DIR = "gallery_cache"

    /**
     * Bumped whenever the caches are cleared (a refresh, a disconnect, the caches deleted): what's shown loads again
     * (tiles that showed a failure retry), and readings started before don't keep what they read. Snapshot state, so
     * composables keyed on it follow.
     */
    var generation by mutableIntStateOf(0)
        private set

    /**
     * Bumped when the connection to the server is open again: tiles that couldn't be fetched while it was gone try again
     * (nothing is cleared, so what was read answers at once). Snapshot state, as [generation].
     */
    var reconnections by mutableIntStateOf(0)
        private set

    /** The WebSocket is open (again). */
    fun connectionOpened() {
        reconnections++
    }

    /** The caches were cleared: waiters on prefetches released (they fetch themselves), thumbnails dropped. */
    private fun cleared() {
        // First: a reading finishing meanwhile doesn't keep what it read in the emptied caches
        generation++
        imageLoads.clear()
        galleryPriorities = emptyMap()
        releaseWaiters()
        GalleryThumbnails.clear()
    }

    /**
     * Set the caching mode.
     * @param enabled true for memory-first (default), false for disk-first
     */
    fun setMemoryFirstMode(enabled: Boolean) {
        if (isMemoryFirstMode == enabled) return  // No change

        if (!enabled) {
            // Switching TO disk-first: clear in-memory caches
            // Gallery content is fetched from server on-demand, no migration needed
            bitmapCache.evictAll()
            videoCache.evictAll()
            videoUriCache.clear()
            videoDimensionsCache.clear()
            encodedCache.evictAll()
            prefetchQueue.clear()
            inProgressKeys.clear()
            // Tiles read again: video lengths were dropped with the dimensions
            cleared()
        } else {
            // Switching TO memory-first (privacy mode): clear disk cache
            // This ensures no gallery data persists on disk when user chooses memory-first. The mode first: a write
            // finishing meanwhile sees it and removes its file (writeToDisk)
            isMemoryFirstMode = true
            applicationContext?.let { context ->
                try {
                    getDiskCacheDir(context).deleteRecursively()
                } catch (_: Exception) {
                    // Ignore deletion failures
                }
            }
        }

        isMemoryFirstMode = enabled
    }

    /**
     * Check if memory-first mode is enabled.
     */
    fun isMemoryFirstMode(): Boolean = isMemoryFirstMode

    /** Whether the gallery/viewer disk cache holds any files. */
    fun hasDiskCache(context: Context): Boolean =
        File(context.cacheDir, DISK_CACHE_DIR).listFiles()?.isNotEmpty() == true

    /**
     * Delete the gallery/viewer disk cache, for memory-only storage. Unlike switching modes, this
     * also removes files left when the app starts in memory mode.
     */
    fun deleteDiskCache(context: Context) {
        try {
            File(context.cacheDir, DISK_CACHE_DIR).deleteRecursively()
        } catch (_: Exception) {
            // Ignore deletion failures
        }
    }

    /**
     * Get the disk cache directory.
     */
    private fun getDiskCacheDir(context: Context): File {
        return File(context.cacheDir, DISK_CACHE_DIR).apply { mkdirs() }
    }

    /**
     * Get the disk cache file for a given key.
     */
    private fun getDiskCacheFile(context: Context, key: MediaCacheKey, isVideo: Boolean): File {
        val ext = if (isVideo) "mp4" else "png"
        return File(getDiskCacheDir(context), "${key.keyString}.$ext")
    }

    /**
     * Check if an item exists in disk cache.
     */
    private fun existsInDiskCache(context: Context, key: MediaCacheKey, isVideo: Boolean): Boolean {
        return getDiskCacheFile(context, key, isVideo).exists()
    }

    /**
     * Read a bitmap from disk cache.
     */
    private fun readBitmapFromDisk(context: Context, key: MediaCacheKey): Bitmap? {
        return try {
            val file = getDiskCacheFile(context, key, false)
            if (file.exists()) {
                BitmapFactory.decodeFile(file.absolutePath)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Writes a disk cache file whole or not at all: into a file beside it, then renamed over it. Two writers (a tile and
     * the viewer) or a reader meanwhile never meet a half-written file.
     */
    private val partFiles = AtomicLong()

    private fun writeToDisk(file: File, bytes: ByteArray) {
        val part = File(file.parentFile, "${file.name}.${partFiles.incrementAndGet()}.part")
        try {
            part.writeBytes(bytes)
            if (!part.renameTo(file)) part.delete()
            // Switched to memory-only meanwhile (its folder already deleted): nothing may stay on the device
            if (isMemoryFirstMode) file.delete()
        } catch (_: Exception) {
            // Ignore write failures
            part.delete()
        }
    }

    /**
     * Read video bytes from disk cache.
     */
    private fun readVideoBytesFromDisk(context: Context, key: MediaCacheKey): ByteArray? {
        return try {
            val file = getDiskCacheFile(context, key, true)
            if (file.exists()) {
                file.readBytes()
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Write video bytes to disk cache.
     */
    private fun writeVideoToDisk(context: Context, key: MediaCacheKey, bytes: ByteArray) {
        writeToDisk(getDiskCacheFile(context, key, true), bytes)
    }

    /** The item's file in the disk cache (disk-first mode), read from there instead of into memory; null if none. */
    internal fun diskFile(key: MediaCacheKey, isVideo: Boolean): File? {
        if (isMemoryFirstMode) return null
        val context = applicationContext ?: return null
        return getDiskCacheFile(context, key, isVideo).takeIf { it.exists() }
    }

    // Cache of video URIs (lightweight - just stores Uri references)
    private val videoUriCache = ConcurrentHashMap<String, Uri>()

    // Cache of video dimensions for VideoPlayer
    private val videoDimensionsCache = ConcurrentHashMap<String, VideoDimensions>()


    // Prefetching infrastructure
    private val prefetchQueue = PriorityBlockingQueue<PrefetchRequest>()
    private val inProgressKeys = ConcurrentHashMap.newKeySet<String>()

    private const val MAX_CONCURRENT_PREFETCH = 3

    // Active view tracking - MediaViewer takes precedence when open
    private var activeView = ActiveView.GALLERY

    /**
     * Set which view is currently active for priority management.
     * MediaViewer takes precedence when open.
     */
    fun setActiveView(view: ActiveView) {
        activeView = view
    }

    /**
     * Check if a specific view is currently active.
     */
    fun isActiveView(view: ActiveView): Boolean = activeView == view

    /**
     * Ensure prefetch workers are running.
     * Called when cache operations start that may need prefetching.
     */
    fun ensureInitialized(context: Context) {
        if (applicationContext == null) {
            applicationContext = context.applicationContext
        }
        if (!isPrefetchWorkersStarted) {
            startPrefetchWorkers()
            isPrefetchWorkersStarted = true
        }
    }

    // Bitmap operations

    /**
     * Get bitmap from cache (sync).
     */
    fun getBitmap(key: MediaCacheKey): Bitmap? {
        return bitmapCache.get(key.keyString)
    }

    /**
     * Put bitmap into cache with optional priority.
     */
    fun putBitmap(key: MediaCacheKey, bitmap: Bitmap, priority: Int = PriorityLruCache.PRIORITY_DEFAULT) {
        bitmapCache.put(key.keyString, bitmap, priority)
    }

    // Navigation priorities

    /**
     * Update bitmap priorities based on current navigation position.
     * Call this when user swipes to a new page in MediaViewer.
     *
     * @param currentIndex Index of the currently viewed item
     * @param allKeys All keys in viewing order
     */
    fun updateNavigationPriorities(currentIndex: Int, allKeys: List<MediaCacheKey>) {
        val priorityMap = mutableMapOf<String, Int>()

        for ((index, key) in allKeys.withIndex()) {
            val distance = kotlin.math.abs(index - currentIndex)
            val priority = when (distance) {
                0 -> PriorityLruCache.PRIORITY_CURRENT
                1 -> PriorityLruCache.PRIORITY_ADJACENT
                2 -> PriorityLruCache.PRIORITY_NEARBY
                3 -> PriorityLruCache.PRIORITY_DISTANT
                else -> PriorityLruCache.PRIORITY_DEFAULT
            }
            priorityMap[key.keyString] = priority
        }

        bitmapCache.updateAllPriorities(priorityMap)
    }

    /**
     * Update priorities based on gallery scroll position.
     * Uses a wider window than MediaViewer since more items are visible at once.
     *
     * @param firstVisibleIndex Index of first visible item in gallery grid
     * @param visibleItemCount Number of items currently visible on screen
     * @param allItems All gallery items for priority calculation
     * @param columnsInGrid Number of columns in the grid (for row-based calculations)
     * @param thumbPx The tiles' size in pixels: their thumbnails are prefetched (GalleryThumbnails)
     */
    fun updateGalleryPosition(
        firstVisibleIndex: Int,
        visibleItemCount: Int,
        allItems: List<PrefetchItem>,
        columnsInGrid: Int,
        thumbPx: Int
    ) {
        if (allItems.isEmpty()) return

        val lastVisibleIndex = (firstVisibleIndex + visibleItemCount - 1).coerceAtMost(allItems.size - 1)
        val centerIndex = firstVisibleIndex + (visibleItemCount / 2)

        val priorityMap = mutableMapOf<String, Int>()

        for ((index, item) in allItems.withIndex()) {
            val distanceFromCenter = kotlin.math.abs(index - centerIndex)
            val rowDistance = distanceFromCenter / columnsInGrid

            val priority = when {
                // Visible items get highest priority
                index in firstVisibleIndex..lastVisibleIndex ->
                    PriorityLruCache.PRIORITY_CURRENT
                // ±1 row from visible
                rowDistance <= 1 -> PriorityLruCache.PRIORITY_ADJACENT
                // ±2 rows from visible
                rowDistance <= 2 -> PriorityLruCache.PRIORITY_NEARBY
                // ±3 rows from visible
                rowDistance <= 3 -> PriorityLruCache.PRIORITY_DISTANT
                else -> PriorityLruCache.PRIORITY_DEFAULT
            }
            priorityMap[item.key.keyString] = priority
        }

        bitmapCache.updateAllPriorities(priorityMap)
        encodedCache.updateAllPriorities(priorityMap)
        galleryPriorities = priorityMap

        // Trigger prefetch for items in buffer zone
        prefetchGalleryItems(firstVisibleIndex, visibleItemCount, columnsInGrid, allItems, thumbPx)
    }

    /**
     * Prefetch gallery items around visible area.
     */
    private fun prefetchGalleryItems(
        firstVisibleIndex: Int,
        visibleItemCount: Int,
        columnsInGrid: Int,
        allItems: List<PrefetchItem>,
        thumbPx: Int
    ) {
        val bufferRows = 3
        val bufferItems = bufferRows * columnsInGrid

        val startIndex = (firstVisibleIndex - bufferItems).coerceAtLeast(0)
        val endIndex = (firstVisibleIndex + visibleItemCount + bufferItems).coerceAtMost(allItems.size)

        // Build set of keys that should be prefetched with their priorities
        val desiredPrefetches = mutableMapOf<String, Pair<PrefetchItem, PrefetchPriority>>()

        for (i in startIndex until endIndex) {
            val item = allItems[i]
            val keyStr = item.key.keyString

            // Skip if already cached
            if (isCached(item.key, item.isVideo, thumbPx)) continue
            // Skip if already in progress
            if (inProgressKeys.contains(keyStr)) continue

            val distanceFromFirst = kotlin.math.abs(i - firstVisibleIndex)
            val priority = when {
                i in firstVisibleIndex until (firstVisibleIndex + visibleItemCount) ->
                    PrefetchPriority.ADJACENT
                distanceFromFirst <= columnsInGrid * 2 -> PrefetchPriority.NEARBY
                else -> PrefetchPriority.DISTANT
            }

            desiredPrefetches[keyStr] = item to priority
        }

        // Merge approach: remove outdated requests, keep existing ones in range
        val iterator = prefetchQueue.iterator()
        while (iterator.hasNext()) {
            val request = iterator.next()
            val keyStr = request.key.keyString
            // Out of the range, the viewer's, or for another tile size: removed
            if (!desiredPrefetches.containsKey(keyStr) || request.thumbPx != thumbPx) {
                iterator.remove()
            } else {
                // Item already queued - remove from desired to avoid re-adding
                desiredPrefetches.remove(keyStr)
            }
        }

        // Add only new prefetch requests
        for ((_, itemAndPriority) in desiredPrefetches) {
            val (item, priority) = itemAndPriority
            prefetchQueue.offer(PrefetchRequest(
                key = item.key,
                isVideo = item.isVideo,
                subfolder = item.subfolder,
                type = item.type,
                priority = priority,
                thumbPx = thumbPx
            ))
        }
    }

    /**
     * Initial prefetch for gallery startup: the thumbnails of the first N items, at the tiles' size, with high priority.
     */
    fun initialPrefetch(items: List<PrefetchItem>, thumbPx: Int) {
        for (item in items) {
            val keyStr = item.key.keyString
            if (!isCached(item.key, item.isVideo, thumbPx) && !inProgressKeys.contains(keyStr)) {
                prefetchQueue.offer(PrefetchRequest(
                    key = item.key,
                    isVideo = item.isVideo,
                    subfolder = item.subfolder,
                    type = item.type,
                    priority = PrefetchPriority.ADJACENT,
                    thumbPx = thumbPx
                ))
            }
        }
    }

    /**
     * Fetch bitmap with caching.
     * Returns cached version immediately if available.
     * In disk-first mode, checks disk cache first then fetches from server and saves to disk.
     * In offline mode (no client), only returns cached content.
     */
    suspend fun fetchBitmap(
        key: MediaCacheKey,
        isVideo: Boolean,
        subfolder: String,
        type: String,
        priority: Int = PriorityLruCache.PRIORITY_DEFAULT
    ): Bitmap? {
        // An image as the viewer's: the full image, from the caches when there (offline too), else fetched
        if (!isVideo) return fetchImage(key, subfolder, type, priority)

        val keyStr = key.keyString
        val context = applicationContext ?: return null
        val client = comfyUIClient  // May be null in offline mode

        if (isMemoryFirstMode) {
            // Memory-first: check memory cache first
            bitmapCache.get(keyStr)?.let {
                DebugLogger.d(TAG, "fetchBitmap: ${key.logString} from memory cache -> HIT")
                return it
            }

            // No client in offline mode - can't fetch from server
            if (client == null) {
                DebugLogger.d(TAG, "fetchBitmap: ${key.logString} -> no client (offline), cache MISS")
                return null
            }

            return withContext(Dispatchers.IO) {
                fetchVideoBitmap(key, subfolder, type, client, context, priority)
            }
        } else {
            // Disk-first: check disk cache first, fetch and save to disk if not found
            return withContext(Dispatchers.IO) {
                // Check disk cache first (works in offline mode!): the cached video's first frame
                if (existsInDiskCache(context, key, true)) {
                    val videoBytes = readVideoBytesFromDisk(context, key)
                    if (videoBytes != null) {
                        DebugLogger.d(TAG, "fetchBitmap: ${key.logString} video from disk cache -> HIT")
                        val (_, thumbnail) = extractVideoData(keyStr, videoBytes, context)
                        return@withContext thumbnail
                    }
                }

                // No client in offline mode - can't fetch from server
                if (client == null) {
                    DebugLogger.d(TAG, "fetchBitmap: ${key.logString} -> no client (offline), disk cache MISS")
                    return@withContext null
                }

                // Fetch from server
                DebugLogger.d(TAG, "fetchBitmap: ${key.logString} -> fetching from server")
                fetchVideoBitmapDiskFirst(key, subfolder, type, client, context)
            }
        }
    }

    private suspend fun fetchVideoBitmap(
        key: MediaCacheKey,
        subfolder: String,
        type: String,
        client: ComfyUIClient,
        context: Context,
        priority: Int
    ): Bitmap? {
        val keyStr = key.keyString

        // Check if thumbnail is already cached - avoid redundant extraction
        bitmapCache.get(keyStr)?.let { return it }

        // Check if we have video bytes cached
        var videoBytes = videoCache.get(keyStr)

        if (videoBytes == null) {
            // Fetch video bytes
            videoBytes = suspendCancellableCoroutine { continuation ->
                client.fetchVideo(key.filename, subfolder, type) { bytes, _ ->
                    continuation.resume(bytes)
                }
            }

            // Cache the video bytes
            videoBytes?.let { videoCache.put(keyStr, it, PriorityLruCache.PRIORITY_DEFAULT) }
        }

        if (videoBytes == null) return null

        // Double-check bitmap cache (another thread might have extracted while we fetched)
        bitmapCache.get(keyStr)?.let { return it }

        // Extract and cache thumbnail and dimensions
        val (dimensions, thumbnail) = extractVideoData(keyStr, videoBytes, context)
        dimensions?.let { videoDimensionsCache[keyStr] = it }
        thumbnail?.let { bitmapCache.put(keyStr, it, priority) }

        return thumbnail
    }

    // Disk-first versions of fetch methods

    private suspend fun fetchVideoBitmapDiskFirst(
        key: MediaCacheKey,
        subfolder: String,
        type: String,
        client: ComfyUIClient,
        context: Context
    ): Bitmap? {
        val keyStr = key.keyString

        // Fetch video bytes
        val videoBytes = suspendCancellableCoroutine<ByteArray?> { continuation ->
            client.fetchVideo(key.filename, subfolder, type) { bytes, _ ->
                continuation.resume(bytes)
            }
        } ?: return null

        // Write video to disk cache
        writeVideoToDisk(context, key, videoBytes)

        // Extract and return thumbnail (don't cache dimensions in memory for disk-first)
        val (_, thumbnail) = extractVideoData(keyStr, videoBytes, context)
        return thumbnail
    }

    // Full-size image operations

    /**
     * Fetch full-size image with caching.
     * In disk-first mode, checks disk cache first then fetches from server and saves to disk.
     * In offline mode (no client), only returns cached content.
     *
     * @param priority Cache priority level (default: PRIORITY_CURRENT for direct requests)
     */
    suspend fun fetchImage(
        key: MediaCacheKey,
        subfolder: String,
        type: String,
        priority: Int = PriorityLruCache.PRIORITY_CURRENT
    ): Bitmap? {
        val keyStr = key.keyString
        if (isMemoryFirstMode) {
            bitmapCache.get(keyStr)?.let {
                DebugLogger.d(TAG, "fetchImage: ${key.logString} from memory cache -> HIT")
                return it
            }
        }
        // One load per image, whoever asks; a caller canceled leaves it to the others (and to the cache)
        val load = imageLoads.computeIfAbsent(keyStr) {
            scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { loadImage(key, subfolder, type, priority) }
        }
        load.invokeOnCompletion { imageLoads.remove(keyStr, load) }
        load.start()
        return load.await()
    }

    private suspend fun loadImage(key: MediaCacheKey, subfolder: String, type: String, priority: Int): Bitmap? {
        val keyStr = key.keyString
        val context = applicationContext ?: return null

        if (isMemoryFirstMode) {
            bitmapCache.get(keyStr)?.let { return it }
            // The file a tile was read from, if still kept: decoded, not fetched again (offline too)
            val bitmap = encodedCache.get(keyStr)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                ?: run {
                    // No client in offline mode - can't fetch from server
                    val client = comfyUIClient ?: run {
                        DebugLogger.d(TAG, "fetchImage: ${key.logString} -> no client (offline), cache MISS")
                        return null
                    }
                    suspendCancellableCoroutine<Bitmap?> { continuation ->
                        client.fetchImage(key.filename, subfolder, type) { bmp, _ ->
                            continuation.resume(bmp)
                        }
                    }
                }
            bitmap?.let { bitmapCache.put(keyStr, it, priority) }
            return bitmap
        }

        // Disk-first: from the disk cache (offline too), else the file fetched and written there as it came
        readBitmapFromDisk(context, key)?.let {
            DebugLogger.d(TAG, "fetchImage: ${key.logString} from disk cache -> HIT")
            return it
        }
        val bytes = fetchImageBytes(key, subfolder, type) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /**
     * An image file as it came, for the Gallery's thumbnails: in memory-first mode kept in memory (the viewer opens
     * from it too), in disk-first mode on disk as it came. Null when it can't be had: offline and not stored, or the
     * server didn't answer.
     */
    suspend fun fetchImageBytes(key: MediaCacheKey, subfolder: String, type: String): ByteArray? {
        val context = applicationContext ?: return null
        val keyStr = key.keyString
        val generationAtStart = generation
        if (isMemoryFirstMode) encodedCache.get(keyStr)?.let { return it }
        return withContext(Dispatchers.IO) {
            if (!isMemoryFirstMode) {
                getDiskCacheFile(context, key, false).takeIf { it.exists() }?.let { file ->
                    runCatching { file.readBytes() }.getOrNull()?.let { return@withContext it }
                }
            }
            val client = comfyUIClient ?: return@withContext null
            val bytes = suspendCancellableCoroutine<ByteArray?> { continuation ->
                client.fetchRawBytes(key.filename, subfolder, type) { bytes, _ ->
                    continuation.resume(bytes)
                }
            } ?: return@withContext null
            // Cleared meanwhile: shown, not kept
            if (generationAtStart == generation) {
                if (isMemoryFirstMode) {
                    encodedCache.put(keyStr, bytes, galleryPriorities[keyStr] ?: PriorityLruCache.PRIORITY_DEFAULT)
                } else {
                    // The file as it came: the disk cache reads it back whatever its format
                    writeToDisk(getDiskCacheFile(context, key, false), bytes)
                }
            }
            bytes
        }
    }

    // Video operations

    /**
     * Get video bytes from memory cache (sync).
     */
    fun getVideoBytes(key: MediaCacheKey): ByteArray? {
        return videoCache.get(key.keyString)
    }

    /**
     * Fetch video bytes with caching.
     * In disk-first mode, checks disk cache first then fetches from server and saves to disk.
     * In offline mode (no client), only returns cached content.
     */
    suspend fun fetchVideoBytes(
        key: MediaCacheKey,
        subfolder: String,
        type: String
    ): ByteArray? {
        val context = applicationContext ?: return null
        val client = comfyUIClient  // May be null in offline mode

        if (isMemoryFirstMode) {
            // Memory-first: check memory cache first
            videoCache.get(key.keyString)?.let {
                DebugLogger.d(TAG, "fetchVideoBytes: ${key.logString} from memory cache -> HIT")
                return it
            }

            // No client in offline mode - can't fetch from server
            if (client == null) {
                DebugLogger.d(TAG, "fetchVideoBytes: ${key.logString} -> no client (offline), cache MISS")
                return null
            }

            return withContext(Dispatchers.IO) {
                val bytes = suspendCancellableCoroutine { continuation ->
                    client.fetchVideo(key.filename, subfolder, type) { videoBytes, _ ->
                        continuation.resume(videoBytes)
                    }
                }

                bytes?.let { videoCache.put(key.keyString, it, PriorityLruCache.PRIORITY_DEFAULT) }
                bytes
            }
        } else {
            // Disk-first: check disk cache first, fetch and save to disk if not found
            return withContext(Dispatchers.IO) {
                readVideoBytesFromDisk(context, key)?.let {
                    DebugLogger.d(TAG, "fetchVideoBytes: ${key.logString} from disk cache -> HIT")
                    return@withContext it
                }

                // No client in offline mode - can't fetch from server
                if (client == null) {
                    DebugLogger.d(TAG, "fetchVideoBytes: ${key.logString} -> no client (offline), disk cache MISS")
                    return@withContext null
                }

                DebugLogger.d(TAG, "fetchVideoBytes: ${key.logString} -> fetching from server")
                val bytes = suspendCancellableCoroutine { continuation ->
                    client.fetchVideo(key.filename, subfolder, type) { videoBytes, _ ->
                        continuation.resume(videoBytes)
                    }
                }

                bytes?.let { writeVideoToDisk(context, key, it) }
                bytes
            }
        }
    }

    /**
     * Get cached video URI if available (sync).
     * Returns null if URI not yet created - call getVideoUri to create it.
     */
    fun getCachedVideoUri(key: MediaCacheKey): Uri? {
        return videoUriCache[key.keyString]
    }

    /**
     * Get cached video dimensions if available (sync).
     * Used by VideoPlayer to avoid repeated MediaMetadataRetriever calls.
     */
    fun getVideoDimensions(key: MediaCacheKey): VideoDimensions? {
        return videoDimensionsCache[key.keyString]
    }

    /** A video's length once its thumbnail was made, for its duration badge; null before or unknown. */
    fun getVideoDurationMs(key: MediaCacheKey): Long? = videoDimensionsCache[key.keyString]?.durationMs

    /** A video's dimensions and length, read where its thumbnail was made (GalleryThumbnails). */
    internal fun putVideoDimensions(key: MediaCacheKey, dimensions: VideoDimensions) {
        videoDimensionsCache[key.keyString] = dimensions
    }

    /**
     * Get video URI for ExoPlayer playback.
     * In memory-first mode, returns an in-memory URI (see InMemoryVideo), nothing is written to disk.
     * In disk-first mode, returns URI directly to the cached file.
     * Returns null if bytes not cached - call fetchVideoBytes first.
     */
    suspend fun getVideoUri(key: MediaCacheKey, context: Context): Uri? {
        val keyStr = key.keyString

        if (isMemoryFirstMode) {
            // Memory-first: return cached URI if available
            videoUriCache[keyStr]?.let { return it }

            if (videoCache.get(keyStr) == null) return null

            // Play straight from RAM; cache the URI for future use
            val uri = InMemoryVideo.uriFor("cache_$keyStr") { videoCache.get(keyStr) }
            videoUriCache[keyStr] = uri
            return uri
        } else {
            // Disk-first: return URI directly to the cached file
            return withContext(Dispatchers.IO) {
                try {
                    val file = getDiskCacheFile(context, key, true)
                    if (file.exists()) {
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                    } else null
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    /**
     * Fetch video and return URI for playback.
     * Caches bytes, extracts metadata, and creates temp file.
     */
    suspend fun fetchVideoUri(
        key: MediaCacheKey,
        subfolder: String,
        type: String,
        context: Context
    ): Uri? {
        val keyStr = key.keyString

        // Ensure bytes are cached
        val bytes = fetchVideoBytes(key, subfolder, type) ?: return null

        // Extract and cache dimensions and the full first frame if not already cached (the Gallery's thumbnail gives the
        // dimensions, but its frame is small: the viewer's player stands on the full one)
        if (!videoDimensionsCache.containsKey(keyStr) || bitmapCache.get(keyStr) == null) {
            withContext(Dispatchers.IO) {
                val (dimensions, thumbnail) = extractVideoData(keyStr, bytes, context)
                dimensions?.let { videoDimensionsCache[keyStr] = it }
                thumbnail?.let { bitmapCache.put(keyStr, it, PriorityLruCache.PRIORITY_DEFAULT) }
            }
        }

        return getVideoUri(key, context)
    }

    // Prefetching

    // Track completion callbacks for in-progress fetches
    private val completionCallbacks = ConcurrentHashMap<String, MutableList<() -> Unit>>()

    /**
     * Request prefetching of adjacent items.
     * Call this when the user navigates to a new item.
     * Does not clear the queue - instead reprioritizes existing requests.
     */
    fun prefetchAround(
        currentIndex: Int,
        allItems: List<PrefetchItem>
    ) {
        // Build set of keys that should be prefetched with their priorities
        val desiredPrefetches = mutableMapOf<String, Pair<PrefetchItem, PrefetchPriority>>()

        val indicesToPrefetch = listOf(
            currentIndex - 1 to PrefetchPriority.ADJACENT,
            currentIndex + 1 to PrefetchPriority.ADJACENT,
            currentIndex - 2 to PrefetchPriority.NEARBY,
            currentIndex + 2 to PrefetchPriority.NEARBY,
            currentIndex - 3 to PrefetchPriority.DISTANT,
            currentIndex + 3 to PrefetchPriority.DISTANT
        )

        for ((index, priority) in indicesToPrefetch) {
            if (index in allItems.indices) {
                val item = allItems[index]
                val keyStr = item.key.keyString
                // Skip if already cached
                if (!isCached(item.key, item.isVideo)) {
                    desiredPrefetches[keyStr] = item to priority
                }
            }
        }

        // Remove outdated requests from queue (items no longer in desired range)
        val iterator = prefetchQueue.iterator()
        while (iterator.hasNext()) {
            val request = iterator.next()
            val keyStr = request.key.keyString
            // Out of the range, or the Gallery's thumbnails: removed
            if (!desiredPrefetches.containsKey(keyStr) || request.thumbPx != 0) {
                iterator.remove()
            } else {
                // Item already queued - remove from desired to avoid re-adding
                desiredPrefetches.remove(keyStr)
            }
        }

        // Add new prefetch requests
        for ((keyStr, itemAndPriority) in desiredPrefetches) {
            val (item, priority) = itemAndPriority
            // Skip if already in progress
            if (inProgressKeys.contains(keyStr)) {
                continue
            }

            prefetchQueue.offer(PrefetchRequest(
                key = item.key,
                isVideo = item.isVideo,
                subfolder = item.subfolder,
                type = item.type,
                priority = priority
            ))
        }
    }

    /**
     * Check if a prefetch is currently in progress for the given key.
     */
    fun isPrefetchInProgress(key: MediaCacheKey): Boolean {
        return inProgressKeys.contains(key.keyString)
    }

    /**
     * Wait for an in-progress prefetch to complete.
     * Returns immediately if no prefetch is in progress.
     */
    suspend fun awaitPrefetchCompletion(key: MediaCacheKey) {
        val keyStr = key.keyString
        if (!inProgressKeys.contains(keyStr)) return

        suspendCancellableCoroutine { continuation ->
            val callbacks = completionCallbacks.getOrPut(keyStr) { mutableListOf() }
            val callback: () -> Unit = { continuation.resume(Unit) }
            synchronized(callbacks) {
                // Double-check in case it completed while we were setting up
                if (!inProgressKeys.contains(keyStr)) {
                    continuation.resume(Unit)
                } else {
                    callbacks.add(callback)
                }
            }

            continuation.invokeOnCancellation {
                synchronized(callbacks) {
                    callbacks.remove(callback)
                }
            }
        }
    }

    /**
     * Data class for prefetch item info
     */
    data class PrefetchItem(
        val key: MediaCacheKey,
        val isVideo: Boolean,
        val subfolder: String,
        val type: String
    )

    private fun isCached(key: MediaCacheKey, isVideo: Boolean, thumbPx: Int = 0): Boolean {
        if (thumbPx > 0) return GalleryThumbnails.peek(key, thumbPx) != null
        if (isMemoryFirstMode) {
            // Memory-first: check in-memory cache
            val keyStr = key.keyString
            return if (isVideo) {
                videoCache.get(keyStr) != null
            } else {
                bitmapCache.get(keyStr) != null
            }
        } else {
            // Disk-first: check disk cache
            val context = applicationContext ?: return false
            return existsInDiskCache(context, key, isVideo)
        }
    }

    private fun startPrefetchWorkers() {
        repeat(MAX_CONCURRENT_PREFETCH) {
            scope.launch {
                while (isActive) {
                    val request = prefetchQueue.poll()

                    if (request != null) {
                        val keyStr = request.key.keyString

                        if (!isCached(request.key, request.isVideo, request.thumbPx) &&
                            inProgressKeys.add(keyStr)) {

                            try {
                                // Convert PrefetchPriority to PriorityLruCache priority
                                val cachePriority = when (request.priority) {
                                    PrefetchPriority.ADJACENT -> PriorityLruCache.PRIORITY_ADJACENT
                                    PrefetchPriority.NEARBY -> PriorityLruCache.PRIORITY_NEARBY
                                    PrefetchPriority.DISTANT -> PriorityLruCache.PRIORITY_DISTANT
                                }

                                if (request.thumbPx > 0) {
                                    // The Gallery's: the tile's thumbnail, shared with the tile if it asks meanwhile
                                    GalleryThumbnails.load(
                                        GalleryThumbnails.Source(request.key, request.isVideo, request.subfolder, request.type),
                                        request.thumbPx
                                    )
                                } else if (request.isVideo) {
                                    // Fetch bytes and create URI so video is ready to play
                                    val context = applicationContext
                                    if (context != null) {
                                        fetchVideoUri(request.key, request.subfolder, request.type, context)
                                    } else {
                                        fetchVideoBytes(request.key, request.subfolder, request.type)
                                    }
                                } else {
                                    fetchImage(request.key, request.subfolder, request.type, cachePriority)
                                }
                            } finally {
                                inProgressKeys.remove(keyStr)
                                notifyPrefetchComplete(keyStr)
                            }
                        }
                    } else {
                        delay(100) // Wait before checking again
                    }
                }
            }
        }
    }

    /**
     * Notify all waiting callbacks that a prefetch has completed.
     */
    private fun notifyPrefetchComplete(keyStr: String) {
        val callbacks = completionCallbacks.remove(keyStr) ?: return
        synchronized(callbacks) {
            callbacks.forEach { it.invoke() }
        }
    }

    /**
     * Everyone waiting for a prefetch let go: the caches are being cleared, and the prefetch's own completion would find
     * no one (a tile waiting for it stayed empty). They then fetch themselves.
     */
    private fun releaseWaiters() {
        completionCallbacks.keys.toList().forEach { keyStr -> notifyPrefetchComplete(keyStr) }
    }

    // Cache management

    /**
     * Remove item from all caches (after deletion).
     * In disk-first mode, also removes from disk cache.
     */
    fun evict(key: MediaCacheKey) {
        val keyStr = key.keyString
        GalleryThumbnails.forget(key)
        bitmapCache.remove(keyStr)
        videoCache.remove(keyStr)
        encodedCache.remove(keyStr)
        videoUriCache.remove(keyStr)
        videoDimensionsCache.remove(keyStr)

        // In disk-first mode, also remove from disk
        if (!isMemoryFirstMode) {
            applicationContext?.let { context ->
                try {
                    getDiskCacheFile(context, key, false).delete()
                    getDiskCacheFile(context, key, true).delete()
                } catch (_: Exception) {
                    // Ignore deletion failures
                }
            }
        }
    }

    /**
     * Clear all caches (memory and disk).
     */
    fun clearAll() {
        bitmapCache.evictAll()
        videoCache.evictAll()
        videoUriCache.clear()
        videoDimensionsCache.clear()
        encodedCache.evictAll()
        prefetchQueue.clear()
        inProgressKeys.clear()
        cleared()

        // Also clear disk cache
        applicationContext?.let { context ->
            try {
                getDiskCacheDir(context).deleteRecursively()
            } catch (_: Exception) {
                // Ignore deletion failures
            }
        }
    }

    /**
     * Clear bitmap and video thumbnail caches for refresh.
     * This forces thumbnails to be re-fetched from the server.
     * In disk-first mode, also clears the disk cache.
     */
    fun clearForRefresh() {
        bitmapCache.evictAll()
        videoCache.evictAll()
        videoDimensionsCache.clear()
        encodedCache.evictAll()
        prefetchQueue.clear()
        inProgressKeys.clear()
        cleared()

        // In disk-first mode, also clear disk cache
        if (!isMemoryFirstMode) {
            applicationContext?.let { context ->
                try {
                    getDiskCacheDir(context).deleteRecursively()
                } catch (_: Exception) {
                    // Ignore deletion failures
                }
            }
        }
    }

    /**
     * Reset cache (on logout/disconnect).
     * Called by ConnectionManager when disconnecting.
     * Only clears memory caches - disk cache is preserved for offline mode.
     * Note: isMemoryFirstMode is NOT reset - it's a user preference that persists across sessions.
     */
    fun reset() {
        // Only clear memory caches, NOT disk cache (needed for offline mode)
        bitmapCache.evictAll()
        videoCache.evictAll()
        videoUriCache.clear()
        videoDimensionsCache.clear()
        encodedCache.evictAll()
        prefetchQueue.clear()
        inProgressKeys.clear()
        cleared()

        applicationContext = null
        isPrefetchWorkersStarted = false
        // Don't reset isMemoryFirstMode - it's a user preference loaded from AppSettings
        // Don't delete disk cache - it's needed for offline mode
    }

    // Utilities

    /**
     * Extract video dimensions and thumbnail from video bytes, read from RAM (no temp file).
     * Returns Pair of (dimensions, thumbnail) - either may be null on error.
     *
     * @param keyStr Cache key of the video (unused, kept for call-site symmetry)
     * @param videoBytes The video bytes to extract from
     * @param context Android context
     */
    @Suppress("UNUSED_PARAMETER")
    private fun extractVideoData(keyStr: String, videoBytes: ByteArray, context: Context): Pair<VideoDimensions?, Bitmap?> {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(InMemoryVideo.ByteArrayMediaDataSource(videoBytes))
            val thumbnail = retriever.getFrameAtTime(0)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                ?: thumbnail?.width ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                ?: thumbnail?.height ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            retriever.release()
            // Kept on every path that extracts (some callers only want the thumbnail)
            val dimensions = VideoDimensions(width, height, durationMs)
            videoDimensionsCache[keyStr] = dimensions
            Pair(dimensions, thumbnail)
        } catch (_: Exception) {
            Pair(null, null)
        }
    }
}
