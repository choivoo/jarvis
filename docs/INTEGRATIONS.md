# 외부 연동

| 연동 | 상태 | 비고 |
| --- | --- | --- |
| Gemini (`generateContent`) | 구현됨, 실제 서비스로는 미시험 | 로컬 모의 서버로 요청·응답·429·오프라인을 시험. 사용자의 API 키가 있어야 실제 확인 가능 |
| Android 캘린더 | 읽기 구현 | 기기에 동기화된 계정 일정 |
| 시계 앱, 브라우저, 공유 시트 | 인텐트로 구현 | |
| Gemini Live | 없음 | 실시간 음성. ROADMAP 참고 |
| Gmail, Drive, YouTube, GitHub, Sheets, Docs | 없음 | Google Cloud OAuth 클라이언트와 앱 서명 지문 등록이 먼저 필요 |
| MCP, 클라우드 동기화 | 없음 | |

소비자용 AI 구독은 API 사용량으로 쓸 수 없습니다. 새 공급자는 `AiProvider`를 구현해 추가합니다.
