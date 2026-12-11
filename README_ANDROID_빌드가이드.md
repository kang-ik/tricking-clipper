# 트릭킹 자동 컷 — Android 앱 (프로토타입 3번)

폰에서 바로 쓰는 버전입니다. 갤러리 영상을 고르면 **온디바이스 MediaPipe Pose**로
기술 구간을 찾고, **Media3 Transformer**로 잘라 이어붙인 mp4(16:9 / 9:16)를 만듭니다.
서버가 필요 없고 영상이 기기 밖으로 나가지 않습니다.

```
앱 화면
 ┌─────────────────────────────┐
 │ 🎬 트릭킹 자동 컷            │
 │ [ 영상 선택 ]                │
 │ tricking.mp4 · 03:12         │
 │ ▓▓▓▓▓▓░░░░  관절 분석 중… 62% │
 │ 민감도 ────●────  1.00       │
 │ 9:16 세로로 저장      [ON]   │
 │ [16:9 저장]  [9:16 저장]      │
 │ 1  00:12.4 ~ 00:16.1  3.7초  │
 │ 2  00:24.0 ~ 00:27.6  3.6초  │
 └─────────────────────────────┘
```

---

## 1. 폴더 구조

```
tricking-clipper/android/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── assets/
        │   └── 모델파일_넣는곳.txt        ← 포즈 모델을 여기에 넣습니다
        ├── res/values/
        │   ├── strings.xml
        │   └── themes.xml
        └── java/com/tricking/clipper/
            ├── MainActivity.kt            Compose UI
            ├── ClipperViewModel.kt        상태/분석/내보내기 오케스트레이션
            ├── PoseAnalyzer.kt            MediaPipe 관절 추적 + 구간 탐지
            ├── VideoClipper.kt            Media3 Transformer 컷/크롭/병합
            └── model/
                ├── Segment.kt             구간 + 분석 옵션
                └── PoseSample.kt          샘플 1점
```

---

## 2. 빌드 준비

### 2-1. 필요한 것

| 항목 | 버전 |
|---|---|
| Android Studio | Ladybug(2024.2) 이상 권장 |
| JDK | 17 (Android Studio 내장) |
| Gradle | 8.7 이상 (AGP 8.5.2) |
| Android SDK | compileSdk 34, minSdk 26 |

### 2-2. 모델 파일 넣기 (필수)

`app/src/main/assets/pose_landmarker_lite.task` 를 받아 넣습니다.

```bash
# macOS / Linux
curl -L -o app/src/main/assets/pose_landmarker_lite.task \
  https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task
```

```powershell
# Windows PowerShell
Invoke-WebRequest -Uri "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task" -OutFile "app\src\main\assets\pose_landmarker_lite.task"
```

정확도가 더 필요하면 `pose_landmarker_full.task` 를 넣고 `app/build.gradle.kts` 의
`POSE_MODEL_ASSET` 값을 바꿉니다.

### 2-3. 열고 빌드

1. Android Studio → **Open** → 이 `android/` 폴더 선택
2. Gradle 동기화가 끝날 때까지 대기 (MediaPipe·Media3 자동 다운로드)
3. Run ▶ (실기기 권장 — 에뮬레이터는 관절 추적이 느립니다)

명령줄로 빌드하려면:

```bash
cd tricking-clipper/android
gradle wrapper --gradle-version 8.7     # wrapper가 없을 때 한 번
./gradlew assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

> 이 소스는 Android Studio에서 처음 열 때 Gradle wrapper가 자동 생성됩니다.
> 저장소에 wrapper jar(바이너리)를 넣지 않았기 때문입니다.

---

## 3. 동작 원리

### 3-1. 분석 (PoseAnalyzer)

1. `MediaMetadataRetriever.getFrameAtTime()` 으로 초당 8장(설정값) 샘플링
2. 각 프레임을 MediaPipe `PoseLandmarker`(RunningMode.VIDEO)에 넣어
   엉덩이(23·24)·어깨(11·12)·발목(27·28) 좌표를 얻음
3. 엉덩이 y를 0.1초 이동평균으로 스무딩 → 서 있는 위치(80퍼센타일) 대비 **상승 높이** 계산
4. 상승 높이가 임계값(기본 화면 높이의 5% × 민감도)을 넘고, 도약 전 급상승이 있으면 **최고점(apex)** 으로 기록
5. 최고점 앞뒤로 높이가 임계값의 45% 아래로 내려가는 지점까지 확장 = 동작 본체
6. `--pre`(0.6초) / `--post`(1.2초) 패딩 → 0.4초 이하 간격 병합 → 0.45초 미만 제거
7. 신뢰도 = (높이 비율) × (상승량 비율), 구간별 9:16 크롭 중심 = 엉덩이 x 중앙값

민감도 슬라이더는 **재분석 없이** 캐시된 샘플로 재탐지합니다(즉시 반영).

### 3-2. 컷 (VideoClipper)

| 출력 | 방법 |
|---|---|
| 16:9 | 구간마다 `ClippingConfiguration(startMs, endMs)` → `EditedMediaItemSequence` 로 이어붙임 |
| 9:16 | 16:9 + `Crop(left, right, -1f, 1f)` 로 트릭커 중심 크롭 → `Presentation.createForWidthAndHeight(1080, 1920, LAYOUT_SCALE_TO_FIT)` |

- Crop 좌표는 -1(왼쪽 끝) ~ 1(오른쪽 끝) 정규화 값입니다.
  크롭 폭 = min(영상폭, 높이×9/16), 중심 = 구간의 `centerX`.
- 완성 파일은 `Movies/TrickingClipper/`(Android 10+)와 앱 전용 폴더에 저장됩니다.

---

## 4. 검증 상태 (중요)

| 항목 | 결과 |
|---|---|
| 구조·문법·괄호 균형 검사 | 통과 (Kotlin 9개 파일) |
| API 사용 확인 | Media3 `Crop`/`Presentation`/`Composition`, MediaPipe `PoseLandmarker` 공식 문서 기준 |
| **실제 컴파일** | **이 작업 환경에 JDK/Android SDK가 없어 수행하지 못했습니다.** Android Studio에서 첫 빌드 시 확인 필요 |

즉 "Android Studio에서 바로 열 수 있는 완성된 프로젝트 구조"까지 만들었고,
마지막 컴파일 확인만 사용자 환경에서 필요합니다. 첫 빌드에서 나올 수 있는
가장 흔한 문제와 대처:

| 증상 | 원인 / 대처 |
|---|---|
| `포즈 모델이 없습니다` | assets에 `.task` 파일 미복사 → 2-2 단계 |
| `Unresolved reference: Crop` | `media3-effect` 의존성 누락 → app/build.gradle.kts 확인 |
| Gradle 동기화 실패 | JDK 17 / Gradle 8.7+ 확인 |
| 에뮬레이터에서 매우 느림 | 실기기 사용, `ANALYZE_FPS` 를 5로 낮춤 |

---

## 5. 다음 단계 (2단계 로드맵)

- 프레임 추출을 `MediaExtractor` + `MediaCodec` + `ImageReader` 로 교체 (10배 빠름)
- 착지 자세 유지 여부로 성공/실패 자동 분류
- 최고점 구간 자동 슬로우모션, 발끝 궤적 잔상
- 전용 60/120fps 녹화 UI, 기술 이름 자동 인식
