<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**알림을 제시간에 전달하는 프록시 클라이언트.**

Windows + Android 프록시 클라이언트 · 핑크·화이트 귀여운 UI · 카드형 노드 목록

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

현재 버전: **27.0.1.1-alpha** (알파)

</div>

> [!WARNING]
> **27.0.1.1-alpha는 알파 테스트 버전**으로 버그·충돌·미완성 기능이 있을 수 있습니다. 주의해서 본인 책임으로 사용하세요.
> 공식 사이트 오픈: https://meowproxy.github.io ; 다운로드: [Release 27.0.1.1-alpha](https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha).
> Windows 구독 가져오기와 연결 확인 완료(generate_204 = 204), Android 가져오기와 VPN 권한 화면 확인 완료.

## 다운로드

- 공식 사이트: https://meowproxy.github.io
- Release: https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha (Windows 설치 파일 / 포터블은 미서명으로 SmartScreen 경고 가능. Android APK는 정식 서명되어 덮어쓰기 업그레이드 가능)

## 배경

프록시 환경에서 흔한 알림 문제: Telegram에 메시지는 도착했지만 알림이
늦거나 울리지 않고, 앱을 열면 한꺼번에 도착합니다. 푸시 상시 연결이
프록시를 경유하고, 노드 전환으로 출구 IP가 바뀌면 연결이 끊기기 때문입니다.

MeowProxy는 이 문제를 전제로 설계되었습니다.
**명확한 UI, 제시간에 오는 알림.**

## 기능

- **구독 가져오기**: URL 가져오기, 링크 붙여넣기, base64 구독 본문 자동 인식
- **6개 프로토콜 파싱**: vmess / vless(Reality 포함) / trojan /
  ss(SIP002 + 구형식) / hysteria2 / tuic
- **카드형 노드 목록**: 선택 상태와 지연 시간이 한눈에
- **세 가지 모드**: 규칙 / 글로벌 / 다이렉트, 한 번의 탭으로 전환
- **pool-filter 원탭 가져오기(계획 중, 입구는 현재 숨김)**: 노드는 SSTP 프로토콜이며 현재 sing-box 1.13.13 코어는 지원하지 않습니다(SSTP는 sing-box 1.15+ 필요). 코어 업그레이드 후 개방 예정

> [!WARNING]
> **공지: pool-filter 원탭 가져오기 입구는 이번 버전에서 아직 열리지 않았습니다(UI에서 숨김).** 노드 풀의 노드는 SSTP 프로토콜이며 현재 sing-box 1.13.13 코어는 SSTP를 지원하지 않습니다(sing-box 1.15+ 필요). 본 프로젝트도 아직 SSTP 연결을 지원하지 않습니다. 코어 업그레이드 후 개방하니 지금 쓸 수 있다고 오해하지 마세요.

## 알림 이상 처리

핵심 설계는 `core/rules.js`에 구현되어 있습니다:

1. **푸시 채널 다이렉트**
   APNs(`*.push.apple.com`)와 FCM(`mtalk.google.com`,
   `fcm.googleapis.com`)은 프록시에 들어가지 않고, DNS도 로컬에서 해석합니다.
2. **노드 전환 시 연결 유지**
   sing-box의 selector / urltest가
   `interrupt_exist_connections: false`로 동작해 Telegram 상시 연결이
   노드 전환을 버텨 냅니다.
3. **흔들림 방지**
   urltest 허용 오차 50ms. 지연이 비슷한 노드 사이를 오가며 연결을
   괴롭히지 않습니다.
4. **낮은 방해의 상주 알림**
   Android 상주 알림은 낮은 중요도 채널: 무음, 배너 없음.

## 아키텍처

```
proxy-client/
├── core/                 # 공통 핵심 로직 (JS, UMD. Node 테스트 가능, Electron 실행)
│   ├── parser.js         # 6개 프로토콜 링크 파싱
│   ├── subscription.js   # 구독 가져오기: URL / 붙여넣기 / base64
│   ├── rules.js          # 라우팅 규칙 + 알림 이상 처리
│   ├── singbox-config.js # sing-box 설정 생성 (연동 인터페이스)
│   ├── latency.js        # 노드 지연 측정 인터페이스 (TCP 계시, 주입 가능)
│   └── core.test.js      # 단위 테스트
├── windows/              # Electron 셸: 창, IPC, sing-box 프로세스 관리
│   ├── main.js / preload.js
│   └── renderer/         # 오리지널 핑크·화이트 UI, 브라우저 미리보기 가능
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # 카드 UI, 가져오기 대화상자, 모드 전환
        ├── MeowVpnService.kt  # TUN 구축, 조용한 상주 알림
        ├── Node.kt            # 링크 / 구독 파싱
        └── SingBoxConfig.kt   # sing-box 설정 생성
```

프록시 코어는 오픈소스 [sing-box](https://github.com/SagerNet/sing-box)를
통합했습니다(패키징 시 업스트림 바이너리/라이브러리를 가져오는 방식이며,
이 저장소에는 코어 소스가 없습니다). UI와 로직은 오리지널 구현으로,
기존 클라이언트의 코드나 화면을 복사하지 않았습니다.

패키지 이름: Windows `meowproxy` / appId `com.even.meowproxy`;
Android `com.even.meowproxy`.

## 빌드와 테스트

핵심 로직 테스트(10개: 6개 프로토콜 파싱, 구독, 설정 검증):

```bash
node --test core/core.test.js
```

Windows(Electron. GitHub Actions 빌드도 가능, `.github/workflows/build.yml` 참고):

```bash
cd windows
npm install
npm start        # 로컬 실행 (sing-box.exe를 resources/sing-box/에 직접 배치)
npm run dist     # electron-builder: NSIS 설치 파일 + 포터블 버전
```

Android(Android Studio로 `android/` 열기, 또는 Gradle Wrapper 추가 후):

```bash
cd android
./gradlew assembleDebug
```

## 📋 미완성 항목

- [x] sing-box 코어 통합(Windows sing-box.exe, Android libbox + VpnService)
- [x] Windows 시스템 프록시, 트레이, CI 빌드와 연결 테스트
- [x] Android 구독 가져오기, 핑크·화이트 UI, VPN 권한 흐름
- [x] Clash YAML 구독 파싱
- [x] 공식 사이트 오픈, 27.0.1.1-alpha Release 공개
- [x] 앱 내 다국어 UI(中文 / English / 日本語 / 한국어 / Русский)
- [x] 패키지 용량 축소(Android ABI별 APK, Windows 최대 압축 + Electron 로케일 축소)
- [ ] pool-filter 원탭 가져오기(입구 숨김: 노드는 SSTP라 현재 sing-box 1.13.13 코어 미지원, SSTP는 sing-box 1.15+ 필요. 코어 업그레이드 후 개방)
- [x] 구독 자동 업데이트(6시간마다) + Windows 로그인 시 실행
- [x] 정보 페이지(공식 사이트 / 저장소 / 피드백 봇 / 라이선스 / 면책)
- [ ] Windows 코드 서명(Android APK는 정식 서명 완료. Windows는 미서명, SignPath 오픈소스 무료 서명 신청 예정)
- [ ] 트래픽 통계와 구독 사용량 / 만료 표시
- [ ] 노드 지연 측정과 정렬
- [ ] QR 코드 구독 가져오기
- [ ] 설정 백업과 가져오기/내보내기
- [ ] Windows TUN 모드
- [ ] 앱별 프록시 / 사용자 지정 라우팅 규칙 편집
- [ ] 앱 내 업데이트 확인
- [ ] 로그 뷰어
- [ ] 다크 모드
- [ ] iOS 버전
- [ ] 듀얼 코어 지원(Clash(mihomo) + sing-box, 프로토콜 범위 확대. 참고: mihomo도 SSTP 미지원)

## 참고

- 오리지널 구현입니다. sing-box 코어는 업스트림 오픈소스 프로젝트이며
  해당 라이선스를 따릅니다.
- 실제 구독 링크나 토큰은 들어 있지 않습니다. 샘플 노드는 example.com
  자리 표시자입니다.
- 공식 사이트 오픈: https://meowproxy.github.io .

---

<div align="center">

**MeowProxy** — 명확한 UI, 제시간에 오는 알림.

</div>


## 개발자에게 밀크티 한 잔

MeowProxy는 무료 오픈소스 프로젝트입니다. 도움이 되었다면 자발적인 후원을 환영합니다. 금액은 자유이며, 후원하지 않아도 전혀 괜찮습니다.

USDT (TRC20): `TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

반드시 TRC20 네트워크를 선택하세요. 잘못 보내면 자산을 잃을 수 있습니다.

> **참고**: MeowProxy는 프록시 클라이언트 도구일 뿐이며 내장 노드를 제공하지 않습니다. 노드는 사용자가 직접 가져와야 합니다.

Code signing policy: [CODE_SIGNING_POLICY.md](CODE_SIGNING_POLICY.md) — Free code signing provided by SignPath.io, certificate by SignPath Foundation
