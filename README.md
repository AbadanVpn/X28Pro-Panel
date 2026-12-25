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

| Login | Dashboard | APN | Band lock | Firewall |
|---|---|---|---|---|
| <img src="docs/screenshots/en-login.jpg" width="170"> | <img src="docs/screenshots/en-dashboard.jpg" width="170"> | <img src="docs/screenshots/en-apn.jpg" width="170"> | <img src="docs/screenshots/en-advanced.jpg" width="170"> | <img src="docs/screenshots/en-firewall.jpg" width="170"> |

## Features

The menu follows the modem panel's own order — Dashboard, System Status,
Internet, Wi-Fi, Device, USSD, SMS, Phonebook, Firewall, Parental
Control, Management — in a hamburger drawer, in Persian (RTL) and
English (LTR). Essentially every panel section is included:

- **Dashboard & System Status** — live signal ring, RSRP/RSSI/RSRQ/SINR,
  PCI/frequency, operator, SIM, uptime, firmware, connected devices,
  neighbor cells, calibration and diagnostics (masked report)
- **Internet** — network mode (3G/4G/5G, TDD/FDD, Auto), roaming/flight/CA,
  APN list and settings, SIM PIN/PUK, SIM switch, eSIM, traffic limit and
  usage, PLMN scan/select, mobile data on/off
- **Wi-Fi** — 2.4/5 GHz primary and extra SSIDs (the security type is
  selectable on the extra SSIDs; the main SSID's security type is shown
  but not changeable and its current value is resent unchanged),
  advanced radio settings, power control, WPS, MAC blacklist/whitelist,
  scannable Wi-Fi QR code image, NFC
- **Device** — DHCP and IP reservation, VLAN, static routing,
  temperature, auto sleep, VPN and tunnels (L2TP/PPTP, GRE, L2TPv3,
  VXLAN, 5G slice), voice, TR-069/TR-369, portal, SNMP, IP passthrough,
  multi-WAN, DDNS, band lock, PCI lock, SIM unlock, MESH, antenna status (read-only),
  DM/MQTT platform, SIP ALG, ARP aging, WAN link detection,
  5G signal thresholds
- **USSD, SMS, Phonebook** — USSD with replies, SMS inbox/outbox/send,
  phonebook entries
- **Firewall** — switch and level, DMZ, UPnP, port forwarding, IP/port,
  URL and MAC filters, IP-MAC binding, DDoS, speed limit, game
  acceleration, remote web access, ACL, static ARP, default policies
- **Parental Control** — master switch, time limits, blocked sites,
  per-device speed limits
- **Management** — username and password, config backup, system
  switches (ADB/SSH/telnet/logs/lights), time and DST, scheduled
  reboot, Wi-Fi on/off schedule, logs, FOTA/auto-upgrade, AT commands,
  diagnosis tools,
  self-check, SFP/IPA mode, factory reset, reboot

Every setting change asks for confirmation first. After applying, the
app re-reads the value from the modem where the connection stays up;
changes that reboot the modem or drop the connection (such as
network-mode or MESH changes) can only be verified once it is back,
with the read-again button. Dangerous sections show explicit warnings.

## Requirements and limits

- Android 8.0 (API 26) or newer
- The phone must be on the modem's own Wi-Fi/LAN, with VPN off; the app
  cannot reach the modem over the internet
- Built and tested against one X28 Pro firmware at admin level; other
  firmware versions may return different fields, and missing values are
  simply not shown
- Firmware upload and config restore stay in the web panel on purpose:
  interrupting them can brick the modem
- Access control: only the first IP of each row is editable in the app;
  the other stored IPs are preserved unchanged
- New ACL rules are created as accept; there is no accept/reject choice
  in the app, and existing rules keep their current state
- Diagnosis results (ping/tracepath), the traffic-capture file and log
  export are viewed/downloaded in the web panel; the app starts and
  stops the tools and can view/clear the system log and change its
  settings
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
