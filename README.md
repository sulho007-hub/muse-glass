# 뮤즈안경 (Muse Glass)

메타 AI 안경과 휴대전화를 연결해 음성으로 AI 비서를 호출하는 안드로이드 앱입니다.
Meta Wearables Device Access Toolkit 샘플을 기반으로 확장했습니다.

## 주요 기능
- 안경 카메라 영상 스트리밍과 사진 촬영
- 음성 대화와 작업 접수
- 휴대전화 화면 공유(WebRTC)
- 연결 끊김 시 자동 재연결

## 설정
비밀값은 저장소에 포함하지 않습니다.
`Secrets.kt.example`을 복사해 `Secrets.kt`로 만들고 본인 값을 입력하세요.
`Secrets.kt`, `local.properties`, 키스토어는 `.gitignore`로 제외됩니다.

## 빌드
Android Studio에서 프로젝트를 열고, Meta Wearables SDK 접근 토큰을
`local.properties`에 설정한 뒤 빌드하세요.
이미지와 바이너리 자산은 이 공개본에 포함하지 않았습니다.

## 라이선스
원본 샘플의 라이선스는 Meta Platforms의 조건을 따릅니다.
