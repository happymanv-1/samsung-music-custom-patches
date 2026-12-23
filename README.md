# Samsung Music Custom Patches

An independent [Morphe Patches](https://github.com/MorpheApp) project for Samsung Music.

**Target app:** Samsung Music  
**Package:** `com.sec.android.app.music`  
**Verified baseline:** `16.2.46.0` (`1624600200`)  
**Minimum SDK:** 28  
**Target SDK:** 36  
**Current development line:** `dev` — Dev35 published; Dev36 is a visual regression correction

## Project direction

The goal is a clean, modern Samsung Music experience: dark, calm, readable, and easy to operate.

- Use restrained translucent surfaces only where they improve separation.
- Keep blur subtle; avoid glow, neon, heavy gradients, and decorative animation.
- Prefer compact floating controls with comfortable touch targets.
- Preserve Samsung Music's playback behaviour, media sessions, widgets, lock-screen controls, and accessibility.
- Improve the original interface rather than replacing it with a crowded custom player.

See [DESIGN_DIRECTION.md](docs/DESIGN_DIRECTION.md) and [ROADMAP.md](docs/ROADMAP.md).

## Current implementation — Dev27 baseline / Dev28 work

### Synchronized lyrics

- The opt-in patch reuses Samsung Music's loaded lyrics model and playback-position source.
- The Now Playing screen displays the current lyric line in an inline card.
- Tapping the card opens an independent, full-screen lyrics panel.
- The panel updates its active line from the real player position and scrolls the active line into view.
- The inline lyric card floats in the open space between the artist label and Samsung's native queue / favourite / add-to-playlist action row; it does not cover those controls or the seek bar.
- The card uses a compact frosted-glass capsule with restrained blur, tint, border, and shadow.
- Tapping a lyric row requests a seek through the player source and has a Samsung RecyclerView click fallback.
- The original Samsung `LyricsView` is not reparented or wrapped; its view hierarchy remains under Samsung's control.
- The user has confirmed that the separate lyrics screen and the previously broken active-line behaviour are working on the target device.

### Now Playing refinement — Dev28

- A separate opt-in patch styles Samsung's existing Full Player views: softly rounded album artwork, a restrained accent sampled from the current artwork, a tinted native seek bar, and subtle foreground-only press ripples on the previous / play / next controls.
- Native view positions, layout parameters, click listeners, playback callbacks, seek handling, and accessibility actions are not replaced.
- The title typography remains native; the artist label receives only a restrained opacity adjustment.
- This change is isolated from the synchronized-lyrics extension. Device acceptance on Samsung Music 16.2.46.0 is still required before calling it stable.

### Full Player layout refinement — Dev28.1 candidate

- A separate opt-in patch gives the native transport row a more deliberate layout: 48dp shuffle / repeat targets, 52dp previous / next targets, and a 56dp primary play target, with balanced spacing.
- Previous / next retain their native lightweight appearance; only the primary play control receives a subtle artwork-tinted glass surface.
- The patch checks the measured control positions before resizing anything. The lyrics card remains above the seek bar, while every transport control must remain below the seek bar with a clear gap.
- All controls stay in Samsung's original ConstraintLayout chain. No view is reparented, and native click listeners, playback callbacks, seek handling, lyrics state, and the independent lyrics panel are left untouched.
- The follow-up correction places the lyrics capsule above the native list / favourite / add-to-playlist row and centres it in the free area below the artist label. The three action controls remain fully visible and tappable.
- The transport row has smaller targets and no longer adds filled circles behind previous / next. The primary play surface remains subtle.
- Device acceptance on Samsung Music 16.2.46.0 is still required; compilation alone is not considered runtime validation.

### Liquid Glass

- **Mini Player:** an opt-in patch styles only the actual native Mini Player container with a restrained artwork-tinted glass surface. The refinement reuses the same drawable across track changes, keeps a dedicated tint separate from lyrics, and restores the original background / outline / clipping / elevation on scene detach. Native child views, button listeners, touch targets, and layout parameters remain untouched. Device acceptance is still required.
- **Now Playing:** the inline lyrics card has an artwork-tinted glass surface.
- **Library list card:** Dev72 adds opaque, calm matte themes without applying glass sheen, blur, or aurora effects to the rounded Tracks / Playlists / Albums / Artists list container.

### Mini Player appearance — Dev32

- Appearance now includes a persisted Mini Player corner-radius slider from 0–28dp. 0dp gives square corners; the default is 18dp.
- The settings preview follows the slider, and Save / Cancel / Reset preserve the selected value.
- The radius is applied to the live glass drawable, fallback background, and clipping outline. The independent lyrics capsule radius is not changed.
- This is the final planned Mini Player appearance change; future work moves to the Library.

### Library theme refinement — Dev72 candidate

- The My Music ViewPager and native `OneUiRecyclerView` pages retain Samsung's original layout, row bounds, adapters, selection, Now Playing indicators, More actions, sort / filter actions, popup actions, touch targets, and click listeners.
- Album / artist artwork keeps soft rounded clipping (8dp in lists, 12dp in grids).
- The rounded Tracks / Playlists / Albums / Artists list container is now an opaque matte surface. Its original drawable is cloned and recoloured so its corner radii and insets remain intact.
- Row dividers use a restrained `#222A35`; empty-art thumbnail backing and the Library Shuffle / Play buttons use a matching solid `#1F2733` tone.
- The default **Dynamic Matte** surface blends about 10% of the current track's sampled artwork accent into `#11161E). Static presets are Charcoal Matte, Midnight, Warm Dark, Deep Forest, and AMOLED Black.
- The existing artwork-driven header glow above the tabs is unchanged. No glass sheen, blur, or neon background is applied to the list card.
- A **Theme** row is added to the existing Happy Man settings category, beside Appearance. Its live preview shows both the matte Library list and Mini Player. Selection is saved and applied when Samsung Music restarts through **Apply & Restart App**.
- This is isolated from Full Player layout and playback code. Runtime acceptance on Samsung Music 16.2.46.0 is still required; compilation alone does not establish device behaviour.

### Happy Man settings

The existing Appearance entry continues to control the Mini Player / lyrics glass settings. The additional Theme entry controls only the Library list-card surface and includes a live Library + Mini Player preview, six matte presets, and an Apply & Restart App action.

### Dev36 — visual regression correction (in progress)\n\n- Merge Search and Settings into one compact pill behind their shared native container. Do not style either action as an individual oval or change its native click/ripple behaviour.\n- Let the artwork-derived background show through the actual full-page Library fragment surface, not only behind the outer My Music root. Preserve the original page backgrounds for teardown.\n- Render a genuinely blurred, low-resolution crop of the active album cover as the static backdrop. Adjust dimming to the cover brightness so white controls remain readable without flattening every album to one grey tone.\n- Keep the native Full Player album ImageView and its ScaleType unchanged. Do not force `CENTER_CROP` as a side effect of a background effect.\n- Replace the broad OEM control-area rectangle with one measured inset capsule behind the five native transport controls. Do not resize or reparent playback buttons, or add an individual circle behind Play/Pause.\n- Keep the motion switch disabled by default; only the slow background pan/scale runs when explicitly enabled.\n### Aurora Glass experience — current development candidate

- One aggregate **Aurora Glass experience** patch selects the Library, Now Playing, Full Player, synchronized lyrics, and Mini Player refinements together.
- Library tabs keep Samsung's native selection and scroll behaviour; Search and Settings share one compact translucent capsule, with their original icons and click handlers untouched.
- Full-page Library surfaces use a translucent dark veil over a static, heavily blurred rendering of the current album cover.
- Full Player keeps Samsung's original album-art view and scaling, uses a blurred version of the active artwork as its background, and places one inset glass capsule behind the native transport row.
- The inline lyrics card uses a small `LYRICS` label and expands to show the neighbouring lines. Its time source, current-line selection, full lyrics panel, and Samsung's native row-seek fallback remain separate from the visual treatment.
- Aurora motion is controlled by one persisted Settings switch and defaults to **off**. Static colour changes still follow the currently playing artwork.
- Native Library rows keep their existing bounds, LayoutParams, selection handling, backgrounds, touch targets, and click listeners. No direct AndroidX RecyclerView nested type is linked into the extension.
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


### Dev41 — screenshot-driven corrections (in review)

- Measure the expanded lyrics card against the actual Full Player root, including both native song-title and artist views. The overlay's smaller FrameLayout host is used only for drawing-coordinate conversion.
- Lift the album artwork slightly and the title/artist metadata farther when the three-line card opens. Restore exact native translations when it closes or the scene exits.
- Keep each Aurora surface bound to its own authoritative active-track artwork. Do not broadcast artwork from the Mini Player, lyrics tint sampler, or another screen to every live Aurora instance.
- Add two steady album-derived radial glow fields. Their positions move only when the persisted slow-motion option is enabled; their hues do not cycle randomly.
- Tighten the shared Search / overflow capsule to 18dp visual glyph bounds with 3dp margins. Include the native Create Playlist action only while it is visible in the toolbar band.
- No lyric timing, active-line lookup, highlighting, row-seek, native LyricsView, playback callbacks, or player transport listeners are changed.
