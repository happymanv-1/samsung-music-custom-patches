# Samsung Music Custom Patches

An independent [Morphe Patches](https://github.com/MorpheApp) project for Samsung Music.

**Target app:** Samsung Music  
**Package:** `com.sec.android.app.music`  
**Baseline:** `16.2.46.0` (`1624600200`)  
**Minimum SDK:** 28  
**Target SDK:** 36  

## Goals

- **Liquid Glass UI:** modernize the mini-player, Now Playing screen, library tabs, lists, and dialogs with translucent surfaces.
- **Inline synchronized lyrics:** show the current lyric line inside Now Playing and keep it synchronized with playback, without navigating to Samsung Music's separate lyrics page.

## Implementation progress

The supplied APK has been locally verified. Its SHA-256 and the reverse-engineering findings are recorded in [the reverse-engineering notes](docs/REVERSE_ENGINEERING.md).

### Inline synchronized lyrics
- The opt-in patch matches Samsung Music `16.2.46.0` and has been applied on a Galaxy SM-A266B running Android 17.
- A device-side `VerifyError` caused by reusing a lifecycle parameter register was identified and fixed in the Full Player hooks.
- The app now opens and a lyric line has been observed on the Now Playing screen.
- The current overlay position and glass styling are still being refined. Playback timing, track changes, scene re-entry, and broader stability need more device testing.

### Liquid Glass UI
- **Mini Player:** an opt-in experimental source patch now styles the controller's actual inflated Mini Player view with a translucent, artwork-tinted glass surface. It has not yet been device-tested.
- **Now Playing:** the inline-lyrics card uses the same translucent glass treatment and is being tuned to the current track's artwork/background colour.
- **Library tabs, lists, and dialogs:** not implemented yet.

### Next stages
1. Verify the artwork-tinted lyric card on-device across multiple tracks.
2. Test the experimental Mini Player glass patch independently, including tap targets and playback controls.
3. Apply the glass visual system to the rest of Now Playing.
4. Extend it to Library tabs, lists, menus, and dialogs.

See [docs/REVERSE_ENGINEERING.md](docs/REVERSE_ENGINEERING.md) for verified class descriptors, callback signatures, implementation notes, and known limitations.

## Development

- Use the `dev` branch for development.
- Reserve `main` for stable releases.
- Build with the repository's Gradle wrapper:

```bash
./gradlew :patches:buildAndroid clean --no-daemon
```

The patch bundle is generated under `patches/build/libs/`.

## Project rules

- Do not commit Samsung Music APKs, extracted proprietary resources, signing keys, or personal data.
- Keep patches version-gated and fail safely if the target app does not match.
- Preserve playback, media sessions, widgets, lock-screen controls, and accessibility.
- Verify every fingerprint against the exact APK before shipping.
- Do not label a patch as working until CI and on-device tests pass.

## License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
