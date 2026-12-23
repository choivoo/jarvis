# 릴리스 보고서: 3.0.0-alpha01

- **산출물**: 디버그 APK(`app-debug.apk`, 약 67MB). SHA-256 `4e74f4774797c0ee94c23e2c833304ca8490076243e7a412ed90431b1f04cc8c`, 빌드 커밋 `4a3a7f0`. 저장소에는 APK를 넣지 않습니다.
- **대상**: Android 12(API 31) 이상, arm64-v8a. x86_64는 에뮬레이터용으로 포함.
- **릴리스 APK**: R8을 켠 빌드는 성공했습니다(약 29MB, 서명 없음). 서명 키가 없어 설치 가능한 릴리스는 없고, R8 빌드를 실행해 보지도 않았습니다.
- **구현됨 / 없음**: [STATUS.md](STATUS.md)
- **확인됨**: JVM 40개, Android 16 에뮬레이터 9개 시험. [TEST_REPORT.md](TEST_REPORT.md)
- **확인 안 됨**: 실제 갤럭시의 모든 동작, 음성, 실제 Gemini 서비스.
- **비용**: 유료 호출 없음. AI 연결은 기본으로 꺼져 있습니다.

## 이어서 할 일

실제 폴드에서 [TEST_REPORT.md](TEST_REPORT.md)의 12단계를 확인하고 실패한 항목부터 고칩니다. 코드 작업은 [ROADMAP.md](ROADMAP.md)의 3번(프로젝트와 크리에이터 단계)부터 이어 갑니다. 시작점은 `core/Model.kt`의 `Command`와 `cortex/CommandParser.kt`입니다.
