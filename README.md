# Samsung Music Custom Patches

An independent [Morphe Patches](https://github.com/MorpheApp) project for Samsung Music.

**Target app:** Samsung Music  
**Package:** `com.sec.android.app.music`  
**Baseline version:** `16.2.46.0`  
**Baseline version code (reported):** `1624600200`

## Planned patches

- **Liquid Glass UI:** modernize the mini-player, Now Playing screen, library tabs, lists, and dialogs with translucent surfaces.
- **Inline synchronized lyrics:** show the current lyric line inside Now Playing and keep it synchronized with playback, without navigating to Samsung Music's separate lyrics page.

## Development status

This repository was created from the official Morphe patches template. Development happens on the `dev` branch; `main` is reserved for stable releases.

The Samsung Music compatibility target is registered, but no runtime hooks are claimed yet. Hook points must be identified and verified against the exact APK before implementation.

## Build

Use the repository's Gradle wrapper:

```bash
./gradlew buildAndroid
```

The patch bundle is generated under `patches/build/libs/`.

See the [Morphe development documentation](https://github.com/MorpheApp/morphe-documentation) for environment setup and patcher APIs.

## Project rules

- Do not commit Samsung Music APKs, extracted proprietary resources, signing keys, or personal data.
- Keep patches version-gated and fail safely if the target app does not match.
- Preserve playback, media sessions, widgets, lock-screen controls, and accessibility.
- Do not assume obfuscated class or method names; verify every fingerprint against the target DEX.
- Keep generated release files under the control of the template's release workflow.

## License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
