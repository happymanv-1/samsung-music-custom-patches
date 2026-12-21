# Samsung Music Custom Patches

An independent [Morphe Patches](https://github.com/MorpheApp) project for Samsung Music.

**Target app:** Samsung Music  
**Package:** `com.sec.android.app.music`  
**Verified baseline:** `16.2.46.0` (`1624600200`)  
**Minimum SDK:** 28  
**Target SDK:** 36  
**Current development line:** `dev` — Dev26

## Project direction

The goal is a clean, modern Samsung Music experience: dark, calm, readable, and easy to operate.

- Use restrained translucent surfaces only where they improve separation.
- Keep blur subtle; avoid glow, neon, heavy gradients, and decorative animation.
- Prefer compact floating controls with comfortable touch targets.
- Preserve Samsung Music's playback behaviour, media sessions, widgets, lock-screen controls, and accessibility.
- Improve the original interface rather than replacing it with a crowded custom player.

See [DESIGN_DIRECTION.md](docs/DESIGN_DIRECTION.md) and [ROADMAP.md](docs/ROADMAP.md).

## Current implementation — Dev26

### Synchronized lyrics

- The opt-in patch reuses Samsung Music's loaded lyrics model and playback-position source.
- The Now Playing screen displays the current lyric line in an inline card.
- Tapping the card opens an independent, full-screen lyrics panel.
- The panel updates its active line from the real player position and scrolls the active line into view.
- Tapping a lyric row requests a seek through the player source and has a Samsung RecyclerView click fallback.
- The original Samsung `LyricsView` is not reparented or wrapped; its view hierarchy remains under Samsung's control.
- The user has confirmed that the separate lyrics screen and the previously broken active-line behaviour are working on the target device.

### Liquid Glass

- **Mini Player:** an opt-in experimental patch styles the actual inflated Mini Player view with an artwork-tinted translucent surface. It still needs a dedicated device-acceptance pass for controls, clipping, and lifecycle.
- **Now Playing:** the inline lyrics card has an artwork-tinted glass surface.
- **Full Player redesign:** not implemented.
- **Library tabs, lists, and dialogs:** not implemented.

### Happy Man settings

The existing Settings entry currently exposes a live preview and two appearance controls: backdrop blur and tint opacity. It is intentionally kept small; a cleaner central settings surface is planned without adding a maze of menus or switches that do not map to installed patches.

## Compatibility and validation

- Runtime fingerprints target the exact Samsung Music `16.2.46.0` APK recorded in [REVERSE_ENGINEERING.md](docs/REVERSE_ENGINEERING.md).
- Do not assume obfuscated class or method names remain stable in other Samsung Music versions.
- CI compilation is required for every change.
- Runtime changes must also pass the relevant device-acceptance checks before being described as stable.
- Keep patches opt-in until their behaviour has been verified.

## Development

- Use `dev` for development and reserve `main` for stable releases.
- Build with the repository's Gradle wrapper:

```bash
./gradlew :patches:buildAndroid clean --no-daemon
```

The generated patch bundle is placed under `patches/build/libs/`.

## Project rules

- Do not commit Samsung Music APKs, extracted proprietary resources, signing keys, or personal data.
- Keep patches version-gated and fail safely when the target app does not match.
- Verify every fingerprint against the exact APK before shipping.
- Keep changes small, reversible, and isolated by feature.
- Do not label a patch as working based on compilation alone.

## License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
