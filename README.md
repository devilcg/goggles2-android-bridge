# Goggles 2 Android Bridge — analog FPV in DJI Goggles 2

[한국어](README.ko.md) · by **AERORUSH FPV** (Cheonan · Asan FPV drone team)

## 🎉 Latest: v0.21.0 — a video-in for DJI Goggles 2

**[⬇ Download v0.21.0](https://github.com/devilcg/goggles2-android-bridge/releases/latest)** — pick a video source at the top and send it into **stock (not rooted) DJI Goggles 2**:

- **📡 Analog FPV** — a phone + a cheap analog receiver (UVC) flies an analog 5.8 GHz drone, with in-app DVR, goggle-fit / picture-enhance, and the MR Gate racing overlay.
- **📱 Phone-screen mirror** — mirror the phone's own screen into the goggles: **fly a phone sim with no analog gear at all**, just one USB-C cable. Follows screen rotation. ✅ Confirmed flying **FreeRider with a RadioMaster GX12 over Bluetooth**.
- Also the **phone camera**, a **test picture**, and a **PC/console screen** via an HDMI-to-USB (UVC) capture dongle.

<a href="docs/media/demo-goggles2-v0.18.7.mp4"><img src="docs/media/demo-goggles2-v0.18.7-poster.jpg" width="440" alt="Analog FPV flying live in DJI Goggles 2 with the in-goggle race overlay (v0.18.7)"></a>

▶ **[Watch the flight (v0.18.7)](docs/media/demo-goggles2-v0.18.7.mp4)** — real analog FPV into DJI Goggles 2, with the in‑goggle MR race overlay.

<img src="docs/media/app-v0.18.7.jpg" width="300" alt="AERORUSH bridge app v0.18.7: analog receiver transmitting at 1280x720, recording to the gallery (Movies/AERORUSH), goggle-fit and picture-enhance (Clean/Sharp/Vivid) controls">

---

**Get a picture into stock (not rooted) DJI Goggles 2 — from a phone.** The app sends video into the goggles over USB
through their own **More › DJI Virtual Flight** mode, turning the goggles into a general **video-in** display. Pick the
source at the top of the app: an **analog 5.8 GHz receiver (UVC)**, the **phone's own screen** (fly a phone sim), the
**phone camera**, or a **PC/console screen** through an HDMI-to-USB (UVC) capture dongle. No computer needed.
**Goggles Integra** uses the same Virtual Flight route and should work the same way (not yet tested). Goggles 3 is not
supported.

## 🏁 MR Gate — indoor mixed-reality FPV racing

Fly a real race course in your living room. **Stick a few printed markers on the floor or wall** — the drone's analog camera reads them and the app **spawns virtual race gates** in your room, overlaid on the FPV video right inside your goggles. Fly through each gate to score; it's couch‑to‑cockpit practice with no real gates to crash into. 🛋️

<a href="docs/media/demo-mr-gate.mp4"><img src="docs/media/demo-mr-gate-poster.jpg" width="300" alt="MR Gate course menu — Room basic, oval race, slalom, figure-8 courses built from floor markers"></a>

▶ **[Watch the MR Gate courses](docs/media/demo-mr-gate.mp4)**

**How it works**

- 🖨️ Print and place the markers — e.g. four 20 cm markers in a 1.5 m square on the floor
- 🎥 The analog camera reads the markers → race gates appear in your room, overlaid on the goggles view
- 🏁 Fly through the gates in order — score, lap times, and a ghost of your best lap to chase
- 🎮 Ready-made courses: Room basic, oval race, slalom, figure-8, spiral climb, dive, hairpin (Beginner → Hard)
- ⏱️ Modes: Practice · Race (3·2·1 GO, race friends over Wi-Fi) · Time attack — with 8-bit BGM

> **🚀 Now a second route — SDR direct: no receiver, no capture stick. More ways to fly.** We tested sending analog
> FPV to DJI Goggles 2 with **just a phone and a cheap Wi-Fi SDR dongle** (RTL8812BU). The phone receives the 5.8 GHz
> analog video in software and sends it to the goggles over the same Virtual Flight USB route — **no analog receiver,
> no capture stick, no HDMI box**. This targets **SDR-level latency**, far below the capture route.
>
> So you now have **two routes, pick what suits you**: the **capture route** on this page works today and is
> well-tested; the **SDR route** needs less hardware and aims for lower latency. Built on
> [Auburn/fpvDROID](https://github.com/Auburn/fpvDROID)'s SDR receiver with our goggles output —
> see the [fork](https://github.com/devilcg/fpvDROID/tree/goggles2-output).


> ### ⚠️ Motion break-up — improved in v0.1.8
> Some setups showed a blocky, "digital"-looking **break-up of the picture during motion**. v0.1.8 makes the stream more robust to it.
> If you still see it, **lower the goggle size to ~90%** in the app (**DJI** tab → *Goggles size*) — the black border keeps each frame under the goggles' per-frame limit.
> A cleaner VTX/camera power feed (a filtered BEC, not a noisy ESC BEC) fixes it at the source.

## Demo — SDR route, live analog in colour (2026-12-12)

The SDR route now decodes **real 5.8 GHz analog PAL live on the phone, in rich colour, at low latency** — it
feels no different from a direct FPV RX feed. Estimated glass-to-glass latency **~20–35 ms** (USB capture +
display dominate, not the decoder), on par with analog goggles. The decoder runs line-by-line (strips) with a
vertical flywheel: no tearing, no roll.

<a href="docs/media/demo-low-latency.mp4"><img src="docs/media/demo-poster.png" width="300" alt="SDR route demo — analog FPV decoded in colour on a phone"></a>

▶ **[Watch the demo video](docs/media/demo-low-latency.mp4)** · latency write-up and frames in
[`docs/reviews/`](docs/reviews/2026-12-12-streaming-decoder-latency.md).

**SDR route — what we used (shopping list):**

- **Wi-Fi SDR dongle (the "receiver"):** NEXI 802.11ac dual-band — **RTL8812BU** chipset. Any AC1300-class
  RTL8812BU USB 3.0 adapter works; it is *not* an HDZero receiver, just a cheap Wi-Fi dongle.
- **Powered USB hub:** UGREEN Uno 6-port USB 3.2 — must have its **own power input** (USB-C 3.2 in,
  USB-A 3.2 ports). It powers the dongle so the phone doesn't drain.
- **Android phone** + **DJI Goggles 2 / Integra** (goggles on a **USB-A** port — ⚠️ C-to-C does not work).

The app for this route is the SDR fork — [devilcg/aerorush-demod](https://github.com/devilcg/aerorush-demod)
(and the [fpvDROID fork](https://github.com/devilcg/fpvDROID/tree/goggles2-output)). The UVC analog-receiver
route below uses different hardware (see its own shopping list).

## New (v0.18) — less delay: the receiver and capture stick we chose

- **📡 Our receiver: BCUBE VTX-OTG** (5.8 GHz UVC OTG, 640x480 30 fps, USB-C, 26 g): plugs straight into the phone, and
  also has an **AV output** (Audio · Video · 5V · GND).
- **⚡ For less delay: AV-to-USB capture stick** (MacroSilicon MS210x, about ₩14,000): takes the receiver's AV output
  and sends **uncompressed YUY2 720x480**. Goggles 2 takes H.264 only, so the phone compresses once; with YUY2 that is
  the **only** compression (an OTG receiver's JPEG is compressed, decompressed and compressed again). **Aim about
  50 ms, expect about 60-70 ms** (HaloOS: about 22 ms plus its capture card). Not measured yet.
- **🧠 In the app**: uncompressed capture first with MJPEG fallback, **Receiver format** picker (Auto / YUY2 / MJPEG),
  Snapdragon low-latency encoding, frames sent the moment they're encoded, **540p / 480p** to test, **Language**
  picker (Phone / English / 한국어). All in the developer panel (gear, top right).

- **✨ Picture clean-up** (main screen › "Recording & picture"): **Original / Clean / Sharp / Vivid**, on the phone's
  GPU with no delay added. Clean takes out analog snow and the comb of interlaced lines and keeps edges (about half
  the noise on a test frame); Sharp adds crisp edges without bringing the snow back; Vivid adds a little contrast and
  colour for washed-out analog. Changes at once while flying; the DVR records it too.

<img src="docs/media/picture-cleanup.png" width="640" alt="Picture clean-up on a simulated noisy analog frame: Original, Clean, Sharp, Vivid">

Wiring, delay figures and what the app does: **[Receiver setup we chose](#receiver-setup-we-chose)**.

### Core video features (v0.17.0)

Features of the **bridge app itself**, with or without the MR gates: the main screen's **"Recording & picture"** card.

- **📹 Phone DVR**: records **exactly what the goggles get** (MR gates and OSD included) as MP4 in the phone's gallery
  (**Movies/AERORUSH**): **● REC** on the main screen's **"Recording & picture"** card, or **every flight
  automatically**. No second encoding, so no quality lost; a red **REC** blinks in the goggles.
- **📡 NO SIGNAL screen**: when the drone's video stops, or the receiver shows its flat blue / black screen, the goggles
  show **moving snow and NO SIGNAL** instead of a frozen picture, so a crash and a lost signal look different; the
  phone warns too.
- **📺 Picture shape**: **4:3 original** (bars on the sides), **16:9 stretched** or **16:9 filled** (cropped top and
  bottom); changes at once while sending, the MR gates follow.
- **📻 VTX channel plan (Wi-Fi race)**: say your channel and the pilots on the same Wi-Fi get low-interference channels
  (2: R1 R8 · 3: R1 R4 R8 · 4: R1 R3 R6 R8 · 5: R1 R2 F2 F4 E5 · 6: IMD6C); clashes show in red.
- **⏱ Latency**: the phone's part (picture in → goggles USB) shown live while sending; a full-screen clock and a photo
  guide measure the whole glass-to-glass delay.

MR gates features, separately: **[MR gates](#mr-gates-bangguseok-drone-ar-app-version)**: virtual race gates on printed markers — **obstacles
(spinning bar, sliding wall, laser)**, **gates placed by hovering**, **a room campaign (3 stars, 10 levels)**, course
editor, marker map measuring, marker printing, coins / PERFECT / combos, time attack, ghost, chiptune sound,
leaderboards, Wi-Fi races, course sharing, drone attitude over ELRS, English / Korean screens.

Open source (GPL-3.0-or-later). Issues and pull requests are welcome.

## It works

First live test, 5 December 2026: Galaxy Z Fold4 (Android 16) → USB-C hub → stock DJI Goggles 2
(firmware build Dec 24 2024). Test picture and phone camera at 1280x720, 30-60 fps, no dropped frames, delay too
small to notice by eye. The analog receiver path is in the app and waits for a receiver to test.

<p align="center">
  <a href="docs/media/demo.mp4"><img src="docs/media/demo.gif" width="320" alt="Test picture with a running clock inside the DJI Goggles 2 eyepiece"></a><br>
  <sub>Through the goggles' eyepiece: the test picture with its running clock. <a href="docs/media/demo.mp4">Full video (52 s)</a></sub>
</p>

| Phone camera in the goggles | The app, live | Goggles and phone |
|---|---|---|
| <img src="docs/media/goggles-view.jpg" width="260" alt="Phone camera picture seen through the goggles' lens"> | <img src="docs/media/app-live.jpg" width="260" alt="App with both steps green: Phone camera, Live 30 fps 1280x720"> | <img src="docs/media/goggles-and-phone.jpg" width="260" alt="DJI Goggles 2 showing the picture, phone app beside it"> |

<details><summary>Developer log from the same session</summary>

<img src="docs/media/app-log.jpg" width="420" alt="Earlier app screen: 30 fps, 1.3 Mbps, no dropped frames, handshake with DJI Goggles 2 ZV900">

The encoder steps down (bitrate and QP floor) until every frame fits the goggles' 56 KB cap, then runs with no drops.
</details>

## Quick start

1. **Download the APK** from [Releases](https://github.com/devilcg/goggles2-android-bridge/releases/latest)
   (from v0.6.1 releases share one signing key, so a new version installs over the old one; uninstall an older version once)
   (`goggles2-bridge-*.apk`), open it on the phone and allow "install unknown apps". Android 11 or newer.
2. **Connect**:
   ```
   [analog receiver (UVC)] ──┐
                             ├── USB-C hub (USB-A ports, PD pass-through) ── phone
   [DJI Goggles 2] ──────────┘    goggles: USB-A to USB-C data cable into a USB-A port
   ```
   Use the hub's **USB-A** port for the goggles. A USB-C to USB-C cable can make the goggles the USB host, and then
   the phone does not see them.
3. On the goggles: **More › DJI Virtual Flight**.
4. In the app: tap **① Video source** (allow USB and camera access), then **② Goggles** (allow USB access).
   Both turn green and the receiver's picture is in the goggles.

No receiver yet? Step ① falls back to the phone's back camera, so you can try everything now.
What to buy: [Shopping list](#shopping-list-analog-receiver-setup).

```
[analog VRX (UVC)] ─┐
                    ├─ USB-C hub (PD pass-through) ── phone (this app) ──┐
[DJI Goggles 2] ────┘   (goggles on a USB-A port, A-to-C data cable)     │
       ▲                                                                 │
       └──────── H.264 in DUML V1 video packets (Virtual Flight) ────────┘
```

## Status

| Phase | What | State |
|---|---|---|
| 1 | Goggles on USB, Virtual Flight handshake, **test picture** (1920x1080, 60 fps, moving bar + ms clock) | **picture shows in the goggles** (Galaxy Z Fold4, Android 16, USB-C hub, Goggles 2 ZV900 build Dec 24 2024); 61 fps sent; with the QP floor on every frame it ran **over 60 s without a stop** |
| 2 | Phone camera into the goggles (back or front, Camera2 straight into the encoder); measure delay | **works** on the Fold4: back and front camera at 30 fps (the cameras' 1080p limit); **1280x720 is shown by the goggles** and has no blocks when the phone is shaken (1080p did); delay too small to notice by eye, not yet measured |
| 3 | Analog 5.8 GHz UVC receiver into the goggles: userspace UVC driver ([AndroidUSBCamera](https://github.com/jiangdongguo/AndroidUSBCamera) libuvc, Apache-2.0), picture fitted into 1280x720 with OpenGL; also Camera2 external cameras on phones that offer them | code written, waiting for a receiver |
| 4 | **MR gates**: virtual gate kit on ArUco markers (ring, cube, double, flag, LED), racing line, lap times, game-style OSD and minimap (OpenCV) | code written, not yet flown |
| 5 | **Video features**: phone DVR (MP4 of what the goggles show), NO SIGNAL snow, picture shape (4:3 / 16:9), latency meter, VTX channel plan | code written (v0.17.0), not yet tried |

The protocol core (packets, checksums, video packets, session, 56 KB frame guard) is plain Java and is checked
**byte for byte against goggles-bridge** (`app/src/test`). On the Fold4 the USB link, handshake and
Virtual Flight work; the Qualcomm encoder (`c2.qti.avc.encoder`) makes some frames over 56 KB, so the app steps the
bitrate and QP floor down until they fit.

## What you need

- Android 11 or newer with USB host (OTG). First target: Galaxy Z Fold4.
- **USB-C hub with USB-A ports** (PD pass-through recommended). Plug the goggles into a **USB-A port with a USB-A to
  USB-C data cable**: on a Mac, a USB-C to USB-C cable made the goggles the host and the computer saw no device.
- DJI Goggles 2 (tested firmware 01.11 on a Mac) or Goggles Integra (untested). **Goggles 3 is not supported** by this
  route; it shares the USB id and is refused after its identity reply.
- Phase 3: a 5.8 GHz receiver that shows up as a USB camera (UVC), e.g. Eachine ROTG02 or Skydroid 5.8G UVC.

## Shopping list (analog receiver setup)

The receiver must say **UVC** (shows up as a USB camera) and **OTG**. Any of these:

| Item | Why | About |
|---|---|---|
| ★ **BCUBE VTX-OTG** (5.8 GHz UVC OTG, USB-C, AV output) | **our pick**: straight into the phone, and its AV output feeds the capture stick below | AliExpress |
| ★ **AV-to-USB capture stick** (MacroSilicon MS210x, 1.25 mm 4-pin in, YUY2 720x480) | **our pick for less delay**: uncompressed into the phone ([wiring](#receiver-setup-we-chose)) | ₩14,000 |
| **Eachine ROTG02** (5.8 GHz, 150 ch, diversity, UVC OTG) | the common one; FPV apps see it as "USB2.0 PC Camera"; about 100 ms on its own | £26 / ₩45,000 |
| **Skydroid 5.8G UVC** (dual antenna OTG receiver) | same idea, often sold with a USB-C lead | $40 / ₩55,000 |
| **EWRF 5.8G 48CH OTG UVC** | older, 48 channels | $55 |
| **USB-C hub** with **2+ USB-A ports** and **USB-C PD pass-through** | receiver and goggles on one phone; PD keeps the phone charged | ₩20,000-40,000 |
| **USB-A to USB-C data cable** (not charge-only) | goggles into a USB-A port of the hub | ₩5,000 |

Not compatible: digital systems (DJI O3/O4, Walksnail, HDZero) - they are not analog. Prices are rough (Dec 2026).

## Phone settings (once, before flying)

When the phone saves power by slowing or closing the app, the picture stutters or the delay grows. Samsung Galaxy
names below; other phones have the same switches under similar names.

1. **Power saving off**: Settings › Battery › Power saving **off**.
2. **No battery limit for this app**: Settings › Apps › Goggles Bridge › Battery › **Unrestricted**.
3. **Not a sleeping app**: Settings › Battery › Background usage limits › **Put unused apps to sleep off**, and add
   Goggles Bridge to **Never sleeping apps**.
4. **Performance profile** (where offered): Settings › Battery › Performance profile › **Standard** (not Light).
5. **USB permission always**: when the receiver or goggles are plugged in, tick **"Always open for this USB device"**.
6. **Keep the app in front** while flying; don't switch apps. The screen stays on while the app is open.
7. **Heat and power**: charge through a PD hub while flying and take off a thick case. A hot phone slows itself down.

## This app or HaloOS?

[HaloOS](https://halo.racecopter.io/) is a separate, independent add-on that installs on DJI Goggles 2 and can show a
USB capture card straight in the goggles. Both get analog video into DJI goggles; they suit different pilots.

| | This app | HaloOS |
|---|---|---|
| Goggles | **stock, nothing installed** | an add-on installed on the goggles, at your own risk |
| Path | receiver → phone (re-encodes to H.264) → goggles over USB | receiver → AV-to-HDMI → capture card → goggles |
| Delay | higher: the phone encodes and the goggles decode; an all-in-one OTG receiver alone is about 100 ms | lower: about 22 ms plus the AV-to-HDMI converter, as HaloOS states |
| Also | MR gates, phone DVR, NO SIGNAL screen, VTX channel plan | head tracking, DJI Neo, HDMI In for consoles and laptops |

**Lowest delay matters most** (racing, tight gaps): HaloOS. **Stock goggles, just a phone**, or the MR gates: this
app. For less delay here: set the VTX to NTSC (30 frames instead of PAL's 25) and pick a receiver that can send
uncompressed YUYV (used first since 0.18.1, [#20](https://github.com/devilcg/goggles2-android-bridge/pull/20)).

### Receiver setup we chose

| Part | What | Why |
|---|---|---|
| Receiver | **BCUBE VTX-OTG** 5.8 GHz OTG receiver ([maker](https://github.com/BCUBE-RC/VTX-OTG)): 5645-5945 MHz, 640x480 30 fps, USB-C, one antenna, 26 g | plugs straight into the phone; also has an **AV output** (4 pins: Audio, Video, 5V, GND) |
| If the delay shows | **AV-to-USB capture stick** (MacroSilicon MS210x, 1.25 mm 4-pin input): YUY2 720x480 30 fps uncompressed, or MJPEG up to 1280x720 60 fps | takes the receiver's AV output instead of its own USB video: one fast capture step, nothing to decode on the phone with YUY2 |

Wiring for the capture stick: receiver **Video → stick video, GND → GND** (Audio optional). 5V: either the stick powers
the receiver through the 5V pin and the receiver's USB-C stays empty, or the receiver gets its own USB-C power and the
5V pin stays unconnected: never both. Check the stick's pin labels before connecting.

Delay: the OTG receiver straight into the phone is about 100 ms on its own (maker's figure). With the capture stick
in YUY2 (developer panel › Receiver format › YUY2) **we aim for about 50 ms**, close to what HaloOS gives (about 22 ms
plus its capture card and converter), and **expect about 60-70 ms**: a clear cut in delay for the price of a ~$10
capture stick.

Why it's faster: Goggles 2 takes H.264 only, so the phone has to compress once whatever the source. With an
**uncompressed (YUY2) capture that one compression is the only one**: the OTG receiver compresses each picture to
JPEG and the phone has to decompress it again before compressing it to H.264 (three steps); the capture stick sends YUY2 at the analog picture's own size
(720x480), so there is nothing to compress, nothing to decompress and nothing to rescale before the phone's
encoder. Each picture goes on as soon as it's captured instead of waiting in the receiver's buffer.
**Not measured yet**: the developer panel's full-screen clock gives the real number.

What the app does for low delay:

- **Uncompressed first**: takes YUY2 from the receiver or capture stick when offered (0.18.1); if it sends nothing for
  2.5 s, MJPEG at the same size by itself. The developer panel can force YUY2 or MJPEG to compare (0.18.3).
- **The receiver's fastest frame rate** is asked for.
- **No copies, no screen in the way**: each picture goes through OpenGL straight into the encoder's input surface; the
  phone's display and its refresh rate play no part.
- **Encoder set for real time**: Baseline H.264, no B-frames, real-time priority, low-latency mode, and on Snapdragon
  phones the chip's own low-latency switch (falls back to the plain settings where refused, 0.18.1).
- **Sent as soon as encoded**: each frame goes to the goggles over USB straight away, no queue to fill.
- **Smaller pictures to test**: 540p and 480p in the developer panel; less to encode and decode if the goggles show them
  (0.18.2).
- **Measure it**: live delay of the phone's part while sending, and a full-screen clock for the whole glass-to-glass
  delay.

## MR gates (Bangguseok Drone AR, app version)

**Virtual FPV gates over the analog picture, in DJI Goggles 2.** Put a few printed ArUco markers on the floor and you
have a race course anywhere (living room, gym, field) without real gates. This is the PC
[Bangguseok Drone AR simulator](https://github.com/devilcg/bangguseok-drone-ar) (`mr_gates.py`) moved into the
phone app: **no computer**.

<p align="center">
  <img src="docs/media/mr-room-circuit-01-map.jpg" width="49%" alt="AERORUSH Room Circuit 01 course map">
  <img src="docs/media/mr-room-circuit-01-fpv.jpg" width="49%" alt="Goggles view before the start">
</p>
<p align="center"><sub>AERORUSH Room Circuit 01: course map and the goggles view before the start (design renders)</sub></p>

<p align="center">
  <img src="docs/media/mr-web-practice.png" width="49%" alt="Practice: GO! after the start gate">
  <img src="docs/media/mr-web-race.png" width="49%" alt="Race: FALSE START during the countdown">
</p>
<p align="center"><sub>Running (Bangguseok AR web version): the gates come from real marker detection on the floor markers. This app draws the same gates, OSD and race mode, over the drone video. Left: practice just after the start gate; right: race countdown with a false start.</sub></p>

<p align="center">
  <img src="docs/media/mr-kit-room.png" width="49%" alt="Room basic course with the gate kit">
  <img src="docs/media/mr-kit-desk.png" width="49%" alt="Desk basic course, small gate kit">
</p>
<p align="center"><sub>The old courses with the gate kit: Room basic (four 20 cm markers, left) and Desk basic (one 10 cm marker, small gates, right). Real marker detection.</sub></p>

```
[drone camera] ─5.8 GHz─ [receiver (UVC)] ── phone: find markers → draw gates + OSD → H.264 ── [DJI Goggles 2]
```

**Gate kit** (`type` in the course file):

| Gate | Looks like | Pass |
|---|---|---|
| `ring` | red / white ring between two poles (start / finish) | through the ring |
| `small` | small checker ring on a foot (low dive) | through the ring |
| `cube` | cube of four rounded square frames | through the cube |
| `double` | LED hexagon with a rounded square on top | **the top** (both with `"take": "any"`) |
| `flag` | flag on a pole, dashed arc on the floor | round the flag (+u side) |
| `hex` / `square` | amber hexagon / white rounded square LED | through the frame |

The next gate glows cyan with **NEXT** above it; passed gates fade to green. The racing line is dotted on the floor,
the leg to the next gate in cyan.

**OSD (game style)**: chunky italic numbers with a gradient and an outline. Gold lap time and BEST bottom right, lap
and gate pills bottom left, minimap top right (course, next leg, your drone), marker tracking top left, GO! / BEST LAP
/ time difference top centre, and a lap board hanging over the start gate.

- **Use**: tap **MR gates** under **① Video source** and pick a course, then start **② Goggles**.
- **Modes** (picked after the course):
  - **Practice**: the clock starts at the first gate (START); fly the gates in order and back through START for a
    lap. Laps go on without end.
  - **Race, 3 or 5 laps**: once the markers are seen for a second a big **3-2-1** countdown runs and **GO!** starts
    the race clock. Through START before GO is a **FALSE START** (the countdown starts again). Lap board and pill show
    2/3, the last lap says **FINAL LAP**. At the finish a **result card** (total, every lap, best in green) shows for
    10 s, then the next countdown.
  - Tap the card while flying to reset the lap or race.
- **Courses**: default **AERORUSH Room Circuit 01** (15.4 m, 7 gates, about 4.2 × 6.4 m, six 20 cm markers on the
  floor as in the map) plus the 22 courses of the AR repository, **all now built from the gate kit with a racing line**
  (gate 1 a pole ring START; floating gates hexagon / cube / ring / LED, floor gates cube / checker ring / LED; each
  opening sized to the old frame, so desk courses get small gates). Print
  markers with *Print markers* on the [web version](https://devilcg.github.io/bangguseok-drone-ar/) or
  `python mr_gates.py --print-markers --course courses/aerorush_room01.json`.
- **Lens calibration (recommended for wide FPV cameras)**: print the [ChArUco board](docs/charuco-board.pdf) on A4 and
  stick it flat (its size does not matter). While sending, tap **MR gates → Calibrate the lens** and show the board to
  the camera from many angles, distances and out to the picture edges: the goggles count 0/15, then **LENS
  CALIBRATED**. Saved per video source (same calib.json format as the PC tool `tools/calibrate.py`) and used from then
  on. Before that the field of view is used (phone camera 70°, receiver 110°; **MR lens** in the developer panel ⚙).
- **Print markers from the app**: MR screen → 🖨 Print: the course's markers at **true size** to a printer or a PDF,
  a 10 cm ruler on every page to check the scale, markers bigger than A4 in pieces to cut and tape (20 cm = two A4
  pages). The lens calibration board prints from there too. Works for your own ★ courses.
- **MR screen (English / Korean)**: the MR card on the main screen has an on/off switch and a minimap of the course;
  tap it for the MR screen: swipe through course cards (long-press to edit, send or delete), modes as chips, edit /
  records / send / receive as tiles, music, effects and the Wi-Fi race as switches. While sending, restart, marker map
  and lens calibration come first, with the live state (lap, place, GYRO, score). The app follows the phone's language.
- **Race together on Wi-Fi**: phones on the same Wi-Fi (or one phone's hotspot) with the same course and mode see each
  other: every rival is a coloured drone with a name tag, in view and on the minimap, with live standings (1ST, 2ND…).
  A race starts on every phone at the same moment once everyone holds at the start, and the result shows everyone's
  place and time. MR card (while sending) → **Race together on Wi-Fi**, **Pilot name**. Pilots can fly the same course
  in different rooms too (same network).
- **🚧 Obstacles**: things to fly **around**, not through — a **spinning bar**, a **wall sliding up and down**, a **laser
  curtain** switching on and off (its emitters blink first). Touching one: a thud, red edges, **+2 s**, the combo gone.
  Placed from the course editor's palette.
- **📍 Place gates by hovering**: while sending, MR screen → **Place gates by hovering** → pick a type, Start → fly, and
  **hover still for 2 s**: a gate (or obstacle) drops right there, facing where the drone faces, at its height. Hands
  stay on the sticks and gates only go where you can really fly. Undo, start from scratch, save (built-in courses as a
  ★ copy).
- **🏆 Room campaign (3 stars)**: ten levels on the same four 20 cm markers (two with obstacles). One star for a lap,
  two and three for the target times; a level opens with a star on the one before. The goggles show the next star's
  time; a new star says ★★★ GOLD!
- **Course sharing (Wi-Fi)**: send your ★ courses to phones nearby. Receiving phone: MR card → course list →
  **📥 Receive courses**; sending phone: **📡 Send a course** → pick one (sent round for 30 s). A received course keeps
  its name, so Wi-Fi races match it straight away; if the name exists, replace it or keep a copy.
- **Course editor**: make courses on the phone. MR card → course list → **＋ New course** or **✎ Edit**. On a top view of
  the room (1 m grid), tap to place any of the seven gates (pole ring, checker ring, cube, double, flag, LED hexagon,
  LED square), drag to move, turn in 15° steps, raise or lower, reorder. The racing line is drawn as you go; **Face
  along** turns every gate along the course. Saved courses come first in the list (★). Editing a course with a
  measured marker map shows the markers **where they were measured**, so gates go where the room really has room
  (built-in courses are saved as a copy).
- **Marker map measuring**: no tape measure needed. Stick the markers down roughly, then (while sending) tap the MR card →
  **Measure the marker map** and walk the room slowly with the phone camera (or the drone) so that two or more markers
  are in view at a time. The app works out where they really are and fits the course onto them; once every course
  marker is joined for 3 s it is saved for that course. Extra markers (other ids of the 4x4_50 set, same size) join
  the map too and widen the tracked area. The message after saving says how far each marker is from the plan.
- **Arcade touches**: spinning gold **coins** along the racing line (a chime each, refilled every lap), **PERFECT**
  for a pass through the middle, **×2 to ×5 combos** for gates in a row within 4.5 s, a neon ring and sparks bursting
  from every gate passed, and a **score** on the right.
- **Time attack**: 20 s on the clock, +3 s per gate (+4 s for a perfect one); TIME UP at zero; top-10 scores per course.
- **Ghost race**: the best lap ever flown on the course flies again as a translucent violet ghost drone, in view and
  on the minimap. Beat it and your lap becomes the new ghost.
- **Sound**: an original 8-bit chiptune soundtrack (faster on the final lap), the 3-2-1 countdown beeps and GO, gate
  pings, lap / best lap / course record / finish fanfares. From the phone's speaker or earphones (the goggles get
  video only); music and effects can be turned off separately from the MR card.
- **Leaderboard**: the ten best laps and the ten best races (3 and 5 laps) of every course are kept on the phone. The
  race result shows the board and NEW RECORD; the MR card shows and clears it.
- **Drone attitude (ELRS / Crossfire + EdgeTX radio)**: plug the radio into the same USB hub and the app reads the
  attitude (gyro) the flight controller sends, so the gates turn with the drone even with no marker in view. While
  markers are seen it learns the camera uptilt, the flight controller's axis signs and its yaw drift; when they match,
  the OSD shows a green **GYRO**. Link quality (LQ) and battery voltage show in the OSD too.
  - EdgeTX: **SYS → Hardware → USB-VCP = Telemetry Mirror** (2.8 or later); pick **USB Serial (VCP)** when plugging in
  - ExpressLRS: telemetry ratio **1:4 to 1:8** (the default 1:64 sends the attitude only a few times a second);
    Betaflight as it comes (telemetry on)
  - Wiring: phone USB-C → hub → goggles, receiver, radio
- **Tracking while flying**: when the markers drop out for a moment (blur, out of view) the pose carries on at its
  last speed and turn for up to 0.5 s, and gates flown through meanwhile still count. Each frame is also drawn with the
  pose moved forward to that frame's moment, so gates lag less. The detector is tuned for small, blurred, noisy
  markers (local contrast CLAHE, sub-pixel corners) and copes with dim rooms.
- **Without a receiver**: ① falls back to the phone's back camera; hold the phone and walk the course.
- Inside: the picture is read back through OpenGL at 960 px or less, OpenCV (ArUco 4x4_50, solvePnP) gives the camera
  pose, the gates are drawn far to near as triangles into the same frame; the OSD is drawn with Canvas 15 times a
  second. Without a marker the last pose is kept for 0.4 s.

## Build from source (macOS / Linux)

Needs JDK 17+ and the Android SDK (platform 35).

```bash
git clone https://github.com/devilcg/goggles2-android-bridge
cd goggles2-android-bridge
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties     # your SDK folder
./gradlew test                  # protocol core tests (no phone needed)
./gradlew installDebug          # phone connected with USB debugging on
./gradlew assembleDebug         # or just the APK: app/build/outputs/apk/debug/app-debug.apk
```

No Java? `export JAVA_HOME=...` to a JDK 17 (for example one installed with `uv run --with install-jdk`).
Every push is built on GitHub Actions; raising `versionName` in `app/build.gradle` (with `docs/releases/v<version>.md`) publishes a release with the APK.

## Use (phase 1)

1. Goggles on. Phone → hub → USB-A to USB-C cable → goggles.
2. Open the app, press **Connect goggles and send test picture**, allow USB access.
3. On the goggles, open **More > DJI Virtual Flight**. The log shows the identity reply and the encoder.
4. The status line shows frames per second, largest frame, keyframes and dropped frames.
5. Delay: the app shows a millisecond clock and the test picture draws the same clock. Photograph the phone screen and
   the goggles' view in one shot (e.g. a second phone at the eyepiece): the difference is the delay.

## Use (two steps)

1. **Video source**: tap it. A plugged-in UVC receiver is found and asked for USB access (Android also asks for
   the camera permission: it treats receivers as cameras). No receiver: the phone's back camera is used.
2. **Goggles**: open More › DJI Virtual Flight on the goggles, then tap. It turns green and shows fps and Mbps.

The gear (top right) opens the developer panel: picture override (Auto / Test / Back / Front), resolution (720p, 1080p, and 540p / 480p to test: less delay if the goggles show them), receiver format (Auto / YUY2 uncompressed / MJPEG, to compare receivers and capture sticks), language (the phone's, English or Korean), encoder
numbers, the 56 KB frame-size bar and the log.

Why a userspace driver: Android's own USB camera support (Camera2 `LENS_FACING_EXTERNAL`) exists on very few
phones; Samsung phones generally do not have it. FPV receiver apps talk to the receiver themselves over USB
(isochronous transfers through libusb); this app does the same.

## Use (phase 2: camera)

1. Tap **Picture: …** until it says *Back camera* (or *Front camera*), then press **Connect goggles and send** and
   allow camera access. The log shows the camera and the frame rate it gave (e.g. `back camera 0, 60-60 fps`).
2. Delay: point the camera at a clock that shows milliseconds (e.g. a stopwatch page on a computer screen, or the
   app's own clock in a mirror) and photograph that clock and the goggles' view in one shot. The difference between
   the two readings is the delay from light to goggles.
3. A camera picture has more detail than the test picture, so the app may step down to a lower bitrate; the
   status line shows the step.

## How it works

Same route as the PC bridge of [shramko-goggles-link](https://github.com/AndriiShramko/shramko-goggles-link) /
[goggles-bridge](https://github.com/Ammaar-Alam/goggles-bridge):

1. USB interface 4 (class 255/67/1), bulk OUT `0x04` / IN `0x85`.
2. DUML V1: heartbeat `00/00` → identity `00/ff` (`E3T ZV900` = Goggles 2, `ZV901` = Integra) → simulator mode
   `0b/1a`. Heartbeats every 0.5 s keep the session.
3. Each H.264 access unit (keyframes with SPS/PPS in front) is cut into 978-byte pieces, each with a 32-byte video
   header, in V1 packets `0b/53`.
4. **Every frame stays at or under 56 000 bytes.** A larger frame is dropped whole and sending goes on from the next
   keyframe, in the same session; three drops within 10 s stop the stream.
5. Lessons from live tests on Goggles 2 (see
   [docs/research/goggles2](https://github.com/AndriiShramko/shramko-goggles-link/pull/143)): the goggles answer
   identity with nothing sent before it; after a dropped session a new `0b/1a` is **rejected (`d6`)**, so the app
   recovers inside its session instead of reconnecting.

## Contributing

- Fork, branch, pull request. Say which phone, Android version and goggles firmware you tested with.
- Good first steps: phase 2 (CameraX into the encoder), phase 3 (UVC receiver via libuvc / Android USB camera),
  latency measurements, more phones.
- Written with Claude Code (Claude Opus 5.5).

## License and credits

GPL-3.0-or-later. The protocol code is ported from **goggles-bridge** by Ammaar Alam (GPL-3.0). Thanks to
**Andrii Shramko** and the shramko-goggles-link contributors. The UVC receiver driver is the libuvc module of
[AndroidUSBCamera](https://github.com/jiangdongguo/AndroidUSBCamera) by Jiangdongguo (Apache-2.0, based on
saki4510t/UVCCamera; see `app/libs/NOTICE`). MR gates use [OpenCV](https://opencv.org) (Apache-2.0, from Maven Central). App logo: AERORUSH FPV. Not affiliated with DJI.
