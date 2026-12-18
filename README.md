# Block Height (Android + Wear OS)

Shows the current Bitcoin block height from **your own** Electrum server (electrs, Fulcrum,
Electrum Personal Server), with live updates and built-in Tor for .onion nodes.
It can also put the height on your watch face.

No accounts and no third-party APIs. The phone talks only to your node. The watch talks only to your phone.

## What's here

| Folder | What |
|---|---|
| `project/` | Phone app. Electrum client, embedded Tor, status-bar and lock-screen height, home-screen widgets, and a Bluetooth relay for the watch. Built **without Gradle**: `zsh project/build.sh` |
| `wear/` | Wear OS app. A **complication** (block height plus time since that block) for any watch face, and a small screen with a Refresh button. Gradle project. |
| `face/` | **Block Face**: a Watch Face Format face (time, date, block height, steps). Resources only, no code. `zsh face/build.sh` |
| `test/` | Desktop test harness for the Electrum client |
| `fetch.sh` | Downloads the JDK, SDK and libraries into `tools/`, which isn't committed |

## How the watch gets the height

```
your node ──Tor──▶ phone app ──Bluetooth (paired devices only)──▶ watch complication ──▶ watch face
```

The phone answers on a **secure RFCOMM** socket (`WatchRelay.java`), so only devices already
paired with the phone can connect. Nothing is advertised or broadcast. The watch app has
**no internet permission**. It checks with the phone about every 5 minutes.

## Install

**Phone:** build with `zsh project/build.sh` (the first run creates a signing key next to the
project; **back it up**, because Android only installs updates signed with the same key). Copy the APK
to the phone, open it in Files, and allow *Nearby devices* when asked. That's the Bluetooth
permission the watch relay needs.

**Watch:** build `wear/` with Gradle (AGP 8.2, JDK 17), then
`adb install app-release.apk`, open it once and allow Bluetooth. Add the
*Bitcoin block height* complication to a watch face, or install Block Face.

## Connecting to your node
Settings → host = your `xxxxx.onion`, port 50001, SSL off (typical for onion Electrum).
On Umbrel/Start9 the onion address is shown in the Electrs/Fulcrum app page.
`.onion` hosts always go through the built-in Tor. Self-signed SSL certificates are
trusted on first use and pinned (SHA-256 shown in Settings).

## Notes
- Tor: Guardian Project tor-android 0.4.9.13 (embedded tor daemon, own SOCKS port;
  does not need Orbot). First bootstrap takes ~10–60 s.
- tor-android 0.4.9.x ships Java 24 bytecode, so the build compiles against a stub
  (`project/compile-stubs`) and dexes the real class with D8 8.13 (`tools/libs/r8.jar`).
- The signing key (`release-key.*`) is deliberately **not** in this repository.
