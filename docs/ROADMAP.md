# Development Roadmap

Baseline: Samsung Music `16.2.46.0`, Morphe patch project Dev27.

The roadmap is deliberately incremental. Each runtime feature should be developed on its own branch, built in CI, and tested on the target Samsung Music version before the next dependent feature starts.

## Dev27 — Foundation and compact settings

**Completed:** establish the source of truth and compact settings surface before adding player UI.

- Remove duplicated, unreferenced settings implementation.
- Bring README and reverse-engineering notes up to date with Dev26.
- Establish one restrained visual direction for all future patches.
- Replace the abstract preview with a quiet Mini Player preview featuring small floating controls.
- Keep the existing blur and tint ranges and the Save / Cancel / Reset behaviour unchanged.
- Keep settings limited to installed features; do not add decorative or non-functional toggles.

The settings UI should stay compact: one preview, blur, tint opacity, and Save / Cancel / Reset. A future option is added only when its runtime behaviour and rollback path are implemented.

## Next — Now Playing refinement

- Refine spacing, hierarchy, and artwork presentation.
- Add small floating controls only where they improve reachability or clarity.
- Improve the seek bar and playback-control grouping.
- Use subtle artwork-aware surfaces without covering the content.
- Preserve Samsung's existing player controls and interactions.

## Dev29 — Mini Player refinement

- Validate the existing experimental glass patch on-device.
- Preserve the original background, clipping, button feedback, and tap targets.
- Keep the surface tint tied to the current artwork.
- Add no extra animation unless it improves state feedback.

## Dev30 — Library

- Refine the existing Tracks, Albums, Artists, and Folders surfaces.
- Improve list spacing, artwork sizing, selection states, and popup menus.
- Avoid duplicate library modes or unnecessary new navigation.

## Dev31 — Lyrics Plus

- Add font size and line-spacing controls.
- Add a per-track timing offset only after its save/restore behaviour is verified.
- Improve active-line and auto-scroll preferences.
- Add word-by-word karaoke only when real word timestamps exist.
- Keep translation and transliteration optional and only where a reliable source exists.

## Dev32+ — Practical music tools

Evaluate additions such as smart playlists, queue improvements, library search, file information, and listening statistics. Each must solve a real user need and remain lightweight.

## Release gate

A feature is not complete just because Gradle builds:

1. CI build passes.
2. The patch bundle is generated and version metadata matches.
3. The affected UI is tested on the exact target app version.
4. Playback, seeking, navigation, touch, and lifecycle regressions are checked.
5. Only then is the feature marked stable.
