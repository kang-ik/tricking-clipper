package com.tricking.clipper.model

/**
 * 자동 탐지된 기술 시도 구간.
 *
 * @param startMs  패딩(도약 직전 여유)까지 적용된 실제 컷 시작
 * @param endMs    패딩(착지 후 여유)까지 적용된 실제 컷 끝
 * @param coreStartMs 관절 분석이 잡아낸 동작 본체 시작
 * @param coreEndMs   동작 본체 끝
 * @param peakMs   최고점(엉덩이가 가장 높았던 순간)
 * @param score    0~1 신뢰도
 * @param centerX  9:16 크롭 중심 (0=왼쪽, 1=오른쪽). 트릭커 엉덩이 x 중앙값
 */
data class Segment(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val coreStartMs: Long,
    val coreEndMs: Long,
    val peakMs: Long,
    val score: Float,
    val centerX: Float = 0.5f
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)
}

/** 분석 옵션 (민감도·패딩) */
data class AnalysisOptions(
    val analyzeFps: Int = 8,
    val threshold: Float = 1.0f,     // 작을수록 민감
    val preMs: Long = 600,
    val postMs: Long = 1_200,
    val mergeGapMs: Long = 400,
    val minDurationMs: Long = 450,
    val maxSegments: Int = 0
)
