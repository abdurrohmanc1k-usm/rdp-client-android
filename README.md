# CapivaRDP

A remote desktop (RDP) client for Android, built on [FreeRDP](https://www.freerdp.com/) with a
Jetpack Compose and Material 3 interface. Phones, tablets and Android desktops (it is the RDP
client of LineageOS for PCs, and is meant for the Play Store too).

![Saved connections and quick connect.](docs/screenshots/01-connections.png)
![Checking an unknown computer before connecting.](docs/screenshots/02-certificate.png)

## Features

- **Connections**: saved computers (name, address, port, user, domain, Remote Desktop Gateway,
  display, sound, devices, performance), quick connect, recent list, search, duplicate, delete.
  Passwords are encrypted with an AES key held by Android Keystore. `.rdp` files import (open
  one, or "Import .rdp file") and export.
- **Security**: Network Level Authentication (CredSSP), TLS and legacy RDP security; an explicit
  prompt with name, issuer and SHA-256 fingerprint before trusting a certificate, a stronger
  warning when a known computer's certificate changes, and a list of trusted computers in
  Settings to forget them.
- **Display**: the remote desktop follows the window size (display control channel), or a fixed
  size scaled to fit or shown at actual size; pinch to zoom in touchpad mode; full screen;
  several sessions at once, each in its own window (document task). Graphics go through the RDP
  graphics pipeline (GFX) with RemoteFX progressive, ClearCodec and planar. H.264 (AVC420 and
  AVC444, decoded by Android MediaCodec through FreeRDP's MediaCodec backend) is off by default:
  Settings > Advanced > H.264 video (experimental) turns it on, and each connection can still
  turn it off. Android's software H.264 decoder holds pictures back; late pictures are drawn
  whole, but some sessions still stayed blank.
- **Input**: physical keyboards send PC scancodes from the Linux key code of each key, so every
  layout works (the remote layout is set from the device language); Windows key, AltGr, Pause,
  media keys; Ctrl+Alt+Del in the toolbar. Mouse with left, right, middle, back and forward
  buttons, vertical and horizontal wheel, and the remote cursor shape as the Android pointer icon.
  Touch as a touchpad (tap, two finger tap for right click, long press, tap and hold to drag, two
  finger scroll, pinch zoom) or direct touch (real multi-touch through RDPEI, mouse emulation when
  the server has none). Soft keyboard text is typed as Unicode; an extra keys row has Esc, Tab,
  sticky Ctrl, Alt, AltGr, Shift and Windows, arrows, Home, End, PgUp, PgDn, Del, PrtSc, Menu and
  F1 to F12.
- **Devices**: clipboard both ways (text, and images as PNG on Android and DIB on Windows); sound
  playback (rdpsnd, AAudio or OpenSL ES); microphone (audin); folders picked with the storage
  access framework shared as drives (served by the app over MS-RDPEFS, see below).
- **Sessions**: automatic reconnection with the server's auto-reconnect cookie when the network
  drops (four attempts, waiting 1, 2, 4 and 8 s, with a Cancel button); a server that closes the
  session within 5 s of opening it gets an error instead of a reconnect loop; a reconnect button when a session ends with an error, a session details overlay
  (resolution, codec, frame rate, traffic) and a foreground service notification while sessions
  are open.
- **Play Store ready**: CapivApp brand colors in light and dark (Material 3, AA contrast) with
  Material You as an option, tablet and desktop layouts, the CapivApp mascot as adaptive and
  themed icon, no tracking. Privacy policy and store texts are in `docs/`.

## How it works

```
Compose UI (ui/)  ──>  RdpSession (rdp/)  ──>  RdpNative (JNI)  ──>  libponte.so (app/src/main/cpp)
                                                                        └── FreeRDP client + BoringSSL (static)
```

- `app/src/main/cpp` is the JNI bridge: one `PonteContext` per session wraps FreeRDP's client
  context and runs the connection on its own thread. Settings are applied by FreeRDP name
  (`SettingsMapper.kt` builds the list), so the bridge stays small. Drawing: FreeRDP's GDI renders
  (GFX surfaces included) into a RGBX buffer; on each end of paint the changed rectangle is copied
  into the `Surface` of a `SurfaceView` whose buffer has the desktop's size, and the view scales
  it. The cursor, clipboard and prompts (credentials, certificate) are callbacks into
  `NativeCallbacks`; the prompts block FreeRDP's thread until the user answers.
- Shared folders: FreeRDP's drive channel needs POSIX paths, which `content://` trees do not
  have. The bridge registers an addin provider that serves drives named `saf:<index>` itself
  (`ponte_drive.c`, file system requests per MS-RDPEFS/MS-FSCC), calling `SafDrive.kt`, which
  works with `DocumentsContract`. Other drives still go to FreeRDP's drive channel.
- Input runs on a per session worker thread so the UI never waits on the network.

## Building

Requirements: JDK 17+, Android SDK with NDK 27.1.12297006 and CMake 3.22.1, `ninja` and `bash`.

```sh
git submodule update --init
./gradlew assembleDebug          # all ABIs; -Pponte.abis=x86_64 for one
./gradlew bundleRelease          # Play Store bundle (sign with keystore.properties)
```

Before CMake configures the app's native library, Gradle runs `scripts/build-native-deps.sh` for
each ABI: it builds BoringSSL and FreeRDP from the pinned submodules (static libraries, FreeRDP's
client channels built in, MediaCodec and AAudio/OpenSL ES backends on) into
`app/build/native-deps/<abi>`, and skips the work while the pinned commits and the script stay the
same. The Gradle and Kotlin daemons are limited to 1.5 GB and the native build to 3 jobs
(`ponte.nativeJobs` in `gradle.properties`).

BoringSSL stays the upstream commit; the script copies that tree and applies
`scripts/patches/boringssl-*.patch` before building. The one patch makes
`SSL_set_enforce_rsa_key_usage(ssl, 0)` hold in TLS 1.3 too (client side, RSA leaf only), so
the self-signed certificates of Windows RDP servers (no digitalSignature key usage, such as Windows
Server 2025 with NLA) are accepted as OpenSSL and mstsc do. The certificate check and the
fingerprint prompt are unchanged. FreeRDP turns the enforcement off for its client TLS.

Release signing: create `keystore.properties` (not committed) with `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`.

Application ID `br.com.capivapp.rdpclient`. ABIs: arm64-v8a, x86_64 and armeabi-v7a. minSdk 26,
targetSdk 37.

## Notes

- FreeRDP comes from `external/freerdp`, the `pc` branch of
  [mateusseiboth/FreeRDP](https://github.com/mateusseiboth/FreeRDP) (FreeRDP 3.33.1 plus
  BoringSSL support and the Android server build). BoringSSL is upstream
  (`external/boringssl`), pinned to the revision Android 17 ships.
- H.264 needs a `video/avc` decoder in MediaCodec and the experimental switch; the app asks for
  H.264 only when both are there.
- Android does not tell apps the layout of a physical keyboard, so the remote keyboard layout
  comes from the device language. Scancodes are positions, so the remote layout should match the
  keyboard in use.
- Send shortcuts: the per-connection option "Send keyboard shortcuts to the computer" (also a toggle
  in the session toolbar) sets the window's keyboard capture (`CAPTURE_KEYBOARD`, Android 17), so
  Alt+Tab, Win and Win combinations, Alt+F4, Ctrl+Esc and Print Screen go to Windows. The Shortcuts
  menu sends them with a tap when the system keeps the keys. The system still keeps Win+H, Win+Enter,
  Win+arrows and Win+D (reserved, never captured); hold Esc closes the session.
- Some Android builds keep the Windows (Meta) key for system shortcuts; the extra keys row has a
  Windows key for those.

## License

Apache License 2.0, see [LICENSE](LICENSE). Copyright 2026 Mateus Seiboth. Third-party code keeps its own
license (see Credits).

## Credits

- [FreeRDP](https://github.com/FreeRDP/FreeRDP), Apache License 2.0, by the FreeRDP project and
  its contributors: the RDP stack, codecs, channels and the MediaCodec H.264 backend.
- [BoringSSL](https://boringssl.googlesource.com/boringssl), by Google, under its OpenSSL/ISC
  style licenses.
- Android Jetpack (Compose, Material 3, Activity, Lifecycle, Core) and Kotlin coroutines and
  serialization, Apache License 2.0.
- Material Symbols icons by Google, Apache License 2.0.
- The capybara mascot and the brand colors are CapivApp's (`docs/brand/`; `make-assets.sh`
  renders the launcher icon layers and the store graphics from it).
- AOSP and LineageOS, where the app ships as the system RDP client of LineageOS for PCs.

CapivaRDP itself is licensed under the Apache License 2.0.
