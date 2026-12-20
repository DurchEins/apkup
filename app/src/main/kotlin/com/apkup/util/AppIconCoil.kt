package com.apkup.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import coil3.Image
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.memory.MemoryCache
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val APP_ICON_CACHE_KEY_PREFIX: String = "app_icon:"
private const val DEFAULT_APP_ICON_SIZE_PX: Int = 192

data class AppIconModel(val packageName: String)

fun appIconCacheKey(packageName: String): String = "$APP_ICON_CACHE_KEY_PREFIX$packageName"

class AppIconKeyer : Keyer<AppIconModel> {
    override fun key(data: AppIconModel, options: Options): String =
        appIconCacheKey(data.packageName)
}

class AppIconFetcher(
    private val data: AppIconModel,
    private val options: Options,
    private val iconLoader: (Context, String) -> Drawable? = { context, packageName ->
        context.getAppIcon(packageName)
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val drawable = withContext(ioDispatcher) {
            iconLoader(options.context, data.packageName)
        } ?: return null

        val image = drawable.toShareableImage(options)
        return ImageFetchResult(
            image = image,
            isSampled = false,
            dataSource = DataSource.DISK
        )
    }

    private fun Drawable.toShareableImage(options: Options): Image {
        if (this is BitmapDrawable && bitmap != null) {
            return asImage(shareable = true)
        }
        val width = options.size.width.pxOrElse {
            intrinsicWidth.takeIf { it > 0 } ?: DEFAULT_APP_ICON_SIZE_PX
        }.coerceAtLeast(1)
        val height = options.size.height.pxOrElse {
            intrinsicHeight.takeIf { it > 0 } ?: DEFAULT_APP_ICON_SIZE_PX
        }.coerceAtLeast(1)

        val rasterized = runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)?.also { bitmap ->
                val canvas = Canvas(bitmap)
                setBounds(0, 0, width, height)
                draw(canvas)
            }
        }.getOrNull()

        return rasterized?.asImage(shareable = true) ?: asImage(shareable = true)
    }

    class Factory(
        private val iconLoader: (Context, String) -> Drawable? = { context, packageName ->
            context.getAppIcon(packageName)
        },
        private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : Fetcher.Factory<AppIconModel> {
        override fun create(
            data: AppIconModel,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = AppIconFetcher(
            data = data,
            options = options,
            iconLoader = iconLoader,
            ioDispatcher = ioDispatcher
        )
    }
}

fun invalidateAppIconCache(context: Context, packageName: String): Boolean =
    runCatching {
        invalidateAppIconCache(SingletonImageLoader.get(context).memoryCache, packageName)
    }.getOrDefault(false)

fun invalidateAppIconCache(memoryCache: MemoryCache?, packageName: String): Boolean {
    if (memoryCache == null || packageName.isBlank()) return false
    val targetKey = appIconCacheKey(packageName)
    var removed = memoryCache.remove(MemoryCache.Key(targetKey))
    val matchingKeys = memoryCache.keys.filter { it.key == targetKey }
    for (key in matchingKeys) {
        if (memoryCache.remove(key)) {
            removed = true
        }
    }
    return removed
}
