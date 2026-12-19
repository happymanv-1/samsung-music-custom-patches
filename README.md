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

## Reverse-engineering status

The supplied APK has been locally verified. Its SHA-256 is recorded in [the reverse-engineering notes](docs/REVERSE_ENGINEERING.md).

The DEX inspection identified the Mini Player and Full Player lifecycle controllers, plus Samsung Music's existing synchronized-lyrics pipeline. An **experimental, opt-in Inline synchronized lyrics patch** and extension source have now been added on `dev`; they are not yet compiled, Patcher-validated, or tested on-device.

See [docs/REVERSE_ENGINEERING.md](docs/REVERSE_ENGINEERING.md) for verified class descriptors, callback signatures, and the next implementation steps.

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
