package com.tricking.clipper

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.tricking.clipper.model.AnalysisOptions
import com.tricking.clipper.model.PoseSample
import com.tricking.clipper.model.Segment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min

/**
 * MediaPipe Pose Landmarker 로 영상을 훑으며 "기술 시도 구간"을 찾는다.
 *
 * 신호: 엉덩이(23·24) 평균 y. 서 있는 위치(80퍼센타일)보다 위로 올라간 높이와
 *       도약 전 급상승량으로 점프를 판정한다. (PC 버전과 같은 알고리즘)
 *
 * 프로토타입은 MediaMetadataRetriever 로 프레임을 뽑는다(느리지만 코드가 짧다).
 * 2단계에서는 MediaExtractor + MediaCodec(ImageReader) 로 바꾸면 훨씬 빨라진다.
 */
class PoseAnalyzer(private val context: Context) : Closeable {

    data class AnalysisResult(
        val samples: List<PoseSample>,
        val durationMs: Long
    )

    private val landmarker: PoseLandmarker

    init {
        check(assetExists(BuildConfig.POSE_MODEL_ASSET)) {
            "포즈 모델이 없습니다: app/src/main/assets/${BuildConfig.POSE_MODEL_ASSET}\n" +
                "README_ANDROID_빌드가이드.md 의 '2) 모델 파일 넣기'를 따라 주세요."
        }
        val base = BaseOptions.builder()
            .setModelAssetPath(BuildConfig.POSE_MODEL_ASSET)
            .build()
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.VIDEO)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setNumPoses(1)
            .build()
        landmarker = PoseLandmarker.createFromOptions(context, options)
    }

    private fun assetExists(name: String): Boolean = runCatching {
        context.assets.open(name).use { true }
    }.getOrDefault(false)

    /** 영상 길이(ms) */
    fun durationMs(uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            r.release()
        }
    }

    /** 화면 기준 해상도(px). 회전 메타데이터 반영. */
    fun frameSize(uri: Uri): Pair<Int, Int> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) h to w else w to h
        } finally {
            r.release()
        }
    }

    /**
     * 영상을 샘플링해 관절 좌표 시계열을 만든다.
     * @param onProgress 0f~1f
     */
    suspend fun analyzeSamples(
        uri: Uri,
        analyzeFps: Int = BuildConfig.ANALYZE_FPS,
        onProgress: (Float) -> Unit = {}
    ): AnalysisResult = withContext(Dispatchers.Default) {
        val retriever = MediaMetadataRetriever()
        val samples = ArrayList<PoseSample>(1024)
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            require(duration > 0) { "영상 길이를 읽을 수 없습니다." }

            val stepMs = (1000L / analyzeFps.coerceIn(1, 30)).coerceAtLeast(30L)
            var t = 0L
            var lastReport = 0L

            while (t < duration) {
                currentCoroutineContext().ensureActive()

                val bitmap: Bitmap? = retriever.getFrameAtTime(
                    t * 1000, MediaMetadataRetriever.OPTION_CLOSEST
                )
                if (bitmap != null) {
                    val image = BitmapImageBuilder(bitmap).build()
                    val result = runCatching { landmarker.detectForVideo(image, t) }.getOrNull()
                    bitmap.recycle()

                    var hipX: Float? = null
                    var hipY: Float? = null
                    val poses = result?.landmarks()
                    if (!poses.isNullOrEmpty() && poses[0].size > 24) {
                        val lm = poses[0]
                        hipX = avgX(lm, 23, 24)
                        hipY = avgY(lm, 23, 24)
                        val vis = (lm[23].visibility().orElse(0f) + lm[24].visibility().orElse(0f)) / 2f
                        if (vis < 0.3f) { hipX = null; hipY = null }
                    }
                    samples.add(PoseSample(t, hipX, hipY))
                }

                if (t - lastReport >= 250) {
                    onProgress((t.toFloat() / duration).coerceIn(0f, 1f))
                    lastReport = t
                }
                t += stepMs
            }
            onProgress(1f)
            AnalysisResult(samples, duration)
        } finally {
            retriever.release()
        }
    }

    /** 샘플 시계열에서 기술 구간을 뽑는다 (민감도 바꿀 때 재사용). */
    fun detect(result: AnalysisResult, options: AnalysisOptions): List<Segment> {
        val samples = result.samples
        if (samples.size < 5) return emptyList()

        val stepMs = (samples[1].tMs - samples[0].tMs).coerceAtLeast(1L)
        val hipY = fillMissing(samples.map { it.hipY })
        val hipX = fillMissing(samples.map { it.hipX ?: 0.5f })
        val win = max(3, (100L / stepMs).toInt() or 1)
        val smoothY = smooth(hipY, win)

        val baseline = percentile(smoothY, 80f)
        val thresholdHeight = (0.05f * options.threshold).coerceIn(0.012f, 0.25f)
        val minPeak = thresholdHeight * 1.6f
        val heights = smoothY.map { baseline - it }

        // 1) 후보 피크 (최고점)
        val peaks = ArrayList<Int>()
        for (i in 1 until heights.size - 1) {
            if (heights[i] < minPeak) continue
            val lo = max(0, i - 3)
            val hi = min(heights.size, i + 4)
            val localMax = heights.subList(lo, hi).maxOrNull() ?: heights[i]
            if (heights[i] >= localMax - 1e-6f) {
                val last = peaks.lastOrNull()
                if (last != null && samples[i].tMs - samples[last].tMs < 250) {
                    if (heights[i] > heights[last]) peaks[peaks.size - 1] = i
                } else {
                    peaks.add(i)
                }
            }
        }

        // 2) 앞뒤 확장 + 신뢰도
        val raw = ArrayList<Segment>()
        for (pi in peaks) {
            val loThr = thresholdHeight * 0.45f
            var a = pi
            while (a > 0 && heights[a] > loThr) a--
            var b = pi
            while (b < heights.size - 1 && heights[b] > loThr) b++

            val preLo = max(0, pi - (350L / stepMs).toInt())
            val rise = heights[pi] - (heights.subList(preLo, pi + 1).minOrNull() ?: 0f)
            val score = (heights[pi] / max(minPeak, 1e-6f)).coerceIn(0f, 1f) *
                (rise / max(thresholdHeight, 1e-6f)).coerceIn(0f, 1f)

            raw.add(
                Segment(
                    index = 0,
                    startMs = samples[a].tMs,
                    endMs = samples[b].tMs,
                    coreStartMs = samples[a].tMs,
                    coreEndMs = samples[b].tMs,
                    peakMs = samples[pi].tMs,
                    score = score,
                    centerX = median(hipX.subList(a, b + 1))
                )
            )
        }

        // 3) 패딩 → 병합 → 최소 길이
        val padded = raw.map {
            it.copy(
                startMs = (it.coreStartMs - options.preMs).coerceAtLeast(0L),
                endMs = (it.coreEndMs + options.postMs).coerceAtMost(result.durationMs)
            )
        }.sortedBy { it.startMs }

        val merged = ArrayList<Segment>()
        for (s in padded) {
            val last = merged.lastOrNull()
            if (last != null && s.startMs - last.endMs <= options.mergeGapMs) {
                merged[merged.size - 1] = last.copy(
                    endMs = max(last.endMs, s.endMs),
                    coreEndMs = max(last.coreEndMs, s.coreEndMs),
                    peakMs = if (s.score > last.score) s.peakMs else last.peakMs,
                    centerX = if (s.score > last.score) s.centerX else last.centerX,
                    score = max(last.score, s.score)
                )
            } else {
                merged.add(s)
            }
        }

        var out = merged.filter { it.durationMs >= options.minDurationMs }
        if (out.isEmpty() && merged.isNotEmpty()) {
            out = listOf(merged.maxByOrNull { it.durationMs }!!)
        }
        if (options.maxSegments > 0 && out.size > options.maxSegments) {
            out = out.sortedByDescending { it.score }.take(options.maxSegments).sortedBy { it.startMs }
        }
        return out.mapIndexed { i, s -> s.copy(index = i + 1) }
    }

    // ---------------- 수치 유틸 ----------------

    private fun avgY(lm: List<NormalizedLandmark>, a: Int, b: Int): Float? {
        val ys = ArrayList<Float>(2)
        if (lm[a].visibility().orElse(1f) >= 0.3f) ys.add(lm[a].y())
        if (lm[b].visibility().orElse(1f) >= 0.3f) ys.add(lm[b].y())
        return if (ys.isEmpty()) null else ys.average().toFloat()
    }

    private fun avgX(lm: List<NormalizedLandmark>, a: Int, b: Int): Float? {
        val xs = ArrayList<Float>(2)
        if (lm[a].visibility().orElse(1f) >= 0.3f) xs.add(lm[a].x())
        if (lm[b].visibility().orElse(1f) >= 0.3f) xs.add(lm[b].x())
        return if (xs.isEmpty()) null else xs.average().toFloat()
    }

    private fun fillMissing(values: List<Float?>): List<Float> {
        var last = values.firstOrNull { it != null } ?: 0f
        return values.map { v ->
            if (v != null) { last = v; v } else last
        }
    }

    private fun smooth(values: List<Float>, window: Int): List<Float> {
        if (window <= 1) return values
        val half = window / 2
        return values.indices.map { i ->
            val a = max(0, i - half)
            val b = min(values.size, i + half + 1)
            var sum = 0f
            for (j in a until b) sum += values[j]
            sum / (b - a)
        }
    }

    private fun percentile(values: List<Float>, q: Float): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        if (sorted.size == 1) return sorted[0]
        val pos = (sorted.size - 1) * (q / 100f).coerceIn(0f, 1f)
        val lo = pos.toInt()
        val hi = min(lo + 1, sorted.size - 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
    }

    private fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0.5f
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2f else s[m]
    }

    override fun close() {
        runCatching { landmarker.close() }
    }
}
