# 구조

앱 모듈 하나(`app`)이며, 명세의 모듈은 패키지로 나뉩니다. 의존성은 `ItachiApp.kt`의 `Graph`에서 직접 연결합니다.

| 모듈 | 패키지 | 하는 일 |
| --- | --- | --- |
| CORTEX | `cortex` | 문장 → 계획(`CommandParser`, `KoreanTime`), 작업 실행과 상태 전이(`Cortex`) |
| GUARDIAN | `guardian` | 실행 전 정책 판단, 실행 시점의 화면 재확인, 기록 가림(`Redactor`) |
| MEMORY | `memory`, `data` | Room 저장, 글자쌍 유사도 검색, 정정, 백업 |
| CONTROL | `control` | 도구 실행과 결과 확인(`DeviceTools`), 접근성(`ScreenService`), 앱 찾기 |
| VISION | `vision` | 동의 후 1회 캡처 + 기기 내 한국어 OCR |
| VOICE | `voice` | 음성 인식, TTS, 오디오 포커스, 효과음 합성 |
| AVIE | `avie`, `ui` | 광학 코어, 떠 있는 아이콘, 적응형 화면 |
| NEXUS | `nexus` | AI 공급자 어댑터(현재 Gemini REST) |
| PREDICT | `predict` | 알림 예약, 일정 겹침, 매일 브리핑 |
| CLOUD | 없음 | 미구현. ROADMAP 참고 |

## 작업 흐름

```
submit → 해석 → 계획 저장 → GUARDIAN ─┬ 거부/권한 없음 → BLOCKED
                                      ├ 승인 필요 → WAITING_FOR_APPROVAL → approve() → GUARDIAN 재확인
                                      └ 허용 → RUNNING → 도구 → VERIFYING → (다음 단계) → SUCCEEDED
```

- `TaskStatus.canMoveTo`가 전이를 강제합니다. `SUCCEEDED`는 `VERIFYING`에서만 갈 수 있습니다.
- 도구는 `Verified(근거)`, `Failed`, `Blocked` 중 하나만 돌려줍니다. "실행했다"는 결과는 없습니다.
- 확인 수준은 둘입니다. **직접 확인**은 결과를 다시 읽은 경우이고, **간접 확인**은 접근성이 꺼진 채 앱을 열어 ITACHI가 뒤로 간 것만 본 경우입니다.
- 부작용이 있는 단계는 시작 전에 `effects` 행을 먼저 씁니다. 같은 키는 두 번 쓸 수 없어 재시작 뒤에도 반복되지 않습니다. 중간에 끊긴 작업은 `BLOCKED`로 닫고 자동 재개하지 않습니다.
- 기기 조작은 `Mutex`로 한 번에 하나만 실행합니다. AI 질문은 옆에서 돌 수 있습니다.

## 빠른 경로와 심층 경로

규칙으로 해석되면 모델 없이 실행합니다. 해석되지 않은 문장만 `Ask`가 되고, AI 연결을 켠 경우에만 전송됩니다. 모델이 돌려준 단계는 알려진 `Command` 타입으로 해석된 것만 남고, 출처가 `MODEL`인 새 작업이 되어 승인을 기다립니다.
