# 빌드와 설치

## 갤럭시에 설치

1. `app-debug.apk`를 휴대폰으로 옮겨 엽니다. "출처를 알 수 없는 앱"은 파일을 연 앱(내 파일, 브라우저 등)에만 허용하세요. One UI의 **보안 위험 자동 차단**이 켜져 있으면 설치가 막히므로 설정 → 보안 및 개인정보 보호에서 잠시 꺼야 합니다.
2. ITACHI를 열고 필요한 권한만 켭니다.
3. 화면 제어를 쓰려면 먼저 설정 → 애플리케이션 → ITACHI → ⋮ → **제한된 설정 허용**, 그다음 설정 → 접근성 → 설치된 앱 → ITACHI를 켭니다.
4. 선택 사항
   - 측면 버튼으로 부르기: 설정 → 애플리케이션 → 기본 앱 선택 → 디지털 어시스턴트 앱 → ITACHI
   - 빠른 설정 편집에서 "ITACHI에게 말하기" 타일 추가, 홈 화면에 위젯 추가
   - 정확한 시각 알림: 설정 → 애플리케이션 → 특별한 접근 권한 → 알람 및 리마인더 → ITACHI

USB로 설치: `adb install -r app-debug.apk`

**업데이트할 때**: 디버그 APK는 빌드한 컴퓨터의 디버그 키로 서명됩니다. 다른 컴퓨터(새 클라우드 세션 포함)에서 만든 APK는 덮어쓸 수 없어 삭제 후 설치해야 하고, 그러면 데이터가 지워집니다. 먼저 기억 탭 → 내보내기를 하세요. 고정된 릴리스 키를 쓰면 이 문제가 없어집니다.

## 빌드

필요한 것: JDK 21, Android SDK(플랫폼 `android-37.2`, 빌드 도구 `37.0.0`). Gradle 9.9.4는 래퍼가 받고 체크섬을 확인합니다. 의존성 버전은 `app/gradle.lockfile`에 고정되어 있습니다.

```
echo "sdk.dir=/path/to/sdk" > local.properties
./gradlew testDebugUnitTest lintDebug assembleDebug     # Windows: gradlew.bat
```

결과: `app/build/outputs/apk/debug/app-debug.apk`. 의존성을 바꿨다면 `--write-locks`를 붙입니다.

## 릴리스 서명

키는 저장소에 두지 않고 환경 변수로만 전달합니다.

```
keytool -genkeypair -v -keystore ~/itachi.jks -alias itachi -keyalg RSA -keysize 4096 -validity 10000
export ITACHI_KEYSTORE=~/itachi.jks ITACHI_KEY_ALIAS=itachi
export ITACHI_KEYSTORE_PASSWORD=... ITACHI_KEY_PASSWORD=...
./gradlew assembleRelease
```

변수가 없으면 서명되지 않은 `app-release-unsigned.apk`가 나오며 휴대폰에 설치할 수 없습니다. 키와 비밀번호를 잃으면 같은 앱으로 업데이트할 수 없으니 따로 백업하세요.

## 실기기 자동 시험

```
./gradlew connectedDebugAndroidTest
```

앱 데이터를 바꾸므로 시험용 설치에서만 실행하세요. 수동 시험 절차는 [TEST_REPORT.md](TEST_REPORT.md)에 있습니다.
