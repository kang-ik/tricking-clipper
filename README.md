# 트릭킹 컷 (tricking-clipper)

트릭킹 영상에서 **기술 시도 구간만 자동으로 찾아 잘라 주는** 안드로이드 앱입니다.
온디바이스 MediaPipe Pose Landmarker 로 엉덩이 높이 변화를 분석해 점프 구간을 탐지하고,
Media3 Transformer 로 16:9 / 9:16(세로) 영상을 내보냅니다.

## 폰에 설치하기

1. 아래 Releases 에서 최신 릴리스로 들어갑니다.
   - https://github.com/kang-ik/tricking-clipper/releases
2. `tricking-clipper-debug.apk` 를 내려받습니다. (GitHub 로그인 없이 받을 수 있습니다)
3. 다운로드한 파일을 눌러 설치합니다. 처음이라면 "출처를 알 수 없는 앱 설치 허용"을 켜야 합니다.
4. 앱을 열고 **영상 선택** → 자동 분석 → 구간 확인 → **16:9 저장 / 9:16 저장**.
   갤러리 앱에서 영상을 공유해 "트릭킹 컷"으로 보내도 됩니다.

- 최소 지원: Android 8.0 (API 26) 이상
- 서명: 디버그 키 (테스트용 빌드)

## 직접 빌드하기

JDK 17 + Android SDK 34 가 필요합니다.

```bash
# 포즈 모델(약 5.5MB)은 저장소에 넣지 않고 빌드할 때 내려받습니다
mkdir -p app/src/main/assets
curl -fsSL -o app/src/main/assets/pose_landmarker_lite.task \
  https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task

gradle assembleDebug     # 산출물: app/build/outputs/apk/debug/app-debug.apk
```

Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24 / Compose (BOM 2024.09.03) / MediaPipe tasks-vision 0.10.14 / Media3 1.4.1

### GitHub Actions 로 빌드하려면

`ci/build-apk.yml` 에 워크플로 정의가 준비되어 있습니다.
GitHub Actions 는 `.github/workflows/` 아래 파일만 실행하므로, 이 파일을 그 경로로 옮겨 커밋하면
푸시할 때마다 APK 빌드 + 릴리스가 자동으로 돌아갑니다.

```bash
mkdir -p .github/workflows
git mv ci/build-apk.yml .github/workflows/build-apk.yml   # 또는 복사
git commit -m "Add APK build workflow" && git push
```

> 참고: Pickle 의 GitHub 앱 연결에는 `workflows` 쓰기 권한이 없어 이 경로의 파일은 앱이 대신 커밋할 수 없습니다.
> GitHub 웹에서 직접 만들거나, `workflow` 권한이 있는 토큰으로 푸시해야 합니다.

## 구조

```
app/src/main/java/com/tricking/clipper/
  MainActivity.kt      Compose 화면 (영상 선택·민감도·내보내기·구간 목록)
  ClipperViewModel.kt  상태 관리, 분석/내보내기 오케스트레이션
  PoseAnalyzer.kt      MediaPipe 관절 추적 + 점프 구간 탐지 알고리즘
  VideoClipper.kt      Media3 Transformer 로 자르기/이어붙이기/9:16 크롭
  model/               PoseSample, Segment, AnalysisOptions
```

알고리즘과 파라미터 설명은 `README_ANDROID_빌드가이드.md` 를 참고하세요.
