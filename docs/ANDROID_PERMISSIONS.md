# 권한

| 권한 | 쓰는 때 | 거부하면 |
| --- | --- | --- |
| `RECORD_AUDIO` | 마이크 버튼을 누른 동안. 앱이 가려지면 즉시 닫음 | 글자 입력만 가능 |
| `POST_NOTIFICATIONS` | 예약 알림, 집중 종료, 브리핑 | 알림 예약을 막고 이유를 알림 |
| `READ_CALENDAR` | "오늘 일정", 브리핑 | 캘린더 없이 브리핑 |
| `SYSTEM_ALERT_WINDOW` | 떠 있는 아이콘 | 타일·위젯·바로가기 사용 |
| 접근성 서비스 | 화면 읽기, 스크롤, 이동, 승인된 누르기·입력 | 해당 명령이 `BLOCKED` |
| 화면 캡처(MediaProjection) | "화면 분석해 줘"마다 시스템 대화상자 | 캡처 중단 |
| `SCHEDULE_EXACT_ALARM` | 켜져 있으면 정확한 시각에 알림 | 대략적인 시각으로 예약하고 그렇게 안내 |
| `SET_ALARM` | 시계 앱에 알람 요청 | 자동 허용 |
| `RECEIVE_BOOT_COMPLETED` | 재부팅 뒤 알림 재예약 | 자동 허용 |
| `FOREGROUND_SERVICE_SPECIAL_USE`, `_MEDIA_PROJECTION` | 떠 있는 아이콘, 캡처 1회 | 자동 허용 |
| `INTERNET`, `ACCESS_NETWORK_STATE` | AI 연결을 켠 경우, 오프라인 표시 | 자동 허용 |

접근성 서비스는 이벤트에 반응하지 않습니다. 명령이 실행 중일 때만 화면 트리를 읽습니다. APK로 직접 설치하면 Android가 접근성을 "제한된 설정"으로 막으므로, 애플리케이션 정보 → ⋮ → 제한된 설정 허용이 먼저 필요합니다.

외부 라이브러리(ML Kit)가 매니페스트에 추가하는 권한은 병합된 매니페스트에서 확인할 수 있습니다.
