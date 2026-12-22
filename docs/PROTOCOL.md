# EarPilot protocol reference

Developer reference for the headset protocols EarPilot speaks. They were reverse-engineered from the original Realme application; this file records what the app sends and why. For user-facing features see the [README](../README.md).

## Transports

| Transport | Endpoint | Protocols |
|---|---|---|
| Standard SPP | RFCOMM UUID `00001101-0000-1000-8000-00805F9B34FB` | WM/SimpleSpp (authenticated), TL inside OPPOv1 frames |
| Airoha SPP | RFCOMM UUID `00000000-0000-0000-0099-AABBCCDDEEFF` | LD/RACE MMI, safe non-OTA subset |
| BLE Explorer | GATT | Service/characteristic discovery, explicit notification subscription |

Every implementation uses `HeadsetTransport`. RFCOMM RX is decoded as a byte stream: split reads are buffered, coalesced frames are separated, and OPPOv1 FIRST/MIDDLE/LAST fragments are reassembled.

## Protocol detection at startup

Standard SPP is the startup transport. A protocol family is stored per MAC:

- a known TL or WM device receives only that family's fixed read-only synchronization;
- an unknown device receives nothing until a valid unsolicited packet identifies it, or the user confirms a single read-only TL/WM probe (TL capability query `0x0100`).

No setting write is sent during startup.

## WM / SimpleSpp

WM uses the exact `RMV` framing, CRC16 and a two-way HMAC-SHA256 challenge sequence before any settings read. Typed controls cover battery/status reads, ANC, game mode, touch assignments and the touch-and-hold ANC cycle, each followed by a read-back.

## LD / Airoha (RACE MMI)

Only the whitelisted RACE MMI commands needed for agent/partner battery, agent-side discovery and game mode are implemented. Reset, flash and OTA command IDs are deliberately absent.

## TL

Typed TL controls activate only after a valid TL packet is detected over Standard SPP. Cards the capability bitmap does not report are hidden in the UI.

Requests use per-device UInt8 transfer IDs with response correlation and a four-second timeout.

### Passive state

Unsolicited packets carry left/right/case battery and charging state, in-ear/in-case state, feature-switch state and the current noise mode.

### Queries

| Command | Purpose |
|---|---|
| `0x0100` | Capability bitmap |
| `0x0105` | Component (firmware) versions |
| `0x0106` | Battery refresh |
| `0x0108` | Touch controls |
| `0x010B` | Colour variant of the headset (read-only): response `0x810B` is a status byte and one colour byte, `0` = unknown |
| `0x010C` | Noise-control status and touch-and-hold gesture cycle |
| `0x010D` | Feature switches, with the original app's exact 16-ID list |
| `0x010F` | Current stock EQ (sync packet `0x0504`) |
| `0x0124` | Single-band Dynamic Bass level (bit 38, reply `0x8124`) |
| `0x0128` | Left/right/case use time (read-only) |
| `0x012C` | Multi-band Dynamic Bass levels (bit 54, reply `0x812C`) |
| — | Full dual-connection device list |

Dynamic Bass uses the current headset’s capability bitmap. Bit 54 takes precedence over bit 38.
With neither bit set, the app skips level queries even if the on/off switch (`0x1D`) is present.
A failed read does not trigger a second command.

### Writes

Every write is followed by a read-back.

| Command | Purpose | Notes |
|---|---|---|
| `0x0404` | Noise cancellation / Off / Transparency; Max, Mild, Moderate, Smart strength | The last reported strength is kept when ANC is re-enabled. Air 5 Pro refuses the write with status `14` while the earbuds are in the case. |
| — | Touch-and-hold ANC cycle (four combinations) | Delayed, retried read-back. Air 5 Pro answers with status `1` even when the write is applied, so success is accepted only after an exact `0x010C` read-back. |
| `0x0406` | Stock EQ profile | Air 5 Pro: Nature Balance, Bass Boost, Clear Vocals, Clear Bass. |
| `0x0401` | Touch assignment | Single-tap assignments stay read-only. |
| `0x0403` | Feature switch | Fixed payloads, complete read-back. AI microphone (feature ID 19) is diagnostic-only. |
| — | Custom EQ | Up to three headset-stored profiles, six bands, signed `-6..+6` gain; read-back after add, modify, select, delete. |
| — | Dynamic Bass | Headset-reported signed range and type (Air 5 Pro: `-5..+5`); exact read-back. |
| — | Spatial Audio Fixed / Head tracking | Only when the dedicated capability is reported. ACK only, no read command, so the UI marks the mode as session-only. |
| — | Dual connection: connect, disconnect, forget | Confirmation-gated. |

TL game mode and high-quality audio are plain switches; the protocol has no latency or codec-quality fields.

### Find earbuds (`0x0400`)

The hardware Both search uses `0x0400`. A repeat after Stop sends On directly; Off-to-On is used only to restart a session that is still active. Left/Right search is a local Android audio signal, not a protocol command.

### Find my phone (`0x0502`)

Headset-to-phone request: action `5` starts the phone alarm, action `6` stops it. The feature switch is TL feature ID 38, which the original SDK maps from its public setting type 42.

### Earbud fit test

- capability bit 9;
- notification registration through `0x0200` / `0x0201`;
- typed action `0x0405` (`1` start, `0` stop);
- result: event 4 in `0x0204`, separate left/right results.

### Headphone check (`0x012A`)

Typed diagnostic actions from the original SDK: TWS pairing, six touch gestures, four wear-sensor states, case communication, left/right RSSI and charge/discharge.

### Personal Hearing and personalized ANC

- The twelve-step left/right hearing procedure ends with the original filter/apply sequence; a profile is stored only after the headset accepts it.
- A/B audition uses the original fixed audition action: with an empty transient profile for *Regular sound*, with the twelve measured threshold triplets for *Personalized*. Leaving the screen or Stop sends the stop action. Switching never overwrites the saved profile.
- Personalized ANC calibration is headset-native: query, start, apply, cancel, with asynchronous result codes.

## Device artwork (RUS)

Artwork comes from the same read-only Realme RUS configuration the original application uses. The app requests only `rus_img_<model name>`, decrypts the ECC/AES-GCM response locally and accepts images only from Realme HTTPS CDN hosts.

The server lists the available colour variants (`imgIdentifiers`, keys `img_<colour>_left`, `_right`, `_box`, `_device`). The app picks the colour the headset reports itself: first through `0x010B`, before the first connection from the colour byte of its Fast Pair advertisement (only for paired devices); when that colour is unknown or the server does not have it, it falls back to black (`2`) and then to the first usable variant. The original app uses the same colour ID to build the picture addresses.

## Not implemented

- Raw packet sending from the UI.
- Firmware commands and OTA.
- Reading the active A2DP codec (not exposed by the public Android API).
- Renaming the Bluetooth device: the original app's "rename" dialog renames hearing results only.
