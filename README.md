# Anima Elite v1.0.0 — Snapdragon 8 Elite Gen 5 Fork (`anima-phone-8elite-gen5`)

[joykst96/anima-phone](https://github.com/joykst96/anima-phone)을 **Snapdragon 8 Elite Gen 5 (SM8850 / Hexagon HTP v81)** 기기용으로 포크·개선한 안드로이드 온디바이스 AI 이미지 생성 앱입니다.

[Anima](https://huggingface.co/circlestone-labs/Anima) 2B 및 [WAI-ANIMA](https://huggingface.co/trapcard66/anima-2b-snapdragon-8elite-gen5/tree/main/WAI-ANIMA) 모델을 **폰 안의 NPU**로 직접 실행하며, Project Tagging Workbench의 **구조화 프롬프트 도감**, **실시간 공분산(Covariance)·리프트(Lift) 추천**, **표정 자동 추정/믹서**, 그리고 **카테고리 선택 인젝션이 가능한 WD(Kagami-24k) 온디바이스 태거**를 통합했습니다.

CircleStone Labs가 만들거나 승인한 것이 아닌 비공식 포크 앱입니다.

## 대상 기기

- **Snapdragon 8 Elite Gen 5 (SM8850 / SM8850-AC, Hexagon HTP v81)** 탑재 안드로이드 기기 (Galaxy S26 Ultra, Galaxy Z Fold 8 등).
- 12GB+ RAM 기기에서 512²/1024² 그래프 스왑 없이 NPU/텍스트 인코더/VAE를 상주 실행하는 무오프로드 모드를 기본 지원합니다.
- 포팅 및 컴파일 상세는 [PORTING_S26U.md](PORTING_S26U.md)와 [PORTING.md](PORTING.md)를 참고하세요.

## 주요 기능

- **통합 캔버스 & 실시간 태그 레일**:
  - 좌측 76% 캔버스(이미지 / 원버튼 `Depth ON` 토글)와 우측 24% 세로 태그 레일을 실시간 동기화합니다.
  - 태그 꾹 누르기 삭제(햅틱 피드백), 프롬프트 되돌리기(Undo)/다시 실행(Redo), `◇` Lift 확률분포 랜덤 추천 뽑기, UI 효과음을 지원합니다.
  - 1장 생성 시에도 캔버스 오버레이로 진행 상태와 빨간 `×` 취소 버튼을 표시하며, 백그라운드 생성 중 기존 결과 이미지를 계속 볼 수 있습니다.
- **좌측 태그 서랍 (`태그` · `표정` · `캐릭터` · `참조` · `WD`)**:
  - **태그 (`◇ 추천` + 12개 카테고리)**: 769개 구조화 태그의 한글/영문 설명, 의존성 태그(`+N`), 770×770 베르누이 동시출현 행렬(`tag_covariance.acov`) 기반 실시간 리프트 추천.
  - **표정 믹서 & 자동 표정 추정**: 장면 태그의 Lift 분포로 분위기·눈·입·효과(홍조·눈물 등)를 자동 추정하고 치비 미리보기 및 프롬프트 자동 보완을 지원합니다.
  - **캐릭터**: 즐겨찾기(`★`) 캐릭터 상단 고정 표시 및 한글·영문 검색.
  - **WD (Kagami-24k, 선택 항목 · 기본 OFF)**: 온디바이스 이미지 태그 분석 후 15개 카테고리(자세·표정·복장·외형·배경·스타일 등)로 자동 분류하여 **원하는 카테고리만 선택해 프롬프트에 인젝션**할 수 있습니다.
- **모델 직접 다운로드 & 커스텀 모델**:
  - 기본 Anima 모델 및 `WAI-ANIMA` (`trapcard66/anima-2b-snapdragon-8elite-gen5`) 앱 내 이어받기 다운로드와 로컬 커스텀 QNN 모델 가져오기를 지원합니다.
- **이전 결과 관리**:
  - 이전 생성 대비 변경 태그 Diff(`+추가`/`-삭제`), 즐겨찾기(`★`), 사용자 정의 이미지 분류 필터 및 일괄 분류/저장 기능을 제공합니다.

## 이미지 에셋(`.pak`) 안내

- 태그 카드 일러스트(`tag_cards.pak`), 예상 Depth 이미지(`pose_depth.pak`), 치비 표정 레이어(`expr_chibi.pak`)는 `.gitignore`에 의해 **Git 저장소에는 포함되지 않으며**, 배포용 릴리즈 APK에 통합되어 제공됩니다.
- 로컬에서 직접 빌드할 때 위 팩 파일이 없더라도 앱은 텍스트 카드 모드로 정상 동작하며, Project Tagging Workbench 자산이 있는 경우 `python tools/build_workbench_assets.py`로 생성할 수 있습니다.

## 빌드와 시험

준비물은 [MAINTENANCE.md](MAINTENANCE.md) 및 [PORTING_S26U.md](PORTING_S26U.md)를 참고하세요.

```sh
REL=1 bash runner/build.sh engine kagami
cd app
./gradlew testDebugUnitTest lintDebug
./gradlew assembleRelease
```

## 출처 및 라이선스

- **원본 프로젝트**: [joykst96/anima-phone](https://github.com/joykst96/anima-phone) (MIT License, [LICENSE](LICENSE) 참조)
- **Anima / WAI-ANIMA 모델 및 변환본**: CircleStone Labs Non-Commercial License / NVIDIA Open Model License (비상업 용도)
- **WD 태그 분류표 (`wd_taxonomy.tsv.gz`)**: [Mexes/danbooru-tag-taxonomy](https://huggingface.co/datasets/Mexes/danbooru-tag-taxonomy) (CC-BY-4.0)
- **Kagami-24k (선택 다운로드)**: [Redstonexs/kagami-24k](https://huggingface.co/Redstonexs/kagami-24k)
- **기타 라이브러리 및 태그 자료**: `app/src/main/assets/licenses/` 참조
