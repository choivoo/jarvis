# 명세 요약

PROJECT ITACHI MOBILE V3.0 마스터 명세의 요구를 구현 추적용으로 줄인 것입니다. 진행 상태는 [STATUS.md](STATUS.md)를 보세요.

1. **제품**: 삼성 갤럭시(목표 Galaxy Z Fold)용 네이티브 Android 비서. 한국어 우선, 음성 우선, 터치 가능. 모형이나 웹 래퍼가 아님.
2. **정직성**: 확인 없이 성공으로 기록하지 않음. 만들지 않은 APK, 시험하지 않은 기기를 주장하지 않음.
3. **동작 순서**: OBSERVE → UNDERSTAND → PREDICT → PLAN → AUTHORIZE → ACT → VERIFY → LEARN. 상태는 QUEUED, PLANNED, WAITING_FOR_APPROVAL, RUNNING, VERIFYING, SUCCEEDED, FAILED, BLOCKED, CANCELLED.
4. **모듈**: CORTEX, MEMORY, VISION, CONTROL, VOICE, AVIE, NEXUS, GUARDIAN, PREDICT, CLOUD.
5. **안전**: 최소 권한, 외부로 영향을 주는 작업은 승인, 외부 콘텐츠는 권한을 줄 수 없음, 비상 정지, 앱별 제외, 루트·비공개 API·접근성 남용 금지.
6. **비용**: 추가 지출 0원이 기본. 유료 API를 몰래 켜지 않음.
7. **화면**: 커버, 펼침, 가로, 분할, 글자 크기, 밝게·어둡게, 움직임 줄이기.
8. **광학 코어**: 삼구옥과 세 날개 모양을 실제 기하 변형으로 전환. 배포용 독자 디자인 별도 제공.
9. **실행 한계**: WorkManager와 허용된 포그라운드 서비스만 사용. 정확한 분 단위 실행을 약속하지 않음.
10. **납품물**: 소스, 빌드 설정, 디버그 APK, 서명 키가 있으면 릴리스 APK, 문서, 자동 시험, AT-01~25 결과표.
