package com.fluxplayer.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.os.Build.VERSION.SDK_INT
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.decode.ContentMetadata
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import okio.FileSystem
import androidx.core.graphics.get
import com.fluxplayer.app.core.common.LOCAL_VIDEO_THUMBNAIL_PREFIX
import io.github.anilbeesetti.nextlib.mediainfo.MediaThumbnailRetriever
import kotlin.math.abs
import coil3.decode.DecodeUtils
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Size
import coil3.size.pxOrElse
import coil3.util.component1
import coil3.util.component2
import kotlin.math.roundToInt

class VideoThumbnailDecoder(
    private val source: ImageSource,
    private val options: Options,
    private val strategy: ThumbnailStrategy,
    private val diskCache: Lazy<DiskCache?>,
) : Decoder {

    private val diskCacheKey: String
        get() = options.diskCacheKey ?: run {
            val metadata = source.metadata
            // 加前缀与云盘封面隔离：两类缩略图共用同一磁盘缓存时会互相 LRU 淘汰，
            // 导致云盘封面被本地视频帧挤掉（回看时重新走网络）。
            val rawKey = when {
                metadata is ContentMetadata -> metadata.uri.toAndroidUri().toString()
                source.fileSystem === FileSystem.SYSTEM -> source.file().toFile().path
                else -> error("Not supported")
            }
            LOCAL_VIDEO_THUMBNAIL_PREFIX + rawKey
        }

    @OptIn(ExperimentalCoilApi::class)
    override suspend fun decode(): DecodeResult {
        readFromDiskCache()?.use { snapshot ->
            val file = snapshot.data.toFile()

            // Read cached image dimensions (no pixel allocation)
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            file.inputStream().use { BitmapFactory.decodeStream(it, null, boundsOpts) }
            val cachedWidth = boundsOpts.outWidth
            val cachedHeight = boundsOpts.outHeight

            // Determine what size the caller actually wants
            val requestedWidth = options.size.width.pxOrElse { 0 }
            val requestedHeight = options.size.height.pxOrElse { 0 }

            // Cache is sufficient only if requested size <= cached size (or size is unspecified)
            val cacheIsSufficient = (requestedWidth == 0 || requestedWidth <= cachedWidth) &&
                    (requestedHeight == 0 || requestedHeight <= cachedHeight)

            if (cacheIsSufficient) {
                val dstSize = computeDstSize(cachedWidth, cachedHeight)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(
                        srcWidth = cachedWidth,
                        srcHeight = cachedHeight,
                        dstWidth = dstSize.width.pxOrElse { cachedWidth },
                        dstHeight = dstSize.height.pxOrElse { cachedHeight },
                    )
                }
                val sampledBitmap = file.inputStream().use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                if (sampledBitmap != null) {
                    val normalizedBitmap = normalizeBitmap(
                        inBitmap = sampledBitmap,
                        srcWidth = sampledBitmap.width,
                        srcHeight = sampledBitmap.height,
                        dstSize = dstSize,
                    )
                    return DecodeResult(
                        image = normalizedBitmap.toDrawable(options.context.resources).asImage(),
                        isSampled = DecodeUtils.computeSizeMultiplier(
                            srcWidth = cachedWidth,
                            srcHeight = cachedHeight,
                            dstWidth = normalizedBitmap.width,
                            dstHeight = normalizedBitmap.height,
                            scale = options.scale,
                            maxSize = options.maxBitmapSize,
                        ) < 1.0,
                    )
                }
            }
        }

        // Cache miss OR cache insufficient: 优先原生 MediaMetadataRetriever，仅失败时再懒加载 FFmpeg 兜底，
        // 避免绝大多数普通视频白白初始化一遍 FFmpeg 解复用器。
        val rawBitmap = MediaMetadataRetriever().use { nativeRetriever ->
            var lazyFfmpeg: MediaThumbnailRetriever? = null
            fun ffmpeg(): MediaThumbnailRetriever? = lazyFfmpeg ?: runCatching {
                MediaThumbnailRetriever().also {
                    it.setDataSource(source)
                    lazyFfmpeg = it
                }
            }.getOrNull()

            try {
                val nativeReady = runCatching { nativeRetriever.setDataSource(source) }.isSuccess

                // 1. 原生内嵌封面优先（按目标尺寸降采样，防止内嵌大图引发高内存峰值）
                if (nativeReady) {
                    val nativePicture = runCatching { nativeRetriever.embeddedPicture }.getOrNull()
                    val nativePictureBitmap = nativePicture?.let(::decodeSampledByteArray)
                    if (nativePictureBitmap != null) return@use nativePictureBitmap
                }

                // 2. 原生按策略取帧；仅原生取不到有效帧时才懒初始化 FFmpeg 兜底
                val videoDuration = if (nativeReady) {
                    runCatching {
                        nativeRetriever
                            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull()
                    }.getOrNull() ?: 0L
                } else {
                    0L
                }

                val nativeFrame = if (nativeReady) {
                    when (strategy) {
                        is ThumbnailStrategy.FirstFrame -> {
                            runCatching { nativeRetriever.getFrameAtTime(0) }.getOrNull()
                        }

                        is ThumbnailStrategy.FrameAtPercentage -> {
                            val timeUs = (videoDuration * strategy.percentage * 1000).toLong()
                            runCatching { nativeRetriever.getFrameAtTime(timeUs) }.getOrNull()
                        }

                        is ThumbnailStrategy.Hybrid -> {
                            val firstFrame = runCatching { nativeRetriever.getFrameAtTime(0) }.getOrNull()
                            if (firstFrame == null || isSolidColor(firstFrame)) {
                                firstFrame?.recycle()
                                val timeUs = (videoDuration * strategy.percentage * 1000).toLong()
                                runCatching { nativeRetriever.getFrameAtTime(timeUs) }.getOrNull()
                            } else {
                                firstFrame
                            }
                        }
                    }
                } else {
                    null
                }
                if (nativeFrame != null) return@use nativeFrame

                // 3. FFmpeg 兜底：先尝试内嵌封面，再按策略取帧
                val ffmpegRetriever = ffmpeg()
                val ffmpegPicture = ffmpegRetriever?.let { runCatching { it.getEmbeddedPicture() }.getOrNull() }
                val ffmpegPictureBitmap = ffmpegPicture?.let(::decodeSampledByteArray)
                if (ffmpegPictureBitmap != null) return@use ffmpegPictureBitmap

                val ffmpegFrame = ffmpegRetriever?.let { retriever ->
                    when (strategy) {
                        is ThumbnailStrategy.FirstFrame -> {
                            runCatching { retriever.getFrameAtTime(0) }.getOrNull()
                        }

                        is ThumbnailStrategy.FrameAtPercentage,
                        is ThumbnailStrategy.Hybrid,
                        -> {
                            val percentage = when (strategy) {
                                is ThumbnailStrategy.FrameAtPercentage -> strategy.percentage
                                is ThumbnailStrategy.Hybrid -> strategy.percentage
                                is ThumbnailStrategy.FirstFrame -> 0f
                            }
                            val timeUs = (videoDuration * percentage * 1000).toLong()
                            runCatching { retriever.getFrameAtTime(timeUs) }.getOrNull()
                                ?: runCatching { retriever.getFrameAtTime(0) }.getOrNull()
                        }
                    }
                }
                ffmpegFrame ?: throw IllegalStateException("Failed to get video thumbnail.")
            } finally {
                runCatching { lazyFfmpeg?.close() }
            }
        }

        val srcWidth = rawBitmap.width
        val srcHeight = rawBitmap.height
        val dstSize = computeDstSize(srcWidth, srcHeight)
        val scaledBitmap = normalizeBitmap(
            inBitmap = rawBitmap,
            srcWidth = srcWidth,
            srcHeight = srcHeight,
            dstSize = dstSize,
        )

        writeToDiskCache(scaledBitmap)

        return DecodeResult(
            image = scaledBitmap.toDrawable(options.context.resources).asImage(),
            isSampled = DecodeUtils.computeSizeMultiplier(
                srcWidth = srcWidth,
                srcHeight = srcHeight,
                dstWidth = scaledBitmap.width,
                dstHeight = scaledBitmap.height,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            ) < 1.0,
        )
    }

    private fun MediaMetadataRetriever.setDataSource(source: ImageSource) {
        val metadata = source.metadata
        when {
            metadata is ContentMetadata -> {
                setDataSource(options.context, metadata.uri.toAndroidUri())
            }

            source.fileSystem === FileSystem.SYSTEM -> {
                setDataSource(source.file().toFile().path)
            }

            else -> error("Not supported")
        }
    }

    private fun MediaThumbnailRetriever.setDataSource(source: ImageSource) {
        val metadata = source.metadata
        when {
            metadata is ContentMetadata -> {
                setDataSource(options.context, metadata.uri.toAndroidUri())
            }

            source.fileSystem === FileSystem.SYSTEM -> {
                setDataSource(source.file().toFile().path)
            }

            else -> error("Not supported")
        }
    }

    private fun readFromDiskCache(): DiskCache.Snapshot? {
        return if (options.diskCachePolicy.readEnabled) {
            diskCache.value?.openSnapshot(diskCacheKey)
        } else {
            null
        }
    }

    private fun writeToDiskCache(inBitmap: Bitmap) {
        if (!options.diskCachePolicy.writeEnabled) return
        val editor = diskCache.value?.openEditor(diskCacheKey) ?: return
        try {
            editor.data.toFile().outputStream().use { output ->
                inBitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)
            }
            editor.commit()
        } catch (_: Exception) {
            runCatching { editor.abort() }
        }
    }

    private fun normalizeBitmap(inBitmap: Bitmap, srcWidth: Int, srcHeight: Int, dstSize: Size): Bitmap {
        val scale = DecodeUtils.computeSizeMultiplier(
            srcWidth = srcWidth,
            srcHeight = srcHeight,
            dstWidth = dstSize.width.pxOrElse { inBitmap.width },
            dstHeight = dstSize.height.pxOrElse { inBitmap.height },
            scale = options.scale,
            maxSize = options.maxBitmapSize,
        ).toFloat()

        if (scale == 1f) return inBitmap

        val dstWidth = (scale * inBitmap.width).roundToInt()
        val dstHeight = (scale * inBitmap.height).roundToInt()

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val outBitmap = createBitmap(dstWidth, dstHeight, inBitmap.config ?: Bitmap.Config.ARGB_8888)
        outBitmap.applyCanvas {
            scale(scale, scale)
            drawBitmap(inBitmap, 0f, 0f, paint)
        }
        inBitmap.recycle()
        return outBitmap
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun computeDstSize(srcWidth: Int, srcHeight: Int): Size {
        if (srcWidth <= 0 || srcHeight <= 0) return Size.ORIGINAL

        val (dstWidth, dstHeight) = DecodeUtils.computeDstSize(
            srcWidth = srcWidth,
            srcHeight = srcHeight,
            targetSize = options.size,
            scale = options.scale,
            maxSize = options.maxBitmapSize,
        )
        val rawScale = DecodeUtils.computeSizeMultiplier(
            srcWidth = srcWidth,
            srcHeight = srcHeight,
            dstWidth = dstWidth,
            dstHeight = dstHeight,
            scale = options.scale,
            maxSize = options.maxBitmapSize,
        )
        val finalScale = if (options.precision == Precision.INEXACT) {
            rawScale.coerceAtMost(1.0)
        } else {
            rawScale
        }
        return Size(
            (finalScale * srcWidth).roundToInt(),
            (finalScale * srcHeight).roundToInt(),
        )
    }

    private fun decodeSampledByteArray(bytes: ByteArray): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        val dstSize = computeDstSize(boundsOpts.outWidth, boundsOpts.outHeight)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(
                srcWidth = boundsOpts.outWidth,
                srcHeight = boundsOpts.outHeight,
                dstWidth = dstSize.width.pxOrElse { boundsOpts.outWidth },
                dstHeight = dstSize.height.pxOrElse { boundsOpts.outHeight },
            )
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    private fun calculateInSampleSize(srcWidth: Int, srcHeight: Int, dstWidth: Int, dstHeight: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) return 1
        var sampleSize = 1
        val halfWidth = srcWidth / 2
        val halfHeight = srcHeight / 2
        while (halfWidth / sampleSize >= dstWidth && halfHeight / sampleSize >= dstHeight) {
            sampleSize *= 2
        }
        return sampleSize
    }

    class Factory(
        private val thumbnailStrategy: () -> ThumbnailStrategy,
    ) : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            if (!isApplicable(result.mimeType)) return null
            return VideoThumbnailDecoder(
                source = result.source,
                options = options,
                strategy = thumbnailStrategy(),
                diskCache = lazy { imageLoader.diskCache },
            )
        }

        private fun isApplicable(mimeType: String?): Boolean {
            return mimeType != null && mimeType.startsWith("video/")
        }
    }
}

private inline fun <T> MediaMetadataRetriever.use(block: (MediaMetadataRetriever) -> T): T {
    try {
        return block(this)
    } finally {
        // We must call 'close' on API 29+ to avoid a strict mode warning.
        if (SDK_INT >= 29) {
            close()
        } else {
            release()
        }
    }
}

/**
 * Sealed class representing different thumbnail generation strategies
 */
sealed class ThumbnailStrategy {
    data object FirstFrame : ThumbnailStrategy()
    data class FrameAtPercentage(val percentage: Float = 0.33f) : ThumbnailStrategy()
    data class Hybrid(val percentage: Float = 0.33f) : ThumbnailStrategy()
}

/**
 * Checks if a bitmap is mostly a solid color.
 * Uses a scaling approach to sample the center region and compares pixels to the center color.
 * Returns true if [threshold] (default 95%) or more of sampled pixels are similar.
 */
private fun isSolidColor(bitmap: Bitmap, threshold: Float = 0.7f): Boolean {
    val width = bitmap.width
    val height = bitmap.height

    // Sample a grid in the center region (avoiding edges which may be black bars)
    val marginX = width / 10
    val marginY = height / 10
    val sampleAreaRight = width - marginX
    val sampleAreaBottom = height - marginY

    // Create a grid of sample points
    val gridSize = 10
    val stepX = (sampleAreaRight - marginX) / gridSize
    val stepY = (sampleAreaBottom - marginY) / gridSize

    if (stepX <= 0 || stepY <= 0) return false

    val sampledColors = mutableListOf<Int>()

    for (x in 0 until gridSize) {
        for (y in 0 until gridSize) {
            val pixelX = marginX + x * stepX
            val pixelY = marginY + y * stepY
            if (pixelX < width && pixelY < height) {
                sampledColors.add(bitmap[pixelX, pixelY])
            }
        }
    }

    if (sampledColors.isEmpty()) return false

    // Use the first color as reference
    val referenceColor = sampledColors[0]
    val referenceR = (referenceColor shr 16) and 0xFF
    val referenceG = (referenceColor shr 8) and 0xFF
    val referenceB = referenceColor and 0xFF

    // Count similar colors (within a tolerance)
    val tolerance = 30 // RGB tolerance
    val similarCount = sampledColors.count { color ->
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF

        abs(r - referenceR) <= tolerance &&
                abs(g - referenceG) <= tolerance &&
                abs(b - referenceB) <= tolerance
    }

    val similarityRatio = similarCount.toFloat() / sampledColors.size
    return similarityRatio >= threshold
}
