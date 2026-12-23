# Ebb

A TIDAL player for the Light Phone III, forked from [Lobuz](https://github.com/sublunarian/light-lobuz) and built on [Amp](https://github.com/sublunarian/light-amp). Ebb has its own app ID, so you can keep Lobuz installed.

<p align="center">
  <img src="docs/screenshots/ebb-welcome.png" width="24%" alt="Ebb sign-in screen">
  <img src="docs/screenshots/ebb-library.png" width="24%" alt="Library menu">
  <img src="docs/screenshots/ebb-search-result.png" width="24%" alt="Search results for air">
  <img src="docs/screenshots/ebb-playing.png" width="24%" alt="Player with queue and output controls">
</p>

The screenshots show the LightOS emulator with a fictional library and a local test track.

**Experimental build 0.1.1** requires a paid TIDAL subscription. Sign-in, search, playlists and streaming have worked on a physical Light Phone III with 0.1.0. The updated library reader has automated tests for slow, unavailable and incomplete responses.

## Install on your phone

1. Enable Developer Mode for your phone in [Light Dashboard](https://dashboard.thelightphone.com) under Phone → Settings.
2. On the phone, open Settings → Developer and set External Tools to All Tools.
3. Open Tool Manager and connect the phone to your computer over USB. Open the address shown on the phone in a browser and enter the Tool Manager pairing code.
4. Choose Developer → Upload Tools and select your Ebb APK. You can [build the APK from source](#build-and-test).
5. When the upload finishes, tap Disconnect on the phone. Open Ebb from your tools.

For updates, upload an APK signed with the same key. Uninstalling `com.weberjavi.ebb` removes local settings and sign-in data.

## Connect TIDAL

Use a computer you trust and put both devices on the same private Wi-Fi network. Download [pair.py](scripts/pair.py) or clone this repository. Install [uv](https://docs.astral.sh/uv/getting-started/installation/) and run the helper from the repository root.

```sh
uv run --script scripts/pair.py
```

If you downloaded only the script, run `uv run --script pair.py` from its folder.

1. Open the link printed by the helper. Sign in on TIDAL’s website and authorize the device.
2. In Ebb, choose **Sign In → Scan pairing code** and allow camera access.
3. Scan the QR code in the terminal within three minutes. Keep it private. Anyone who can reach the helper and see the code could claim the session.
4. When your library opens, you can disconnect the computer. The phone streams directly from TIDAL.

The helper uses [python-tidal](https://github.com/tamland/python-tidal) for device authorization. It serves one encrypted session over the local network. The QR code supplies the decryption key separately. Ebb verifies the account with TIDAL and protects the stored session with Android Keystore.

If a VPN selects the wrong adapter, pass `--host 192.168.1.20` with your computer’s actual Wi-Fi IPv4 address. Guest networks may block connections between devices. If a code expires, run the helper again. If TIDAL declines session renewal, use **Settings → Account → Sign in again**. Use **Log Out** before switching accounts.

## Finding your music

- **Tracks** shows songs you liked on TIDAL. **Releases** shows albums you saved. Adding a song to a playlist alone keeps it under **Playlists**.
- **Following** lists artists you follow. **Artists** also includes artists credited on your saved music.
- Tracks, Releases and Following can show the first page while the rest loads. If a list stops partway through, reopen it to retry. If TIDAL asks you to wait, give it time before trying again.

## What you can try

- Search artists, releases, tracks and playlists. Browse your saved music and manage favorites.
- Play a queue, start track radio, view lyrics when available and edit playlists you own. Try edits on a disposable playlist first. They change your TIDAL account.
- Choose lossless or AAC in Settings → Data. Ebb requests a full, unencrypted progressive stream and can fall back to a lower quality when available. Tracks offered only as DASH, encrypted media or previews will not play.
- Offline downloads, video and TIDAL Connect are outside this version. The inherited AirPlay and DLNA outputs are untested with TIDAL.

Ebb is independent of TIDAL and Light. The [public TIDAL SDK](https://developer.tidal.com/documentation/api-sdk/api-sdk-overview) limits third-party playback to previews. Ebb uses unofficial service endpoints for subscriber playback. They may change or stop working, and use may conflict with TIDAL’s terms. No TIDAL account credentials or application secrets ship in the APK.

## Build and test

Use JDK 17, Android SDK Platform 36 and the checked-in Gradle wrapper. Set `ANDROID_HOME` to your SDK directory.

```sh
git clone --recurse-submodules https://github.com/weberjavi/light-tidal.git
cd light-tidal
./gradlew :tool:testDebugUnitTest :tool:assembleRelease
uv run --script scripts/test_pair.py
```

The phone APK is written to `tool/build/outputs/apk/release/tool-release.apk`. The tests use fixtures and a local one-time transfer. They require no account.

The build uses Light’s shared development key by default. For a private signing key, create an untracked `keystore.properties` in the project root with `storeFile` (absolute path), `storePassword`, `keyAlias` and `keyPassword`. Keep that file and the keystore private and retain both for updates.

## License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for upstream credits and license notices.
