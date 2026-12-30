<p align="center">
  <img src="docs/banner.svg" alt="X28Pro Panel — Android app for the ZLT X28 Pro modem" width="100%">
</p>

<h1 align="center">X28Pro Panel</h1>

<p align="center">
  <b>Your ZLT X28 Pro modem, in your pocket.</b><br>
  A Persian/English Android app that mirrors the modem's web panel —
  dashboard, internet, Wi-Fi, SMS, firewall and more, right from your phone.
</p>

<p align="center">
  <a href="https://github.com/AbadanVpn/X28Pro-Panel/releases/latest"><img src="https://img.shields.io/github/v/release/AbadanVpn/X28Pro-Panel?style=for-the-badge&color=2563eb&label=Latest" alt="Latest release"></a>
  <a href="https://github.com/AbadanVpn/X28Pro-Panel/releases"><img src="https://img.shields.io/github/downloads/AbadanVpn/X28Pro-Panel/total?style=for-the-badge&color=7c3aed&label=Downloads" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-34d399?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-Compose-818cf8?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin + Jetpack Compose">
  <img src="https://img.shields.io/badge/UI-FA%20%7C%20EN-fb923c?style=for-the-badge" alt="Persian / English UI">
</p>

<p align="center">
  <a href="#-download--install"><b>⬇️ Download</b></a> ·
  <a href="#-features">Features</a> ·
  <a href="#-screenshots">Screenshots</a> ·
  <a href="#%EF%B8%8F-safety-notes">Safety notes</a> ·
  <a href="#-building">Building</a> ·
  <a href="README-fa.md">🇮🇷 فارسی</a>
</p>

---

## ✨ Why X28Pro Panel?

| | |
|---|---|
| 📱 **The whole panel, on your phone** | Dashboard, internet & APN, Wi-Fi, devices, USSD, SMS, phonebook, firewall, parental controls and management — in the same order as the modem's own web panel. |
| 🌐 **Persian & English** | Full FA (RTL) / EN (LTR) interface with the Vazirmatn font; switch any time from the top bar. |
| 🔒 **Local & private** | Talks only to your modem on the home network. No account, no server, no tracking. Login uses the panel's own challenge + SHA-256 hash — the raw password is never sent, and optional on-phone storage uses the Android Keystore. |
| 📷 **Wi-Fi QR code** | Show a scannable QR for each band so guests connect without typing the password. |
| 🛡️ **Careful by design** | Forms only save after a complete, successful read; dangerous changes ask twice and warn about disconnects; a lost modem answer is never blindly retried. |

## 🧩 Features

| Section | What's inside |
|---|---|
| 📊 **Dashboard & status** | Signal, network type, RSRP/RSRQ/SINR, WAN/LAN and DHCP information, connected devices, auto-refresh every 10 seconds |
| 🌍 **Internet** | Network mode, band & cell lock, APN and multiple APN, SIM/eSIM, WAN mode, IP passthrough, VLAN, routing |
| 📶 **Wi-Fi** | 2.4 GHz & 5 GHz settings, unified Wi-Fi, extra SSIDs, QR code, WPS, MAC black/white list, advanced radio options |
| 🖥️ **Device** | DHCP & reservations, VPN (L2TP/PPTP/IPSec/GRE/VXLAN/L2TPv3), MESH, voice/VoLTE, temperature, antenna |
| 💬 **USSD · SMS · Phonebook** | Send USSD codes, read/send SMS, manage contacts |
| 🔥 **Firewall** | DMZ, port forwarding, UPnP, filters, speed limit, remote web access, access control |
| 👨‍👩‍👧 **Parental control** | Device rules and schedules |
| ⚙️ **Management** | Password, scheduling, reboot, diagnostics, AT commands, online update — with warnings where they matter |

## 📸 Screenshots

| Login | Dashboard | Wi-Fi |
|:---:|:---:|:---:|
| <img src="docs/screenshots/en-login.jpg" width="230" alt="Login"> | <img src="docs/screenshots/en-dashboard.jpg" width="230" alt="Dashboard"> | <img src="docs/screenshots/en-wifi.jpg" width="230" alt="Wi-Fi"> |
| **APN** | **Band lock** | **Firewall** |
| <img src="docs/screenshots/en-apn.jpg" width="230" alt="APN"> | <img src="docs/screenshots/en-advanced.jpg" width="230" alt="Band lock"> | <img src="docs/screenshots/en-firewall.jpg" width="230" alt="Firewall"> |

## ⬇️ Download & install

1. Download the latest **`X28Pro.Panel.apk`** from the
   [**Releases page**](https://github.com/AbadanVpn/X28Pro-Panel/releases/latest)
   (a `.sha256` checksum file is attached to every release).
2. Install it on your Android phone (Android 8.0 or newer). Android may ask
   you to allow installs from your browser/files app, and Play Protect may
   show a scan prompt for sideloaded apps — the APK is signed with the same
   key for every release, so updates install in place.
3. Connect the phone to the **modem's own Wi-Fi** and turn any **VPN off** —
   the app reaches the panel over the local network only.
4. Enter the modem address (usually `192.168.70.1`) and your panel
   username/password, exactly as in the web panel.

> [!NOTE]
> Current version: **0.8.2**. The app was built and checked against one
> ZLT X28 Pro on Irancell TD-LTE; other firmware variants may behave
> slightly differently.

## ⚠️ Safety notes

> [!WARNING]
> **Firmware update / FOTA** is in the app with a warning: a firmware
> update may remove the modem's carrier unlock. Do not touch it unless
> completely sure, and keep auto-update off. **SIM unlock (NCK)** likewise:
> if the modem is already unlocked, leave it alone — a wrong code can lose
> the unlock or permanently lock the modem, and attempts are limited.
> **AT commands** can break the connection or settings; only send a
> command whose effect you know exactly.

- **Advanced sections, first save with care.** Some advanced payloads
  (VPN/IPSec, L2TPv3, VLAN, MESH, voice/VoLTE, cell lock, SMS settings…)
  come from the panel API map and are not yet tested on every firmware.
  Change one thing at a time, and expect some saves (network mode, APN,
  Wi-Fi, VPN, VLAN…) to drop the connection briefly.
- **Web-panel only, deliberately:** firmware *file upload* and *log file
  download* stay in the modem's web panel. Network diagnostics
  (ping/traceroute/packet capture) can be started/stopped in the app, but
  results and capture downloads are in the web panel.
- **No config backup/restore** — on the tested firmware the modem's own
  web panel has no such section either (only log export, Export
  Log/COMMLOG), so it exists in neither the app nor that panel.
- The panel's industrial sections (DIDO, serial, Modbus, industrial
  traffic statistics) and a few hidden firmware pages (separate advanced
  SIP, SMS status report) are not in the app; on the tested firmware they
  do not appear in the panel menu either.

## 🔨 Building

JDK 17 and Android SDK 34 are required (`sdk.dir` in `local.properties`
or the `ANDROID_HOME` variable). On networks where IPv6 does not work
properly, `GRADLE_OPTS=-Djava.net.preferIPv4Stack=true` is needed; the
same option is in `org.gradle.jvmargs` in `gradle.properties` so the
Gradle daemon starts with the same setting.

```bash
./gradlew testDebugUnitTest   # unit tests
./gradlew assembleRelease     # signed release build
```

The signing key lives outside the repo in `../signing/` and the release
build stops without it; without the key only debug/test builds are
possible.

| | |
|---|---|
| Package | `com.abadanvpn.x28manager` |
| minSdk / targetSdk | 26 / 34 |
| Stack | Kotlin + Jetpack Compose Material3 |
| Font | Vazirmatn |

---

<p align="center">
  Made for ZLT X28 Pro owners · <a href="README-fa.md">نسخه‌ی فارسی</a> ·
  <a href="https://github.com/AbadanVpn/X28Pro-Panel/releases">All releases</a>
</p>
