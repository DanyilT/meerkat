# Meerkat Toolbox

[![GitHub release](https://img.shields.io/github/v/release/danyilt/meerkat?include_prereleases)](https://github.com/DanyilT/meerkat/releases)
[![Android](https://img.shields.io/badge/Android-%233DDC84.svg?logo=android&logoColor=white)](https://play.google.com/store/apps/details?id=com.danyt.meerkat)

An open-source Android toolkit for looking at networks and radios: find devices on your network, check
ports, see the Wi-Fi networks, Bluetooth devices, mobile cells, and NFC tags around you, and run everyday
network tools. No root, no account, no ads, and no tracking.

[![Five screens: a dashboard with tiles in three sizes, a network scan in the terminal, the Wi-Fi networks around, a program over SSH, and a LAN scan](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/small/hero.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/hero.webp)

> [!TIP]  
> Status: **beta**. Android 7.0 or newer.

## What it does

- **LAN scanner.** Finds the devices on your network by ping, TCP, and UDP, with names from DNS, mDNS, and NetBIOS. Quick, Full, and Custom profiles. Each device has its own page with a port scan, and with Wake-on-LAN when its MAC address is known.
- **Port scanner.** TCP or UDP, on common ports, 1 to 1024, or your own list, with service names.
- **Nearby.**
  - Wi-Fi: networks in range, a channel chart, filters, and access point details.
  - Bluetooth: classic and Low Energy devices.
  - Cellular: the cells your phone sees, on both SIMs.
  - NFC: what a tag is and what it does. Reading a bank card's number is off by default and never stored.
- **Hotspot.** Your hotspot's status, a local-only hotspot with a QR code to join it, and a scan of the
  devices connected to it.
- **SSH.** Log in to servers with a password or a key, in a full terminal. Sessions go on in the background, even
  several at once.
  - Makes Ed25519 and RSA keys, and imports yours from OpenSSH, PEM, and PuTTY files.
  - Shows every new server's fingerprint, and warns when it changes.
  - Passwords and private keys are encrypted, and only your fingerprint, face, or screen lock opens them.
- **Terminal.** All tools as commands: `scan`, `ping`, `dig`, `whois`, `nc`, `wifi`, `ssh`, `report`, `settings`, and more, with the options you know from elsewhere. Everything else goes to the shell that comes with Android.
  - Suggestions above the keyboard, Tab, a history to search with Ctrl+R, pipes, and files.
  - Save what you type often and put it on a key of its own, for SSH and Telnet too.
  - Rather type than tap? The app can open with the terminal instead of the dashboard.
- **Tools.**
  - Device info: a phone you can look inside, layer by layer.
  - Speed test: over the internet, or between two phones on the same Wi-Fi.
  - Network checks: ping, traceroute, DNS lookup, whois, and Wake-on-LAN.
  - Telnet: a full terminal, with colors, scrolling, and the keys phone keyboards lack.
  - Netcat: raw TCP and UDP, as text or hex. Connect to a port, or wait for others on one.
- **Links between them.** An open port opens in SSH, Telnet, Netcat, or the browser, whichever fits. A host found on the way goes to a port scan, ping, traceroute, DNS lookup, or Whois. The fields are filled in, and nothing starts by itself.
- **Reports.** Save any result, encrypted, inside the app. Export it as text, CSV, or JSON, or import a JSON report back.
- A dashboard you can arrange, light and dark themes, and an accent color of your choice.

Some things need a rooted phone, so they are not here: SYN scans, reading the ARP table (MAC addresses of every device), controlling hotspot clients, and Wi-Fi monitor mode.

## Screenshots

Each picture leads to a large one that you can zoom into. The names, addresses, and values in them are invented.

| Terminal | Dashboard, reports, settings | LAN and port scanner, hotspot |
|---|---|---|
| [![The terminal: a network scan, DNS and Whois, Wi-Fi networks, saved commands, ping and traceroute, pipes, a QR code, and F keys](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/small/terminal.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/terminal.webp) | [![Dashboard, reports, and settings](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/small/dashboard.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/dashboard.webp) | [![LAN scanner, port scanner, and hotspot](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/small/scanners.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/scanners.webp) |

| Nearby | Tools | SSH, Telnet, Netcat |
|---|---|---|
| [![Wi-Fi networks, Bluetooth devices, mobile cells, and NFC tags](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/small/nearby.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/nearby.webp) | [![Device info, speed test, ping, traceroute, DNS lookup, whois, and Wake-on-LAN](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/small/tools.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/tools.webp) | [![SSH, Telnet, and Netcat](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/small/terminals.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/terminals.webp) |

| Light and dark | Held sideways | On six devices |
|---|---|---|
| [![Charts, tiles, and other parts of the app, light and dark side by side](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/small/elements.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.1/overview/elements.webp) | [![Screens held sideways, light and dark](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/small/sideways.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/sideways.webp) | [![The main screens on four phones, a foldable, and a tablet](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/small/phones-light.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/phones-light.webp) |

[![The app on four phones, a foldable, and a tablet](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/small/devices.webp)](https://raw.githubusercontent.com/DanyilT/meerkat/screenshots/v0.1.2/overview/devices.webp)

> [!NOTE]  
> Every screen, also of earlier versions, is on the [`screenshots`](https://github.com/DanyilT/meerkat/tree/screenshots) branch. To clone the repository without them, use `git clone --single-branch`.

## Privacy

- No analytics, no crash reporting, no ads, no account.
- The app goes on the network only when you start a scan or a tool. It contacts outside services only for these, and only when you start them:
  - Speed test over the internet: Cloudflare's speed test servers, after you agree to it on screen.
  - Whois: whois.iana.org, the registry it points to, and for some domains the registrar's server.
  - Maker list: a one-off download of the IEEE MAC address registry, when you ask for it in the settings or the terminal.
  - DNS lookup: the DNS server you choose.
  - SSH: the server you enter, encrypted all the way.
  - Telnet and Netcat: the host you enter. Neither is encrypted.
  - Terminal: the same as the tools its commands belong to. Android's own commands go where you send them.
- Saved reports and SSH servers are encrypted (AES-256-GCM) with a key kept in the Android Keystore. Passwords and private keys have a second one, which Android only lets the app use after you have confirmed that it is you. The commands you save and the lines you enter in the terminal are encrypted like the reports, and remembering those lines can be turned off. Nothing is backed up to the cloud. Exported files are plain files, so they are not encrypted.

**Privacy policy:** [privacy.html](https://danyilt.github.io/meerkat/privacy.html)  
**Terms of use:** [terms.html](https://danyilt.github.io/meerkat/terms.html)

## Permissions

| Permission | Why | Asked |
|---|---|---|
| Internet, network state | Scans and tools | At install |
| Local network (Android 17+) | Scanning devices on your network | Before the first local scan |
| Nearby Wi-Fi devices (Android 13+) | Wi-Fi networks, local-only hotspot | When you first look for networks, or start the hotspot |
| Nearby devices, Bluetooth scan (Android 12+) | Bluetooth devices | When you first look for devices |
| Location | Mobile cells; Wi-Fi scans; Bluetooth on Android 11 and older | When you first start one of these |
| NFC | Reading tags | At install |
| Notifications (Android 13+), foreground service | SSH sessions that go on in the background | With your first SSH session |
| Biometrics | Your fingerprint or face before a saved SSH password or key is used | At install |

The commands in the terminal ask for the same ones as the tools. Wi-Fi and Bluetooth are asked for with "never for location": the app never works out where you are.

## Install

- Get on [Google Play](https://play.google.com/store/apps/details?id=com.danyt.meerkat).
- Download the APK from [Releases](https://github.com/DanyilT/meerkat/releases). The Play and GitHub builds may be signed with different keys; if so, uninstall one before installing the other.

## Build

Needs Android Studio (its bundled JDK is enough) or JDK 17 or newer with the Android SDK.

```sh
./gradlew assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew assemblePreview   # app/build/outputs/apk/preview/app-preview.apk
./gradlew test              # unit tests
```

The two share an app ID of their own: either one installs next to the released app, as "Meerkat Debug", and replaces the other. Debug builds are several times slower than released ones. The preview build is as fast as a release and needs no key, so take that one to see how the app feels.

Release builds are shrunk with R8 and signed with the key named in `keystore.properties`, which is never committed. Copy `keystore.properties.example`, fill it in, then run `./gradlew assembleRelease` (APK) or `./gradlew bundleRelease` (Play bundle). Without that file, release builds come out unsigned.

Kotlin and Jetpack Compose. Apart from AndroidX and Kotlin's own libraries there are three: Haze (blur), and for SSH JSch with Bouncy Castle. There is no dependency injection framework and no other networking library: DNS, whois, ping, telnet, the terminal with its command line, and the scan engine are written here.

Some unit tests start the computer's own OpenSSH server on 127.0.0.1 for a moment, with keys made for the test. Without one they are skipped.

## License

Copyright [Danyil Tymchuk](https://github.com/DanyilT). Licensed under the GNU General Public License, version 3 or later (GPL-3.0-or-later). See [LICENSE](LICENSE).
