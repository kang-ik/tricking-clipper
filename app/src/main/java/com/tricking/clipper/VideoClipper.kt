package com.tricking.clipper

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.tricking.clipper.model.Segment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min

/**
 * Media3 Transformer 로 탐지 구간을 잘라 이어붙인다.
 *  - 16:9 : 원본 비율 그대로 (구간만 잘라 concat)
 *  - 9:16 : 구간별 트릭커 중심(centerX)으로 크롭 후 1080x1920 스케일
 *
 * Media3 의 Crop 은 -1f(왼쪽/위) ~ 1f(오른쪽/아래) 정규화 좌표를 쓴다.
 */
@OptIn(UnstableApi::class)
class VideoClipper(private val context: Context) {

    suspend fun export(
        source: Uri,
        segments: List<Segment>,
        vertical: Boolean,
        sourceWidth: Int,
        sourceHeight: Int,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        require(segments.isNotEmpty()) { "내보낼 구간이 없습니다." }

        val outDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: File(context.cacheDir, "movies").also { it.mkdirs() }
        val name = "tricking_highlight_" + (if (vertical) "9x16" else "16x9") + "_" +
            System.currentTimeMillis() + ".mp4"
        val outputFile = File(outDir, name)
        if (outputFile.exists()) outputFile.delete()

        // 구간 자르기는 MediaItem 의 ClippingConfiguration 으로 지정한다 (media3 1.4.1)
        val editedItems: List<EditedMediaItem> = segments.map { seg ->
            val clippedItem = MediaItem.Builder()
                .setUri(source)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.startMs)
                        .setEndPositionMs(seg.endMs)
                        .build()
                )
                .build()

            val effects: Effects =
                if (vertical) {
                    val w = if (sourceWidth > 0) sourceWidth else 1920
                    val h = if (sourceHeight > 0) sourceHeight else 1080
                    Effects(
                        emptyList(),
                        listOf<Effect>(
                            verticalCrop(seg.centerX, w, h),
                            Presentation.createForWidthAndHeight(
                                1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT
                            )
                        )
                    )
                } else {
                    Effects.EMPTY
                }

            EditedMediaItem.Builder(clippedItem)
                .setEffects(effects)
                .build()
        }

        val sequence = EditedMediaItemSequence(editedItems)
        val composition = Composition.Builder(listOf(sequence)).build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .build()

        val done = CompletableDeferred<Unit>()
        transformer.addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                done.complete(Unit)
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                done.completeExceptionally(exportException)
            }
        })

        val pollJob = launch {
            val holder = ProgressHolder()
            while (isActive) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress / 100f)
                }
                delay(300)
            }
        }

        try {
            transformer.start(composition, outputFile.absolutePath)
            done.await()
        } catch (t: Throwable) {
            if (t is CancellationException) runCatching { transformer.cancel() }
            throw t
        } finally {
            pollJob.cancel()
        }

        onProgress(1f)
        publishToGallery(outputFile)
        outputFile
    }

    /**
     * 9:16 크롭 효과.
     * @param centerX 트릭커의 화면 내 가로 위치 (0=왼쪽, 1=오른쪽)
     */
    fun verticalCrop(centerX: Float, sourceWidth: Int, sourceHeight: Int): Crop {
        if (sourceWidth <= 0 || sourceHeight <= 0) return Crop(-1f, 1f, -1f, 1f)
        val targetW = min(sourceWidth.toFloat(), sourceHeight * 9f / 16f)
        val half = targetW / sourceWidth          // 정규화 반폭 (1.0 = 화면 절반)
        val c = (centerX.coerceIn(0f, 1f) * 2f) - 1f

        var left = c - half
        var right = c + half
        // 프레임 밖으로 넘어가면 안쪽으로 밀기
        if (left < -1f) { right += (-1f - left); left = -1f }
        if (right > 1f) { left -= (right - 1f); right = 1f }
        left = left.coerceIn(-1f, 1f)
        right = right.coerceIn(-1f, 1f)
        // Crop 은 right > left, bottom > top 이어야 런타임 오류가 없다
        if (right - left < 0.02f) { left = -0.01f; right = 0.01f }
        return Crop(left, right, -1f, 1f)
    }

    /** 갤러리(MediaStore)에도 보이게 복사 (Android 10+) */
    private fun publishToGallery(file: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/TrickingClipper")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver
                .insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
    }
}
