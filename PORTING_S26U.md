# Galaxy S26 Ultra (Snapdragon 8 Elite Gen 5) 포팅 및 빌드 안내

이 포크는 원본 [joykst96/anima-phone](https://github.com/joykst96/anima-phone)을 **Galaxy S26 Ultra (Snapdragon 8 Elite Gen 5 / SM8850 / SM8850-AC, Hexagon HTP v81)** 대상으로 구성하고, Project Tagging Workbench의 프롬프트 도감·공분산 추천과 선택형 Kagami-24k 태그 분석기를 통합한 버전입니다.

## 1. 원본(8 Gen 2 / HTP v73) 대비 변경 사항

| 항목 | 원본 (`anima-phone`) | 이 포크 (`anima-phone-s26u`) |
|---|---|---|
| 허용 SoC (`Build.SOC_MODEL`) | `SM8550` (8 Gen 2) | `SM8850`, `SM8850-AC` 등 `SM8850*` (8 Elite Gen 5) |
| QNN HTP 라이브러리 | `libQnnHtpV73Stub.so` / `Skel.so` | `libQnnHtpV81Stub.so` / `Skel.so` (qnn-runtime 2.53.0 포함) |
| QNN 컴파일 파라미터 | `soc_model=43`, `htp_arch=73` | `soc_model=87`, `htp_arch=81` (기존 v73 캐시도 HTP v81 호환 실행 실측 확인) |
| Android 17 링커 경로 | `$libs:/vendor/lib64` | `$libs:/system/lib64:/vendor/lib64` (`liblog.so` ↔ 시스템 `libc++.so` 심볼 호환) |
| 해상도 · 스텝 · CFG | 512급 / 1024급 토글, 8스텝 고정, CFG 1.0 고정 | **3단 슬라이더(512급 · 768급 · 1024급)**, 스텝 `4..24`(기본 8), CFG `1.0..7.0`(기본 1.0) |
| WAI-ANIMA 모델 지원 | 미지원 | **사이드바에서 QNN 변환 폴더(`wai-anima`) 불러오기** 지원 (원본 `.safetensors`는 QNN 변환 후 NPU 실행 가능) |
| 메인 UI 구성 | 단일 스크롤 화면 | **메인(캔버스 + 예상 Depth + 프롬프트) / 왼쪽 사이드바(크기·스텝·CFG·모델·참조·LoRA·시드)** |
| 프롬프트 도감 · 설명 | `tags.tsv` 자동완성만 | Workbench 12카테고리·87소분류·745태그 상세 설명 + **770장 태그 카드 일러스트(`tag_cards.pak`)** |
| 공분산 연산 · 예상 Depth | 없음 | 743×743 베르누이 공분산(`Cov`)·`φ`·리프트(`×`) 실시간 연산 + **744장 OpenPose 예상 Depth(`pose_depth.pak`)** |
| Kagami-24k 태그 분석 | 없음 | **선택 항목**(기본 OFF): 설정에서 켜고 `Redstonexs/kagami-24k` 내려받기/폴더 불러오기 후 온디바이스 분석 (`runner/kagami.cpp` → `libanima_kagami.so`) |

## 2. 엔진 및 APK 빌드

준비물(`pkg/ort-android`, `pkg/qnn-runtime-2.53`, `pkg/ndk`)은 원본 [MAINTENANCE.md](MAINTENANCE.md)와 동일합니다. `qnn-runtime 2.53.0` AAR에 HTP v81 라이브러리(`libQnnHtpV81Stub.so`, `libQnnHtpV81Skel.so`)가 이미 들어 있습니다.

```sh
# 1) NPU 생성 엔진 + 선택형 Kagami-24k 분석기 빌드
REL=1 bash runner/build.sh engine kagami

# 2) APK 빌드 (libQnnHtpV81Stub/Skel.so 자동 패키징)
cd app
./gradlew assembleRelease
```

Kagami-24k가 필요 없다면 `REL=1 bash runner/build.sh engine`만 빌드해도 됩니다.

## 3. S26 Ultra(HTP v81) 모델 실행 및 WAI-ANIMA QNN 변환 안내

- **기본 모델 실측 확인**: QNN 2.53 + `libQnnHtpV81Stub/Skel.so` 환경에서 원본 Hugging Face 저장소(`joykst96/anima-2b-snapdragon-8gen2`)의 QNN `.bin` 모델이 Galaxy S26 Ultra(`SM-S948N`, Android 17) HTP v81에서 정상 실행됩니다 (**1024×1024 약 18.4초, 512×512 약 8.0초**).
- **HTP v81 전용 재컴파일(선택)**: PC에서 [PORTING.md](PORTING.md) 절차로 컴파일 전 ONNX(`u0~u3_{512,1024}.onnx`, `headn_src.onnx`)를 준비한 뒤, 포함된 스크립트로 HTP v81 네이티브 캐시로 컴파일할 수 있습니다.
- **WAI-ANIMA(`WAI-ANIMAInt8Mxfp8.safetensors` 등) NPU 지원**:
  - `WAI-ANIMA`는 Anima 2B DiT + Qwen3-0.6B + Qwen-Image VAE 아키텍처를 공유하므로 **스냅드래곤 NPU 아키텍처와 호환**됩니다.
  - 단, `.safetensors` 원본 가중치는 NPU에서 직접 실행할 수 없으므로 PC에서 Anima QNN int8 EPContext 형식(`u0~u3_1024_qnn.bin`, `p0/p1_*.onnx`, `final_w.bin`, `sp8_mods.bin` 등)으로 변환한 뒤 앱 왼쪽 사이드바의 **모델 → WAI-ANIMA 폴더 불러오기**로 등록하세요.
  - 권장 설정: 일반 WAI-ANIMA 체크포인트는 **16~24스텝, CFG 4.0~5.0**, Turbo/Lightning LoRA 병합본은 **8스텝, CFG 1.0**을 권장합니다.

```sh
python tools/compile_s26u_v81.py --src-dir work/onnx_src --out-dir work/s26u_v81
```

컴파일한 v81 파일과 공통 파일을 한 폴더에 모은 뒤 앱 매니페스트(`app/src/main/assets/models.tsv`)를 갱신합니다:

```sh
python tools/compile_s26u_v81.py --manifest-only --model-dir work/s26u_models --update-app-manifest
```

## 4. Workbench 사전 · 공분산 · 예상 Depth · 태그 카드 에셋 갱신

`Project Tagging Workbench`의 `tag_dictionary.json`, `tag_recommendations.json`, `pose_img.pak`, `tag_img.pak`에서 앱 에셋(`workbench_tags.json`, `tag_covariance.acov`, `pose_meta.json`, `pose_depth.pak`, `tag_cards.pak`)을 다시 생성하려면:

```sh
python tools/build_workbench_assets.py --workbench "C:\Users\ADMIN\Documents\ChatGPT\Project Tagging Workbench"
```
