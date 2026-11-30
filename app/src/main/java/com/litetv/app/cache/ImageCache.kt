package com.litetv.app.cache

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import android.widget.ImageView
import com.litetv.app.R
import com.litetv.app.network.HttpClient
import kotlinx.coroutines.*
import java.lang.ref.WeakReference

/**
 * Bounded in-memory image cache for channel logos.
 * Uses LruCache with RGB_565 format to minimize memory usage.
 *
 * Memory budget:
 * - Max 20 entries
 * - Logos downscaled to 96x96 px
 * - RGB_565 format (2 bytes/pixel vs 4 for ARGB_8888)
 * - ~18 KB per logo → ~360 KB total max
 */
class ImageCache private constructor() {

    companion object {
        private const val TAG = "ImageCache"
        private const val MAX_ENTRIES = 20
        private const val TARGET_SIZE = 96  // pixels
        private const val CACHE_SIZE_BYTES = MAX_ENTRIES * TARGET_SIZE * TARGET_SIZE * 2 // RGB_565

        @Volatile
        private var instance: ImageCache? = null

        fun getInstance(): ImageCache {
            return instance ?: synchronized(this) {
                instance ?: ImageCache().also { instance = it }
            }
        }
    }

    private val cache = object : LruCache<String, Bitmap>(CACHE_SIZE_BYTES) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int {
            return bitmap.byteCount
        }
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val loadCoordinator = ImageLoadCoordinator<ImageView>()

    /**
     * Load an image into an ImageView asynchronously.
     * Uses cache if available, otherwise fetches and decodes.
     */
    fun loadImage(url: String, imageView: ImageView) {
        if (url.isEmpty()) {
            imageView.tag = null
            imageView.setImageResource(R.drawable.ic_placeholder)
            return
        }

        // Tag the view with URL to avoid stale loads in RecyclerView
        imageView.tag = url

        // Check cache first
        val cached = cache.get(url)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }

        // Set placeholder while loading
        imageView.setImageResource(R.drawable.ic_placeholder)

        // Deduplicate in-flight requests while registering all waiting views
        if (!loadCoordinator.enqueue(url, imageView)) return

        scope.launch {
            try {
                val bitmap = fetchAndDecode(url)
                val waiters = loadCoordinator.complete(url)

                if (bitmap != null) {
                    cache.put(url, bitmap)
                    withContext(Dispatchers.Main) {
                        for (view in waiters) {
                            // Only set if the ImageView still shows the same URL
                            if (view.tag == url) {
                                view.setImageBitmap(bitmap)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                loadCoordinator.fail(url)
                Log.e(TAG, "Failed to load image: ${url.take(80)}", e)
            }
        }
    }

    /**
     * Fetch and decode a bitmap with downsampling.
     */
    private fun fetchAndDecode(url: String): Bitmap? {
        val bytes = HttpClient.fetchBytes(url, maxSize = 512 * 1024) ?: return null  // 512 KB max per image

        // First pass: get dimensions without decoding
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)

        // Calculate downsampling
        options.apply {
            inSampleSize = calculateInSampleSize(outWidth, outHeight, TARGET_SIZE, TARGET_SIZE)
            inJustDecodeBounds = false
            inPreferredConfig = Bitmap.Config.RGB_565  // 50% less memory than ARGB_8888
        }

        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    /**
     * Calculate the optimal inSampleSize for downsampling.
     */
    private fun calculateInSampleSize(
        srcWidth: Int, srcHeight: Int,
        targetWidth: Int, targetHeight: Int
    ): Int {
        var inSampleSize = 1
        if (srcHeight > targetHeight || srcWidth > targetWidth) {
            val halfHeight = srcHeight / 2
            val halfWidth = srcWidth / 2
            while (halfHeight / inSampleSize >= targetHeight && halfWidth / inSampleSize >= targetWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    /**
     * Clear the cache and cancel pending loads.
     */
    fun clear() {
        cache.evictAll()
        loadCoordinator.clear()
    }
}

/**
 * Coordinates in-flight image requests so duplicate URLs trigger a single fetch
 * while notifying all weakly-referenced waiting views upon completion.
 */
internal class ImageLoadCoordinator<V : Any> {
    private val pendingLoads = HashMap<String, MutableList<WeakReference<V>>>()

    /**
     * Register [view] as waiting for [url].
     * Returns true if this is the first waiter and the caller should start fetching.
     */
    fun enqueue(url: String, view: V): Boolean {
        synchronized(pendingLoads) {
            val existing = pendingLoads[url]
            if (existing != null) {
                existing.add(WeakReference(view))
                return false
            }
            pendingLoads[url] = mutableListOf(WeakReference(view))
            return true
        }
    }

    /**
     * Complete the in-flight request for [url] and return all still-alive waiting views.
     */
    fun complete(url: String): List<V> {
        val refs = synchronized(pendingLoads) { pendingLoads.remove(url) } ?: return emptyList()
        return refs.mapNotNull { it.get() }
    }

    /**
     * Mark the in-flight request for [url] as failed so future requests can retry.
     */
    fun fail(url: String) {
        synchronized(pendingLoads) { pendingLoads.remove(url) }
    }

    fun clear() {
        synchronized(pendingLoads) { pendingLoads.clear() }
    }
}
