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
Not implemented yet. The Mini Player setup fingerprint is recorded, but there is no finished Mini Player glass patch. The Now Playing surface, library tabs, lists, and dialogs also remain on the roadmap.

### Next stages
1. Finish the inline-lyrics layout and confirm its behavior across track changes and repeated screen opens.
2. Implement the Mini Player glass treatment.
3. Apply the glass visual system to Now Playing.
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
