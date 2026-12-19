# EarPilot

Android diagnostic and control application for reverse-engineered Realme headset transports.

EarPilot was previously called RLME Connect. The package name is now `com.n4r.earpilot` (it was `dev.rlme.connect`), so it installs as a separate app and does not update an RLME Connect installation in place. Use the settings export in the old app and the import in the new one to move your data; settings backups made by RLME Connect still import.

EarPilot is not affiliated with Realme. The headset protocols were reverse-engineered from the original application.

## What it does

- **Battery and noise control:** left, case and right battery; Noise cancellation, Off and Transparency with strength and wind protection.
- **Sound:** stock and custom EQ, Dynamic Bass, Spatial Audio, touch controls and dual connection.
- **Scenarios:** change the earbuds and the phone automatically by Wi-Fi, place, car Bluetooth, time, calls and more.
- **Find earbuds and find my phone**, earbud fit test and personalized ANC.
- **Personal Hearing:** the hearing test, saved profiles and a before/after comparison.
- **Diagnostics:** headphone check, audio and microphone tests, a raw protocol log.
- **Always at hand:** notification, home-screen widget and Quick Settings tiles; reconnects on its own.

<table>
  <tr>
    <td><img src="docs/images/main_top.png" width="200" alt="Main screen: battery and noise control"></td>
    <td><img src="docs/images/main_sound.png" width="200" alt="Main screen: sound settings and tools"></td>
    <td><img src="docs/images/scenarios.png" width="200" alt="Scenarios list"></td>
    <td><img src="docs/images/scenario_editor.png" width="200" alt="Scenario editor: choosing a condition"></td>
  </tr>
  <tr>
    <td align="center">Battery and noise control</td>
    <td align="center">Sound and tools</td>
    <td align="center">Scenarios</td>
    <td align="center">Scenario conditions</td>
  </tr>
</table>

Supported transports: Standard SPP (TL/OPPOv1 and WM/SimpleSpp headsets), Airoha SPP (LD/RACE) and a BLE explorer. Commands, framing and payloads are documented in [`docs/PROTOCOL.md`](docs/PROTOCOL.md).

## Contents

- [Main screen and navigation](#main-screen-and-navigation)
- [Headset features](#headset-features)
- [Scenarios](#scenarios)
- [Background service, notification, widget and tile](#background-service-notification-widget-and-tile)
- [Connection and recovery](#connection-and-recovery)
- [Device artwork](#device-artwork)
- [Protocol reference](#protocol-reference)
- [Permissions](#permissions)
- [Known limitations](#known-limitations)
- [Safety boundary](#safety-boundary)
- [Code structure](#code-structure)
- [Build](#build)
- [License](#license)

## Main screen and navigation

The app opens on a single-headset screen inspired by the Pixel Buds settings hierarchy:

- the headset name in the top bar, which opens a switcher between saved headsets;
- a centered device header;
- three circular battery indicators in Left / Case / Right order;
- an ANC / Off / Transparency selector (icon-only buttons, labels below). While noise cancellation is on, its four strength choices and the wind-protection switch appear right below it;
- sound controls, shown only when the headset reports them: sound profile and touch-and-hold cycle open bottom sheets, Dynamic Bass, Spatial Audio and custom EQ are inline;
- a **Scenarios** section (see [Scenarios](#scenarios)).

Touch controls, Connections and Device features are separate pages. There is no bottom navigation: bonded devices and Settings are TopAppBar actions, and Airoha SPP, BLE Explorer, the diagnostic log and About live under Settings.

System Back and the TopAppBar back button return from any detail page to the main screen. On the main screen the first Back press shows a snackbar, and a second press within 3.5 seconds exits.

The interface has Russian defaults and English resources. The About screen shows a copyable report for bug reports.

## Headset features

### Device card

The detailed device card combines the remembered model and MAC address, transport and protocol state, the Android audio route and its reported sample rates, component battery/wear state, firmware versions and capability-map availability. Android does not expose the active A2DP codec through the public API, so the app does not invent a codec label.

Left/right/case use time is read from the headset memory. The first-connection date shown next to it is local EarPilot history, not Realme cloud activation data.

### Find earbuds

- **Left** and **Right** play a moderate stereo-channel signal through one persistent streaming `AudioTrack` bound to the connected Bluetooth A2DP/LE Audio output. The player requests transient audio focus and checks that media volume is not zero, so short tones are not swallowed by A2DP startup latency.
- **Both** uses the headset's own built-in search signal.
- Every action needs a loudness warning confirmation and stops automatically after 30 seconds.

### Find my phone

A request from the headset starts a looping alarm on the phone and a second request stops it. Disconnect and Bluetooth-off also stop it, and a three-minute limit ends an abandoned alert. The feature is turned on and off with a regular feature switch.

### Sound and EQ

- Custom EQ: up to three headset-stored profiles with six bands, signed `-6..+6` gain and exact read-back after add, modify, select or delete.
- Realme Buds Air 5 Pro stock profiles: Nature Balance, Bass Boost, Clear Vocals and Clear Bass.
- Dynamic Bass with the headset-reported signed range (Air 5 Pro: `-5..+5`) and exact read-back.
- Spatial Audio Fixed and Head tracking modes when their capability is reported. The protocol has no read command for the mode, so the UI marks it as session-only.

### Personalized ANC and earbud fit test

Personalized ANC queries, starts, applies and cancels the headset-native calibration and turns its asynchronous result codes into user-facing guidance.

The fit test follows the original application exactly and shows separate left/right results. It appears only when the headset reports support for it and stops on screen exit or after 30 seconds.

### Personal Hearing

- The original twelve-step left/right hearing procedure produces a six-frequency profile per headset, applied only after explicit confirmation.
- Up to ten named results are kept per headset. A completed profile can be selected and written back with the original filter/apply sequence, renamed locally or removed from local history. The original app's "rename" dialog renames hearing results, not the Bluetooth device, so EarPilot does not offer a Bluetooth rename.
- The result screen shows a six-axis left/right correction map and a low/mid/high correction report. It is a relative profile view, not a clinical audiogram; all wording is explicitly non-medical.
- **A/B audition:** *Regular sound* and *Personalized* play the same signal without and with the measured profile. Switching never overwrites the saved profile, and leaving the screen or pressing Stop ends the audition. The comparison signal is a moderate, locally generated broadband sound streamed in small PCM blocks (some MIUI/A2DP drivers reject large `MODE_STATIC` buffers). The copyrighted audio asset of the original application is not copied. Audition needs a complete profile, at least one worn earbud, the TL capability and a connected headset.

### Diagnostics

- **Headphone check:** the original SDK's diagnostic actions: TWS pairing, six touch gestures, four wear-sensor states, case communication, left/right RSSI and charge/discharge. Speaker and microphone checks are user-confirmed Android audio tests, as in the original wizard.
- **Audio diagnostics** are local Android tests that never write headset settings: left, right and stereo tones, a live microphone RMS meter, an approximate acoustic latency measurement (includes Bluetooth playback and phone capture delay; not a laboratory figure) and audio-route inspection.
- **Diagnostic log** with connection messages and raw RX/TX HEX, exportable through the system document picker. Feature IDs, raw touch tuples, command IDs and numeric protocol values appear only here, never as settings.

## Scenarios

Scenarios change the earbuds and the phone on their own when a condition starts to hold. They run inside the companion service, so they work with the app closed.

**Conditions**

- connected to / left Wi-Fi networks (recent and nearby networks are offered);
- entered / left an area picked on an OpenStreetMap map;
- a Bluetooth device such as a car or speaker connected / disconnected;
- the earbuds connected, put in or taken out;
- the lower earbud battery dropped below a level;
- a phone or messenger call started / ended;
- Do Not Disturb turned on / off;
- a set time on chosen days.

Extra "and" conditions and a time window must hold together with the main one. An optional delay ignores short drops, for example a brief Wi-Fi loss.

**Actions:** noise mode and strength, game mode, sound profile, Spatial Audio, Dynamic Bass, dual connection, wear detection, media volume, the phone's Do Not Disturb and resuming playback. A scenario can put back what it changed when its condition ends, unless something else changed it in the meantime.

**Control**

- The list order is the priority: drag to reorder, the higher scenario wins.
- A master switch and a Quick Settings tile pause all scenarios.
- The main screen shows each scenario with its own switch; tapping one opens the editor.
- A run log shows what ran and why something did not.
- Scenarios are included in the settings backup.

Wi-Fi and area conditions need location permission (background location for areas while the app is closed); the phone's Do Not Disturb action needs notification-policy access. Map tiles come from OpenStreetMap and are cached privately.

## Background service, notification, widget and tile

After a successful connection, a `connectedDevice` foreground service keeps the same repository-owned Standard SPP session alive when the activity leaves the foreground. It never creates a second Bluetooth socket and refreshes only battery state every 15 minutes.

- **Notification:** a low-priority ongoing notification exists only while the headset is fully connected; disconnect, reconnect, Bluetooth-off and error states remove it and stop the service. Collapsed, it shows the model and a `Left / Case / Right` battery line; expanded, circular battery indicators. It has no connection text and no ANC controls. Android 13+ notification permission is requested once after the first successful connection.
- **Home-screen widget:** a compact 4×2 copy of the main screen with the model, three small battery indicators and the ANC / Off / Transparency selector. On Android 12+ it declares a 4×2 target cell size.
- **Quick Settings tiles:** one cycles Noise cancellation, Transparency and Off through the existing session (Off is an inactive tile, a disconnected headset is unavailable; it opens the app when Bluetooth permission is missing). A second tile pauses and resumes scenarios.

A case battery of exactly `0%` means "case not available" and the case is hidden instead of shown as empty. The widget and tiles stay safe when permission, Bluetooth, the remembered device or the SPP endpoint is unavailable. If the user enabled the companion service, it is restored after `BOOT_COMPLETED` and app updates.

## Connection and recovery

Standard SPP is the startup transport. With Bluetooth permission, the app reconnects the last headset automatically. Only read-only synchronization runs at startup; an unknown headset receives nothing until it identifies itself or the user confirms a single read-only probe (see [protocol detection](docs/PROTOCOL.md#protocol-detection-at-startup)). No setting write is sent during startup.

Unexpected RFCOMM EOF/`IOException` and GATT disconnects start a bounded reconnect sequence (2, 5, 10, 20 and 30 seconds). A hung `BluetoothSocket.connect()` is aborted by closing the socket on timeout or cancellation. The repository listens for `BluetoothAdapter.ACTION_STATE_CHANGED`: while the adapter is off, it shows a dedicated Bluetooth-off state, closes the transport, pauses reconnect without using up attempts and blocks socket creation, then resumes immediately after `STATE_ON`. Manual disconnect never reconnects. When recovery is exhausted, the UI keeps a manual retry action.

Failures are classified by type (`FailureKind`), so UI messages do not depend on exception text and a plain I/O error is not reported as a lost headset. Reconnect decisions live in `ReconnectPolicy` and are covered by tests.

The app remembers the headset, raw-log visibility and the auto-reconnect preference. Settings, hearing profiles and scenarios can be exported to and restored from a user-chosen backup file.

## Device artwork

Downloading artwork is off until you choose it: first-run setup goes welcome, Bluetooth access, choosing your headset, then a *Headset images* screen (**Download images** or **Not now**) that shows the download progress and then the earbuds with their case, and finally the last settings. The same switch lives in Settings. Only the model name is sent to a Realme server. Artwork comes from the same read-only Realme configuration the original Chinese application uses ([details](docs/PROTOCOL.md#device-artwork-rus)). The app accepts images only from Realme HTTPS CDN hosts and caches the left, right, case and complete-device images for seven days. Downloads are size- and dimension-limited, the cache is capped at 24 MB, and a failed server never blocks Bluetooth control. No manufacturer images are bundled with the app: with downloads turned off, or before the first download, generic icons are shown.

## Protocol reference

Typed headset controls appear only after the headset identifies its protocol, and cards the headset does not report are hidden. A manual **Read all supported settings** action refreshes everything. Writes are read back wherever the headset can report the value.

Command IDs, framing, payloads and per-model quirks are in [`docs/PROTOCOL.md`](docs/PROTOCOL.md).

## Permissions

Each permission is asked for only when the feature that needs it is used.

| Permission | Why |
|---|---|
| Nearby devices (`BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`) | Connect to the headset and find it. Scanning is declared `neverForLocation`. On Android 11 and older the legacy `BLUETOOTH`/`BLUETOOTH_ADMIN` are used instead. |
| Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`) | Bluetooth scanning on Android 11 and older; Wi-Fi network names and map areas in scenarios. Android hides Wi-Fi names without it. |
| Background location (`ACCESS_BACKGROUND_LOCATION`) | Only for Wi-Fi and area scenarios while the app is closed (Android 10+). Android requires choosing "Allow all the time" in system settings. These scenarios also need system location turned on. |
| Notifications (`POST_NOTIFICATIONS`) | The battery notification and scenario notifications on Android 13+. |
| Microphone (`RECORD_AUDIO`) | Only the microphone meter and latency test in audio diagnostics. Nothing is recorded or saved. |
| Do Not Disturb access (`ACCESS_NOTIFICATION_POLICY`) | Only for the scenario action that turns the phone's Do Not Disturb on or off. Granted in system settings. |
| Internet (`INTERNET`) | Headset artwork from Realme CDN (only if you allow it) and OpenStreetMap map tiles. Bluetooth control never needs it. |
| Foreground service, companion device, boot (`FOREGROUND_SERVICE*`, `REQUEST_COMPANION_*`, `RECEIVE_BOOT_COMPLETED`) | Keep the headset connection and scenarios running in the background and restore them after a reboot, if enabled. |
| Audio and network state (`MODIFY_AUDIO_SETTINGS`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`) | Route test sounds to the Bluetooth output, change media volume in scenarios, read the current Wi-Fi. Granted automatically. |

## Known limitations

- Firmware updates (OTA) and firmware commands are not supported and will not be added.
- The active Bluetooth codec is not shown: Android does not expose it through the public API.
- The headset cannot report the Spatial Audio mode, so the app shows it only for the current session.
- The headset's Bluetooth name cannot be changed; the original app's "rename" only renames hearing results.
- Some controls exist only on some models. Cards for features the headset does not report are hidden, and the stock sound profiles are specific to Realme Buds Air 5 Pro.
- An unknown headset gets no commands until it identifies itself or the user confirms a read-only probe.
- Personal Hearing is a sound-profile tool, not a medical hearing test. The latency measurement is approximate and includes Bluetooth and microphone delay.
- Wi-Fi and area scenarios depend on Android location access and may react with a delay when the phone is idle.
- On Xiaomi/MIUI devices instrumented tests need a workaround (see [Build](#build)).

## Safety boundary

- There is no raw packet sender in the UI.
- No arbitrary data is sent automatically after connecting.
- Settings change only through an explicit user action (app, widget or Quick Settings tile) or a scenario the user created and enabled. Both use the same fixed typed payloads.
- ANC, the Both-earbuds hardware search, EQ, touch-control, personalization and feature-switch changes made in the app use fixed typed payloads; feature switches need a confirmation dialog and are read back after every write.
- Every Find-earbuds action needs a loudness warning confirmation; local per-side search and the hardware Both search stop after 30 seconds.
- Personal Hearing calibration is a confirmation-gated twelve-step wizard that can be cancelled at any point; a profile is saved only after the headset accepts the final filter/apply sequence.
- Audio channel, microphone and latency diagnostics use Android audio APIs and do not send headset settings.
- Dynamic Bass writes keep the headset-reported range/type and need an exact read-back.
- Spatial Audio writes are typed and confirmation-gated; the UI does not claim persistent read-back.
- BLE CCCD writes happen only after an explicit notification action.
- Firmware commands and OTA are not implemented.

## Code structure

All Android code is in `app/src/main/java/com/n4r/earpilot/`. Data flows from the transport up to the UI:

```text
transport  →  protocol  →  repository  →  viewmodel  →  ui
(sockets)     (codecs)     (session,      (UI state,     (Compose
                            commands)      actions)       screens)
                               ↑
                 companion, scenario (background service, automations)
```

| Package | Contents |
|---|---|
| `transport` | `HeadsetTransport` and its implementations: Standard SPP, Airoha SPP, BLE explorer; Fast Pair scanning. |
| `protocol` | Pure codecs and models: OPPOv1 framing, TL packets and state, WM/SimpleSpp, Airoha RACE, EQ, touch controls, hearing calibration. No Android dependencies, covered by JVM tests. |
| `repository` | `DiagnosticRepository` owns the single headset session: connect and reconnect (`ReconnectPolicy`), command dispatch, TL queries and writes with read-back, hearing calibration, preferences. |
| `viewmodel` | `MainViewModel`: turns repository state into UI state and user actions into commands. |
| `ui` | Jetpack Compose screens and components; `RlmeApp.kt` holds navigation. |
| `companion` | Foreground service, notification, widget, Quick Settings tiles, boot receiver; runs scenario actions. |
| `scenario` | Scenario models and evaluation, storage, phone and Bluetooth sensors, Wi-Fi lists, run log. |
| `diagnostics` | Local Android audio: test tones, microphone meter, hearing audition player, phone finder alarm. |
| `artwork` | Realme RUS client, artwork cache and download preferences. |
| `backup` | Settings backup export and import. |
| `util` | Shared helpers: typed failures (`AppFailure`), abortable calls, logging. |

Unit tests are in `app/src/test`, Compose instrumented tests in `app/src/androidTest`.

## Build

Open with Android Studio using JDK 21 and Android SDK 36, or run:

```powershell
.\gradlew.bat jacocoDebugUnitTestReport lintDebug assembleDebug bundleRelease
```

The coverage task runs the debug JVM tests and writes XML plus a browsable HTML report to `app/build/reports/jacoco/jacocoDebugUnitTestReport/`. Generated Android, Hilt and Compose classes are excluded.

If the checkout path contains Cyrillic characters, the helper creates a temporary drive mapping and removes it after the build:

```powershell
.\tools\build.ps1
```

For the locally update-compatible, non-debuggable daily-use build:

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDaily
```

`daily` is the locally installable, non-minified build. It uses the Android debug signing identity so it can update previous local installations; it is not a separate app feature or update channel. `release` is minified with R8 and is never signed with that key. A signed distribution build requires all four protected environment variables: `RLME_KEYSTORE_PATH`, `RLME_KEYSTORE_PASSWORD`, `RLME_KEY_ALIAS`, and `RLME_KEY_PASSWORD`.

Pull requests and pushes run unit tests with an uploaded JaCoCo coverage report, zero-issue lint, debug/release assembly, AAB creation and Compose tests on an API 35 emulator in GitHub Actions. A manual signed-bundle workflow expects the keystore as the `RLME_KEYSTORE_BASE64` secret plus the three password/alias secrets and publishes the resulting AAB as a short-lived workflow artifact. Instrumented Compose tests cover onboarding, explicit permission actions and support screens; locally they can be run with `.\gradlew.bat connectedDebugAndroidTest`.

Xiaomi/MIUI devices may block the Compose test host activity even though the instrumentation runner starts correctly. See [`docs/ADB_DEVICE_TESTING.md`](docs/ADB_DEVICE_TESTING.md) for the verified temporary AppOps workaround, developer-options checks and mandatory cleanup.

The project has `minSdk 26`, `targetSdk 36`, Jetpack Compose Material 3, Hilt, Coroutines/Flow, osmdroid and Timber.

## License

Copyright (C) 2026 N4R

EarPilot is free software, released under the [GNU General Public License v3.0](LICENSE) (GPL-3.0-only). You may use, study, modify and redistribute it, provided that derived works are distributed under the same license with their source code.

The libraries it builds on (AndroidX and Jetpack Compose, Material 3, Dagger Hilt, kotlinx.coroutines, Timber, osmdroid) are licensed under Apache License 2.0, which is compatible with GPL-3.0. The full list is available in the app under Settings > About > Open source licenses. Map tiles from OpenStreetMap are (c) OpenStreetMap contributors and available under the ODbL.

EarPilot is not affiliated with Realme. Realme and OPPO names and logos belong to their owners.
