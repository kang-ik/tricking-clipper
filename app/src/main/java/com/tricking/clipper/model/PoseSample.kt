package com.tricking.clipper.model

/** 분석 샘플 한 점: 해당 시각의 엉덩이 좌표(정규화 0~1) */
data class PoseSample(
    val tMs: Long,
    val hipX: Float?,
    val hipY: Float?
)
