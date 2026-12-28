# 내릴꺼양 🐑

목적지 근처에 가까워지면 단계별 알림과 소리·진동으로 하차를 도와주는 Android 위치 기반 알람 앱입니다.

## 주요 기능
- **단계별 위치 알림:** 800m 도착 예고 알림, 400m 최종 반복 알람 및 연속 진동
- **이어폰 연동 오디오 제어:** 이어폰 연결 시 `MediaPlayer` + `AudioFocus` 덕킹으로 알람음 출력, 미연결 시 진동만 동작
- **알람음 설정:** 시스템 기본 알람음 또는 사용자 오디오 파일 선택 지원
- **지도 및 즐겨찾기:** 네이버 지도 기반 목적지/반경 표시, 자동완성 검색, 즐겨찾기 저장 및 삭제

## 설치 및 테스트 (GitHub Releases)
1. **Releases** 탭에서 최신 버전(`v1.0.0`)의 APK 파일을 다운로드합니다.
2. 기기에서 **출처를 알 수 없는 앱 설치**를 허용한 뒤 설치합니다.
3. 위치(항상/포그라운드), 알림, 진동 권한을 허용하고 목적지를 입력해 추적을 시작합니다.

## 주요 권한
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`
- `POST_NOTIFICATIONS`, `VIBRATE`, `INTERNET`