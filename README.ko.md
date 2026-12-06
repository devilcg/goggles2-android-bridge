# Goggles 2 Android Bridge — DJI 고글2로 아날로그 FPV

[English](README.md) · **AERORUSH FPV** (천안·아산 FPV 드론 동호회)

**아날로그 5.8GHz 드론을 DJI 고글2로 날리기.** 휴대폰에 저렴한 아날로그 수신기(UVC)를 꽂으면 드론 영상을 받아
**순정(루팅 안 한) DJI Goggles 2**로 USB를 통해 보낸다. 고글 자체의 **More › DJI Virtual Flight** 모드를 쓰고,
컴퓨터는 필요 없다. **Goggles Integra**도 같은 Virtual Flight 경로라 똑같이 동작할 것으로 본다(아직 미검증).
Goggles 3는 지원하지 않는다.

**새 기능: [MR 게이트](#mr-게이트-방구석-드론-ar-앱-버전)** — 인쇄한 마커 위에 링·큐브·더블·플래그·LED 게이트로
레이싱 코스를 만들고 랩타임을 재는 방구석 드론 AR을 앱 안에서 바로(v0.4.0).

오픈소스(GPL-3.0-or-later). 이슈와 PR 환영.

## 동작 확인

2026년 12월 5일 첫 실기 테스트: 갤럭시 Z 폴드4(안드로이드 16) → USB-C 허브 → 순정 DJI Goggles 2. 테스트 화면과
폰 카메라 1280x720, 30~60fps, 버린 프레임 0, 눈으로 못 느낄 만큼의 지연. 영상과 사진은
[영어 README](README.md#it-works)에 있다.

<p align="center"><a href="docs/media/demo.mp4"><img src="docs/media/demo.gif" width="320" alt="고글 접안렌즈 안의 테스트 화면"></a></p>

## 빠른 시작

1. [Releases](https://github.com/devilcg/goggles2-android-bridge/releases/latest)에서 **APK 다운로드**
   (v0.6.1부터 서명 키가 고정돼서 새 버전이 그대로 덮어 설치된다. 그 전 버전이 있으면 한 번만 지우고 설치)
   (`goggles2-bridge-*.apk`) → 폰에서 열고 "출처를 알 수 없는 앱 설치" 허용. 안드로이드 11 이상.
2. **연결**:
   ```
   [아날로그 수신기 (UVC)] ──┐
                             ├── USB-C 허브 (USB-A 포트, PD 충전 통과) ── 휴대폰
   [DJI Goggles 2] ──────────┘    고글: USB-A to USB-C 데이터 케이블로 허브의 USB-A 포트에
   ```
   고글은 꼭 허브의 **USB-A** 포트에 꽂는다. USB-C to C 케이블은 고글이 호스트가 돼서 폰이 고글을 못 찾을 수 있다.
3. 고글에서 **More › DJI Virtual Flight** 실행.
4. 앱에서 **① Video source**(USB·카메라 권한 허용) → **② Goggles**(USB 권한 허용). 둘 다 초록색이 되면 고글에
   수신기 영상이 나온다.

수신기가 아직 없으면 ①이 폰 후면 카메라로 대신해서 지금도 전부 시험해 볼 수 있다.
살 것: [구매 목록](#구매-목록-아날로그-수신기-세트).

```
[아날로그 수신기 (UVC)] ─┐
                        ├─ USB-C 허브 (PD 충전 패스스루) ── 휴대폰 (이 앱) ──┐
[DJI Goggles 2] ────────┘   (고글은 USB-A 포트에, A-to-C 데이터 케이블)       │
       ▲                                                                       │
       └────────── H.264 → DUML V1 영상 패킷 (Virtual Flight) ─────────────────┘
```

## 진행 상황

| 단계 | 내용 | 상태 |
|---|---|---|
| 1 | 고글 USB 연결, Virtual Flight 핸드셰이크, **테스트 화면**(1920x1080, 60fps, 움직이는 막대 + ms 시계) | **고글에 화면 나옴** (갤럭시 Z 폴드4, 안드로이드 16, USB-C 허브, 고글2 ZV900 2024-12-24 빌드); 61fps 전송; 모든 프레임에 QP 하한을 건 뒤 **60초 넘게 끊김 없이 동작** |
| 2 | 휴대폰 카메라 영상을 고글로(후면/전면, Camera2에서 인코더로 바로), 지연 측정 | **동작함** (폴드4): 후면·전면 카메라 30fps; **고글이 1280x720도 표시**하고 폰을 흔들어도 깍두기 없음(1080p는 있었음); 눈으로는 지연을 못 느낄 정도, 측정 전 |
| 3 | 아날로그 5.8GHz UVC 수신기를 고글로: 사용자 공간 UVC 드라이버(AndroidUSBCamera libuvc, Apache-2.0), OpenGL로 1280x720에 맞춤; 외부 카메라를 지원하는 폰은 Camera2로도 | 코드 작성, 수신기 대기 |
| 4 | **MR 게이트**: ArUco 마커 기반 가상 게이트 키트(링·큐브·더블·플래그·LED), 레이싱 라인, 랩타임, 게임 스타일 OSD·미니맵(OpenCV) | 코드 작성, 실기 테스트 전 |

통신 핵심부(패킷, CRC, 영상 패킷, 세션, 56KB 프레임 제한)는 순수 Java이고, **goggles-bridge와 바이트 단위로
같은지** 테스트한다(`app/src/test`). 폴드4에서 USB 연결, 핸드셰이크, Virtual Flight는 동작한다. 퀄컴 인코더(`c2.qti.avc.encoder`)가 56KB 넘는 프레임을 만들 때가 있어, 앱이 비트레이트와 QP 하한을 단계적으로 낮춰 맞춘다.

## 준비물

- USB 호스트(OTG)가 되는 Android 11 이상 휴대폰. 첫 대상: 갤럭시 Z 폴드4.
- **USB-A 포트가 있는 USB-C 허브**(PD 충전 패스스루 권장). 고글은 **USB-A 포트에 A-to-C 데이터 케이블**로 꽂는다.
  Mac에서 C-to-C로 연결하면 고글이 host가 되어 장치가 안 보였다.
- DJI Goggles 2(Mac에서 펌웨어 01.11 실기 확인) 또는 Goggles Integra(미확인). **Goggles 3는 이 경로를 지원하지
  않는다**: USB id가 같아서 identity 응답 후 거부한다.
- 3단계: USB 카메라(UVC)로 잡히는 5.8GHz 수신기. 예: Eachine ROTG02, Skydroid 5.8G UVC.

## 구매 목록 (아날로그 수신기 세트)

수신기는 **UVC**(USB 카메라로 잡힘)와 **OTG**가 적힌 제품이어야 한다. 아래 중 하나:

| 품목 | 이유 | 대략 가격 |
|---|---|---|
| **Eachine ROTG02** (5.8GHz, 150채널, 다이버시티, UVC OTG) | 가장 흔함; FPV 앱에서 "USB2.0 PC Camera"로 잡힘; 자체 지연 약 100ms | £26 / 약 4.5만 원 |
| **Skydroid 5.8G UVC** (듀얼 안테나 OTG 수신기) | 같은 방식, USB-C 케이블 포함인 경우 많음 | $40 / 약 5.5만 원 |
| **EWRF 5.8G 48CH OTG UVC** | 구형, 48채널 | $55 |
| **USB-C 허브** (USB-A 포트 2개 이상 + **USB-C PD 충전 통과**) | 폰 하나에 수신기와 고글 동시 연결; PD로 폰 충전 유지 | 2~4만 원 |
| **USB-A to USB-C 데이터 케이블** (충전 전용 X) | 고글을 허브의 USB-A 포트에 연결 | 5천 원 |

안 되는 것: 디지털 시스템(DJI O3/O4, Walksnail, HDZero)은 아날로그가 아니라 수신 불가. 가격은 대략치(2026년 12월).

## MR 게이트 (방구석 드론 AR, 앱 버전)

**아날로그 수신 영상 위에 가상 FPV 게이트를 띄워 고글2로 본다.** 바닥에 인쇄한 ArUco 마커 몇 장만 두면, 진짜
게이트 없이 거실·체육관·비행장 어디서든 레이싱 코스가 생긴다. PC용
[방구석 드론 AR 시뮬레이터](https://github.com/devilcg/bangguseok-drone-ar)(`mr_gates.py`)를 휴대폰 앱 안으로 옮긴
것이라 **컴퓨터가 필요 없다.**

<p align="center">
  <img src="docs/media/mr-room-circuit-01-map.jpg" width="49%" alt="AERORUSH Room Circuit 01 코스 설계도">
  <img src="docs/media/mr-room-circuit-01-fpv.jpg" width="49%" alt="출발 직전 고글 화면">
</p>
<p align="center"><sub>AERORUSH Room Circuit 01: 코스 설계도와 출발 직전 고글 화면 (디자인 시안 렌더링)</sub></p>

<p align="center">
  <img src="docs/media/mr-web-practice.png" width="49%" alt="연습 모드: START 통과 직후 GO!">
  <img src="docs/media/mr-web-race.png" width="49%" alt="레이스 모드: 카운트다운 중 FALSE START">
</p>
<p align="center"><sub>실제 실행 화면(방구석 AR 웹 버전): 바닥의 마커를 실제로 인식해서 나온 게이트다. 이 앱도 같은 게이트·OSD·레이스 모드이고, 드론 영상 위에 이 게이트가 나타난다. 왼쪽: 연습 모드 START 통과 직후, 오른쪽: 레이스 카운트다운 중 FALSE START.</sub></p>

<p align="center">
  <img src="docs/media/mr-kit-room.png" width="49%" alt="Room basic 코스, 게이트 키트">
  <img src="docs/media/mr-kit-desk.png" width="49%" alt="Desk basic 코스, 작은 게이트 키트">
</p>
<p align="center"><sub>기존 코스도 게이트 키트로: Room basic(20cm 마커 4장, 왼쪽)과 Desk basic(10cm 마커 1장, 게이트도 작게, 오른쪽). 실제 마커 인식 화면.</sub></p>

```
[드론 카메라] ─5.8GHz─ [수신기 (UVC)] ── 휴대폰: 마커 인식 → 게이트·OSD 합성 → H.264 ── [DJI Goggles 2]
```

**게이트 키트** (코스 파일의 `type`):

| 게이트 | 모양 | 통과 |
|---|---|---|
| `ring` | 기둥 2개에 빨강·흰색 원형 링 (출발·결승) | 링 안 |
| `small` | 작은 체커 링, 바닥 받침 (로우 다이브) | 링 안 |
| `cube` | 라운드 사각 프레임 4장의 큐브 | 큐브 안 |
| `double` | 육각(아래) 위에 라운드 사각(위), 2단 LED | **위쪽** (`"take": "any"`면 둘 다) |
| `flag` | 깃발, 바닥에 도는 방향 점선 | 깃발을 돌아서 (+u 쪽) |
| `hex` / `square` | 육각 앰버 / 라운드 사각 화이트 LED | 프레임 안 |

다음 게이트는 시안 네온으로 빛나고 위에 **NEXT**가 뜨며, 통과한 게이트는 초록으로 흐려진다. 바닥에는 레이싱 라인이
점으로 깔리고 다음 구간만 시안으로 표시된다.

**OSD (게임 스타일)**: 굵은 이탤릭 숫자에 그라데이션과 외곽선. 오른쪽 아래 골드 랩타임과 BEST, 왼쪽 아래 랩·게이트
알약, 오른쪽 위 미니맵(코스, 다음 구간, 내 드론 화살표), 왼쪽 위 마커 인식 상태, 위 가운데 GO! / BEST LAP / 기록 차이,
출발 게이트 위에 매달린 랩 보드.

- **사용법**: **① Video source** 아래 **MR gates** 카드에서 코스를 고른다 → **② Goggles**로 시작.
- **모드** (코스를 고른 뒤 선택):
  - **연습**: 첫 게이트(START)를 지나면 시계가 돌고, 순서대로 게이트를 지나 다시 START를 지나면 1랩. 랩이 끝없이
    이어진다.
  - **레이스 3랩 / 5랩**: 마커가 1초 보이면 화면 가운데 **3·2·1** 카운트다운, **GO!**에 레이스 시계 시작. GO 전에
    START를 지나면 **FALSE START**로 카운트다운을 다시 한다. 랩보드와 알약에 2/3, 마지막 랩엔 **FINAL LAP**. 결승 후
    **결과 카드**(총 시간, 랩별 기록, 베스트 초록)를 10초 보여 주고 다음 카운트다운.
  - 비행 중 카드를 누르면 랩/레이스 초기화.
- **코스**: 기본 코스 **AERORUSH Room Circuit 01**(15.4m, 게이트 7개, 약 4.2×6.4m, 20cm 마커 6장: 설계도 위치대로
  바닥에) + 방구석 AR의 코스 22개. **22개 코스도 모두 게이트 키트와 레이싱 라인으로 바뀌었다**(첫 게이트는 폴 링 START,
  공중 게이트는 육각·큐브·링·LED, 바닥 게이트는 큐브·체커 링·LED; 크기는 원래 프레임 통과 구멍에 맞춤, 책상 코스는 작게). 마커 인쇄는
  [웹 버전](https://devilcg.github.io/bangguseok-drone-ar/)의 *Print markers*나 `python mr_gates.py --print-markers --course courses/aerorush_room01.json`.
- **렌즈 보정 (권장, 광각 FPV 카메라)**: [ChArUco 보드](docs/charuco-board.pdf)를 A4로 인쇄해 평평한 판에 붙인다(크기는
  상관없다). 전송 중 **MR gates 카드 → Calibrate the lens**를 누르고, 보드를 카메라에 여러 각도·거리·화면 가장자리까지
  보여 주면 고글에 진행(0/15)이 뜨고 15장이 모이면 **LENS CALIBRATED**. 결과는 영상 소스별로 저장되고(PC 도구
  `tools/calibrate.py`의 calib.json과 같은 형식) 다음부터 자동으로 쓴다. 보정 전에는 화각으로 계산한다(폰 카메라 70°,
  수신기 110°, 개발자 패널 ⚙의 **MR lens**에서 변경).
- **마커 인쇄 (앱에서 바로)**: MR 화면 → 🖨 인쇄. 코스 마커를 **실제 크기**로 프린터나 PDF로 뽑아요. 쪽마다 10cm 자가
  있어 100% 인쇄인지 확인할 수 있고, A4보다 큰 마커(20cm 이상)는 점선대로 잘라 붙이는 조각으로 나와요(20cm = A4 2장).
  렌즈 보정용 ChArUco 보드도 같은 곳에서 인쇄. 내가 만든 ★ 코스도 돼요.
- **MR 전용 화면 (한글/영어)**: 메인 화면의 MR 카드에 켜기/끄기 스위치와 지금 코스 미니맵이 있고, 탭하면 MR 화면이 열려요.
  코스 카드를 옆으로 넘겨 고르고(길게 누르면 편집·보내기·삭제), 모드는 칩으로, 편집·기록·보내기·받기는 타일로, 음악·효과음·
  와이파이 레이스는 스위치로. 송출 중에는 재시작·맵 측정·렌즈 보정 버튼과 실시간 상태(랩·순위·GYRO·점수)가 맨 위에 와요.
  폰 언어가 한국어면 앱이 한글로 나와요.
- **와이파이 멀티 대결**: 같은 와이파이(또는 한 폰의 핫스팟)에 있는 폰끼리 같은 코스·같은 모드면 서로 보여요. 상대 드론이
  색깔별 드론과 이름표로 화면과 미니맵에 나오고, 왼쪽에 실시간 순위(1ST/2ND…)가 떠요. 레이스는 모두가 출발점에서 대기하면
  **같은 순간에 3·2·1 GO**로 시작하고, 끝나면 전원의 순위와 기록이 나와요. 송출 중 MR 카드 → **와이파이 레이스 참가**,
  **파일럿 이름** 설정. 각자 다른 방에서 같은 코스(같은 마커 배치)를 날아도 같이 레이스할 수 있어요(같은 네트워크 안).
- **코스 공유 (와이파이)**: 내가 만든 ★ 코스를 근처 폰에 보내요. 받는 폰: MR 카드 → 코스 목록 → **📥 코스 받기**로 대기,
  보내는 폰: **📡 코스 보내기** → 코스 선택(30초 동안 반복 전송). 받은 코스는 같은 이름으로 저장돼서 와이파이 레이스에서
  바로 같은 코스로 매칭돼요. 이미 있는 이름이면 바꾸기/복사본 저장을 고를 수 있어요.
- **코스 에디터**: 폰에서 직접 코스를 만들어요. MR 카드 → 코스 목록 → **＋ 새 코스** 또는 **✎ 편집**. 위에서 본 방 지도(1 m
  격자)에 게이트 7종(폴 링·체커 링·큐브·더블·깃발·LED 육각·LED 사각)을 탭해서 놓고, 끌어서 옮기고, 15°씩 돌리고, 높이를
  조절하고, 순서를 바꿔요. 레이싱 라인이 바로 그려지고, **방향 맞추기**를 누르면 모든 게이트가 진행 방향을 봐요. 저장하면
  ★ 내 코스로 목록 맨 위에 와요. 마커 맵을 측정한 코스를 편집하면 **실측된 마커 위치**가 그대로 보여서, 실제 방에 맞춰
  게이트를 놓을 수 있어요(기본 코스는 복사본으로 저장).
- **마커 맵 실측**: 마커를 줄자로 정확히 재서 붙일 필요가 없어요. 대충 붙인 뒤 송출 중 MR 카드 → **마커 맵 측정**을 누르고,
  폰 카메라(또는 드론)로 마커가 **2개 이상 같이 보이게** 방을 천천히 한 바퀴 돌면, 앱이 실제 위치를 계산해 코스에 맞춰요.
  모든 코스 마커가 연결되고 3초 지나면 자동 저장돼요(코스별로 저장). 코스에 없는 번호의 마커(4x4_50, 같은 크기)를 더 붙이면
  그것도 지도에 들어가서 추적 범위가 넓어져요. 저장 후 안내에 마커별로 설계 위치와 몇 cm 차이 나는지 보여줘요.
- **아케이드 요소**: 레이싱 라인 위에 빙글빙글 도는 금색 **코인**(통과하면 띠링, 랩마다 다시 채워짐), 게이트 정중앙 통과
  **PERFECT**, 4.5초 안에 연속 통과하면 **×2~×5 콤보**, 통과할 때 터지는 네온 링·불꽃 이펙트, 화면 오른쪽 **점수**.
- **타임어택 모드**: 20초로 시작, 게이트마다 +3초(PERFECT +4초). 0초가 되면 TIME UP, 코스별 최고 점수 TOP 10.
- **고스트 레이스**: 이 코스의 역대 베스트 랩 경로를 반투명 보라색 고스트 드론으로 다시 날려요(화면과 미니맵 둘 다).
  더 빠른 랩을 날면 그 랩이 새 고스트가 돼요.
- **사운드**: 8비트 칩튠 오리지널 BGM(마지막 랩엔 빨라짐), 3·2·1 카운트다운 삐-삐-삐-빵, 게이트 통과음, 랩·베스트랩·
  코스 신기록·피니시 팡파레. 폰 스피커/이어폰으로 나와요(고글은 영상만). MR 카드를 탭하면 음악·효과음을 따로 끌 수 있어요.
- **리더보드**: 코스마다 베스트 랩 TOP 10, 레이스(3랩·5랩) TOP 10을 폰에 저장해요. 레이스가 끝나면 순위표와 NEW RECORD가
  뜨고, MR 카드에서 기록 보기·초기화를 할 수 있어요.
- **드론 자세 연동 (ELRS/Crossfire + EdgeTX 조종기)**: 조종기를 같은 USB 허브에 꽂으면 드론 FC가 보내는 자세(자이로)를
  받아, 마커가 안 보여도 게이트가 드론과 함께 돈다. 마커가 보이는 동안 카메라 각도(업틸트)·FC 축 방향·요 드리프트를
  스스로 맞추고, 맞으면 OSD에 초록 **GYRO** 표시. 링크 품질(LQ)과 배터리 전압도 OSD에 뜬다.
  - EdgeTX: **SYS → Hardware → USB-VCP = Telemetry Mirror**(2.8 이상), USB를 꽂을 때 **USB Serial (VCP)** 선택
  - ExpressLRS: 텔레메트리 비율 **1:4~1:8** 권장(기본 1:64는 자세가 초당 몇 번뿐), Betaflight는 기본값(텔레메트리 켜짐) 그대로
  - 연결: 폰 USB-C → 허브 → 고글 · 수신기 · 조종기
- **비행 중 인식**: 마커를 잠깐 놓쳐도(블러, 화면 밖) 직전 속도·회전으로 0.5초까지 위치를 이어 가고, 그 사이 지난 게이트도
  통과로 센다. 그림을 그릴 때도 인식 시점에서 화면 시점까지 위치를 앞당겨 게이트가 덜 끌려온다. 인식은 작은·흐린·노이즈
  마커에 맞춰 조정했고(국소 대비 보정 CLAHE, 서브픽셀 코너) 어두운 방에서도 잘 잡힌다.
- **수신기 없이 시험**: ①이 폰 후면 카메라를 쓰므로, 폰을 들고 마커를 비추며 코스를 걸어 보면 된다.
- 내부: 카메라 영상을 OpenGL로 960px 이하로 줄여 읽고 OpenCV(ArUco 4x4_50, solvePnP)로 자세를 구한 뒤, 게이트를 먼
  것부터 삼각형으로 그려 같은 프레임에 합성한다. OSD는 Canvas로 초당 15번 그린다. 마커가 안 보이면 0.4초 유지.

## 소스에서 빌드 (macOS / Linux)

JDK 17 이상과 Android SDK(플랫폼 35)가 필요하다.

```bash
git clone https://github.com/devilcg/goggles2-android-bridge
cd goggles2-android-bridge
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties     # 내 SDK 폴더
./gradlew test                  # 통신 핵심부 테스트 (휴대폰 없이)
./gradlew installDebug          # USB 디버깅 켠 휴대폰 연결 상태에서
./gradlew assembleDebug         # APK만: app/build/outputs/apk/debug/app-debug.apk
```

Java가 없으면 JDK 17을 설치하고 `export JAVA_HOME=...`(예: `uv run --with install-jdk`로 설치).
푸시할 때마다 GitHub Actions에서 빌드되고, `app/build.gradle`의 `versionName`을 올리면(`docs/releases/v<버전>.md` 포함) APK가 든 릴리스가 자동으로 올라간다.

## 사용법 (1단계)

1. 고글 전원 켜기. 휴대폰 → 허브 → A-to-C 케이블 → 고글.
2. 앱을 열고 **Connect goggles and send test picture**를 누른 뒤 USB 접근을 허용.
3. 고글에서 **More > DJI Virtual Flight**를 연다. 로그에 identity 응답과 인코더 정보가 뜬다.
4. 상태 줄에 초당 프레임, 가장 큰 프레임, 키프레임 수, 버린 프레임 수가 나온다.
5. 지연 측정: 앱 화면의 ms 시계와 테스트 화면의 시계는 같은 시계다. 휴대폰 화면과 고글 화면을 한 장에 찍으면
   (예: 다른 폰을 접안렌즈에 대고) 두 숫자의 차이가 지연이다.

## 사용법 (2단계: 카메라)

1. **Picture: …** 버튼을 눌러 *Back camera*(후면) 또는 *Front camera*(전면)로 바꾸고, **Connect goggles and send**를
   누른 뒤 카메라 권한을 허용한다. 로그에 카메라와 실제 프레임 속도가 나온다(예: `back camera 0, 60-60 fps`).
2. 지연: 카메라로 ms 단위 시계(컴퓨터 화면의 스톱워치 페이지, 또는 거울에 비친 앱 시계)를 비추고, 그 시계와 고글
   화면을 한 사진에 담는다. 두 숫자의 차이가 빛이 들어와 고글에 보이기까지의 지연이다.
3. 카메라 영상은 테스트 화면보다 복잡해서 더 낮은 비트레이트 단계로 내려갈 수 있다. 상태 줄에 단계가 나온다.

## 동작 원리

[shramko-goggles-link](https://github.com/AndriiShramko/shramko-goggles-link) /
[goggles-bridge](https://github.com/Ammaar-Alam/goggles-bridge)의 PC 경로와 같다.

1. USB 인터페이스 4번(클래스 255/67/1), bulk OUT `0x04` / IN `0x85`.
2. DUML V1: heartbeat `00/00` → identity `00/ff`(`E3T ZV900` = Goggles 2, `ZV901` = Integra) → 시뮬레이터 모드 `0b/1a`.
   0.5초마다 heartbeat로 세션 유지.
3. H.264 프레임(키프레임은 앞에 SPS/PPS)을 978바이트씩 잘라 32바이트 영상 헤더를 붙여 V1 패킷 `0b/53`으로 보낸다.
4. **모든 프레임은 56,000바이트 이하.** 더 큰 프레임은 통째로 버리고 같은 세션에서 다음 키프레임부터 이어 보낸다.
   10초 안에 3번 버리면 멈춘다.
5. Goggles 2 실기 테스트에서 얻은 것([docs/research/goggles2](https://github.com/AndriiShramko/shramko-goggles-link/pull/143)):
   고글은 아무것도 보내기 전에도 identity에 답한다. 세션이 끊긴 뒤 `0b/1a`를 다시 보내면 **거부(`d6`)**되므로, 앱은
   다시 연결하지 않고 세션 안에서 복구한다.

## 참여하기

- 포크 → 브랜치 → PR. 테스트한 휴대폰, 안드로이드 버전, 고글 펌웨어를 적어 주세요.
- 시작하기 좋은 일: 2단계(CameraX → 인코더), 3단계(libuvc / 안드로이드 USB 카메라로 수신기 입력), 지연 측정,
  다른 휴대폰 테스트.
- Claude Code(Claude Opus 5.5)로 작성.

## 라이선스와 감사

GPL-3.0-or-later. 통신 코드는 Ammaar Alam의 **goggles-bridge**(GPL-3.0)를 옮긴 것이다. **Andrii Shramko**와
shramko-goggles-link 기여자들께 감사. UVC 수신기 드라이버는 Jiangdongguo의
[AndroidUSBCamera](https://github.com/jiangdongguo/AndroidUSBCamera) libuvc 모듈(Apache-2.0, saki4510t/UVCCamera
기반, `app/libs/NOTICE` 참고). MR 게이트는 [OpenCV](https://opencv.org)(Apache-2.0, Maven Central)를 쓴다. 앱 로고: AERORUSH FPV. DJI와는 관계없다.
