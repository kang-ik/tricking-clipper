package com.tricking.clipper

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tricking.clipper.model.AnalysisOptions
import com.tricking.clipper.model.Segment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ClipperUiState(
    val videoUri: Uri? = null,
    val videoName: String = "",
    val durationMs: Long = 0L,
    val analyzing: Boolean = false,
    val analysisProgress: Float = 0f,
    val segments: List<Segment> = emptyList(),
    val sensitivity: Float = 1.0f,
    val vertical: Boolean = false,
    val exporting: Boolean = false,
    val exportProgress: Float = 0f,
    val output: File? = null,
    val message: String = "",
    val fatalError: String? = null
)

class ClipperViewModel(app: Application) : AndroidViewModel(app) {

    private var analyzer: PoseAnalyzer? = null
    private var analyzerError: String? = null
    private var lastAnalysis: PoseAnalyzer.AnalysisResult? = null
    private val clipper = VideoClipper(app)

    private val _state = MutableStateFlow(ClipperUiState())
    val state: StateFlow<ClipperUiState> = _state.asStateFlow()

    init {
        runCatching { PoseAnalyzer(app) }
            .onSuccess { analyzer = it }
            .onFailure { analyzerError = it.message }
        _state.update { it.copy(fatalError = analyzerError) }
    }

    fun openVideo(uri: Uri) {
        val a = analyzer
        if (a == null) {
            _state.update { it.copy(fatalError = analyzerError ?: "포즈 모델을 불러오지 못했습니다.") }
            return
        }
        viewModelScope.launch {
            val name = runCatching {
                getApplication<Application>().contentResolver
                    .query(uri, null, null, null, null)?.use { c ->
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                    }
            }.getOrNull() ?: "video.mp4"

            val duration = withContext(Dispatchers.IO) { runCatching { a.durationMs(uri) }.getOrDefault(0L) }
            _state.update {
                it.copy(
                    videoUri = uri, videoName = name, durationMs = duration,
                    segments = emptyList(), output = null, message = ""
                )
            }
            analyze()
        }
    }

    fun analyze() {
        val a = analyzer ?: return
        val uri = _state.value.videoUri ?: return
        if (_state.value.analyzing) return

        viewModelScope.launch {
            _state.update { it.copy(analyzing = true, analysisProgress = 0f, message = "") }
            runCatching {
                val result = a.analyzeSamples(uri) { p ->
                    _state.update { it.copy(analysisProgress = p) }
                }
                lastAnalysis = result
                a.detect(result, options())
            }.onSuccess { segs ->
                _state.update {
                    it.copy(
                        analyzing = false, analysisProgress = 1f, segments = segs,
                        message = if (segs.isEmpty())
                            "기술 구간을 찾지 못했어요. 민감도를 왼쪽으로 낮춰 다시 시도해 보세요."
                        else "기술 구간 ${segs.size}개를 찾았습니다."
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(analyzing = false, message = "분석 실패: ${e.message}")
                }
            }
        }
    }

    /** 민감도 변경 → 재분석 없이 즉시 재탐지 */
    fun setSensitivity(value: Float) {
        val a = analyzer ?: return
        val result = lastAnalysis ?: return
        val segs = a.detect(result, options(threshold = value))
        _state.update {
            it.copy(
                sensitivity = value, segments = segs,
                message = "구간 ${segs.size}개 (민감도 ${"%.2f".format(value)})"
            )
        }
    }

    fun setVertical(v: Boolean) = _state.update { it.copy(vertical = v) }

    fun export(vertical: Boolean) {
        val a = analyzer ?: return
        val s = _state.value
        val uri = s.videoUri ?: return
        if (s.segments.isEmpty() || s.exporting) return

        viewModelScope.launch {
            _state.update { it.copy(exporting = true, exportProgress = 0f, message = "내보내는 중…") }
            runCatching {
                val size = withContext(Dispatchers.IO) { a.frameSize(uri) }
                clipper.export(
                    source = uri,
                    segments = s.segments,
                    vertical = vertical,
                    sourceWidth = size.first,
                    sourceHeight = size.second
                ) { p -> _state.update { it.copy(exportProgress = p) } }
            }.onSuccess { file ->
                _state.update {
                    it.copy(
                        exporting = false, exportProgress = 1f, output = file,
                        message = "저장 완료: ${file.name}"
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(exporting = false, message = "내보내기 실패: ${e.message}")
                }
            }
        }
    }

    private fun options(threshold: Float = _state.value.sensitivity) = AnalysisOptions(
        analyzeFps = BuildConfig.ANALYZE_FPS,
        threshold = threshold
    )

    override fun onCleared() {
        analyzer?.close()
        super.onCleared()
    }
}
