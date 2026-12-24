# Samsung Music Custom Patches

The official **1.0.0** Morphe patch collection for Samsung Music.

**Target app:** Samsung Music  
**Package:** `com.sec.android.app.music`  
**Verified baseline:** `16.2.46.0` (`1624600200`)  
**Minimum SDK:** 28

## Public patches

The release contains exactly three user-facing patches. All three are enabled by default, and each can be switched independently in Morphe Manager.

### Redesigned Full Player

Modern Full Player with dynamic album-art colors, synced inline lyrics, floating hearts animation, and rounded glass controls.

Includes the complete Full Player design, synchronized lyric experience, artwork-aware refinements, and rounded transport treatment.

### Dynamic Library Theme

Calm artwork-tinted matte Library cards with a Theme picker and live preview inside Happy Man settings.

Keeps the existing rounded Library card boundary and offers Dynamic Matte, Charcoal Matte, Midnight, Warm Dark, Deep Forest, and AMOLED Black. The artwork-driven header glow remains separate from the matte card.

### Mini Player Liquid Glass

Adds a subtle artwork-tinted frosted glass style to the floating Mini Player.

This option is independent of the Full Player and Library theme.

## Happy Man settings

The existing **Appearance** entry continues to control Mini Player and lyrics glass appearance. The **Theme** entry controls the Library card theme and provides a live preview of the Library and Mini Player. Choose a preset and select **Apply & Restart App** to apply it cleanly.

## Compatibility

- Samsung Music `16.2.46.0` is the verified target.
- Other Samsung Music versions are not assumed compatible.
- Keep the original Samsung Music installation and media data backed up before patching.

## Build

Build the Morphe patch bundle with:

```bash
./gradlew -Pversion=1.0.0 :patches:buildAndroid --no-daemon
```

The generated `.mpp` file is placed under `patches/build/libs/`.

## License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
