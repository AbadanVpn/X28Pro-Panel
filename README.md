# X28Pro Panel

[فارسی](README-fa.md)

A complete Android app for the **ZLT X28 Pro** 4G/5G modem, bringing the
modem's web control panel to your phone in Persian and English.

The app talks directly to the modem on your home network (default panel
address `192.168.70.1`) using the panel's own protocol: a one-time login
challenge plus a salted SHA-256 password hash. Your password is never sent
in plain text, never leaves your phone except to the modem itself, and is
only stored on the phone (encrypted with the Android Keystore) if you ask
for it. There is no server, no account and no tracking.

## Screenshots

| Dashboard | Wi-Fi | APN | Advanced |
|---|---|---|---|
| <img src="docs/screenshots/en-dashboard.jpg" width="200"> | <img src="docs/screenshots/en-wifi.jpg" width="200"> | <img src="docs/screenshots/en-apn.jpg" width="200"> | <img src="docs/screenshots/en-advanced.jpg" width="200"> |

## Features

- **Dashboard** — network type and operator, signal level ring,
  RSRP/RSSI/RSRQ/SINR (including 5G values), PCI, frequency, SIM status,
  uptime, firmware version, auto-refresh every 10 seconds
- **Wi-Fi** — 2.4 GHz and 5 GHz settings: on/off, SSID broadcast, name,
  password
- **APN** — list, default selection, add/edit/delete, MTU, IP type, NAT
- **SMS & USSD** — inbox/outbox, send, delete, mark read; USSD with
  operator replies and session cancel
- **Home & DHCP** — DHCP server settings, fixed IP reservation (for
  example for a PS5), modem firewall on/off and level
- **Advanced** — network mode (2G/3G/4G/5G, TDD/FDD), 4G/5G band lock,
  PCI (tower) lock with neighbor scan, port forwarding, DMZ, UPnP
- **Filters** — IP/port, URL and MAC filter rules
- **Parental control** — master switch, per-device time limits, blocked
  sites, per-device speed limits
- **VPN & System** — L2TP/PPTP VPN client, panel password change,
  config backup download, factory reset (double confirmation)
- **Network & System** — mobile data on/off, reboot, connected devices
- **Diagnostics** — a copyable/shareable report with IMEI, MAC addresses,
  tokens and session IDs masked, for troubleshooting
- Persian (RTL) and English (LTR) UI, Vazirmatn font, dark glass UI

Every setting change asks for confirmation first and re-reads the value
from the modem after applying.

## Requirements and limits

- Android 8.0 (API 26) or newer
- The phone must be on the modem's own Wi-Fi/LAN, with VPN off; the app
  cannot reach the modem over the internet
- Built and tested against one X28 Pro firmware at admin level; other
  firmware versions may return different fields, and missing values are
  simply not shown
- Firmware upload and config restore stay in the web panel on purpose:
  interrupting them can brick the modem
- If your operator puts you behind CGNAT (common on TD-LTE SIMs), port
  forwarding, DMZ and UPnP alone will not change your NAT type

## Install

Download `X28Pro Panel.apk` from the
[Releases](https://github.com/AbadanVpn/X28Pro-Panel/releases) page and
install it. The APK is signed with the project's release key; the
SHA-256 checksum is published with each release.

> **Play Protect note:** because this app is distributed outside Google
> Play and is still new, Android may show an "App scan recommended"
> prompt. That means Google has not seen the app before, not that it is
> harmful. Both **Scan app** and **Install without scanning** are fine.

## Build

JDK 17 and Android SDK 34:

```bash
./gradlew assembleRelease
```

Release signing reads `../signing/keystore.properties` (not in this
repository). Without it, build the debug variant instead:

```bash
./gradlew assembleDebug
```

Package `com.abadanvpn.x28manager`, minSdk 26, targetSdk 34,
Kotlin + Jetpack Compose Material 3.
