# X28Pro Panel — Android app for the ZLT X28 Pro

Current version: 0.8.2.
Persian README: [README-fa.md](README-fa.md)

An Android app for managing a ZLT X28 Pro modem on the home
network. It covers most of the modem's web panel: dashboard,
internet and APN, Wi-Fi (including a scannable QR code), devices,
USSD, SMS, phonebook, firewall, parental controls and management.
Persian/English UI with the Vazirmatn font. Some actions are
deliberately web-panel only (below), and some advanced sections
are not tested on every firmware.

## Screenshots

| Login | Dashboard | APN | Band lock | Firewall |
|---|---|---|---|---|
| <img src="docs/screenshots/en-login.jpg" width="170"> | <img src="docs/screenshots/en-dashboard.jpg" width="170"> | <img src="docs/screenshots/en-apn.jpg" width="170"> | <img src="docs/screenshots/en-advanced.jpg" width="170"> | <img src="docs/screenshots/en-firewall.jpg" width="170"> |

- Login works exactly like the panel itself: a one-time challenge
  plus a SHA-256 hash of the password; the raw password is never
  sent. Optional password storage on the phone uses the Android
  Keystore.
- The phone must be on the modem's own Wi-Fi with any VPN off.
- On the tested firmware the modem's own web panel has no config
  backup/restore section either — only log export (Export
  Log/COMMLOG). So config backup/restore exists neither in this
  app nor in this modem's web panel. Firmware file upload is not
  in the app and is done from the web panel only; the log file
  also downloads from the web panel.
- Online update and FOTA are in the app, with a warning: a
  firmware update may remove the modem's unlock. Do not touch
  them unless completely sure, and keep auto-update off.
- AT commands are in the app, with a warning: a wrong command can
  break the connection or the modem's settings. Only send a
  command whose effect you know exactly.
- SIM unlock (NCK) is in the app, with a warning: if the modem is
  already unlocked, do not touch it. A wrong code can lose the
  unlock or permanently lock the modem, and attempts are limited.
- Network diagnostics (ping/traceroute/packet capture) can only be
  started and stopped in the app; results and capture downloads,
  like log export, are in the web panel. There is no diagnostic
  file download inside the app.
- Some advanced payloads come from the panel API map and are not
  tested on every firmware; take care with the first save there.
- The panel's industrial sections (DIDO, serial, Modbus,
  industrial traffic statistics) and a few hidden firmware pages
  (separate advanced SIP, SMS status report) are not in the app;
  on the tested firmware they do not appear in the panel menu
  either.

## Building
JDK 17 and Android SDK 34 are required (`sdk.dir` in
`local.properties` or the `ANDROID_HOME` variable). On networks
where IPv6 does not work properly,
`GRADLE_OPTS=-Djava.net.preferIPv4Stack=true` is needed; the same
option is in `org.gradle.jvmargs` in `gradle.properties` so the
Gradle daemon starts with the same setting.

Tests: `./gradlew testDebugUnitTest`
Signed release build: `./gradlew assembleRelease` (the signing
key lives outside the repo in `../signing/` and the build stops
without it; without the key only debug/test builds are possible).
Details: `com.abadanvpn.x28manager`, minSdk 26, targetSdk 34,
Kotlin + Jetpack Compose Material3.

Published releases:
https://github.com/AbadanVpn/X28Pro-Panel/releases
