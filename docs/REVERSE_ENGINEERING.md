# Samsung Music 16.2.46.0 — Reverse-engineering notes

## Exact APK verification

The supplied APK was analyzed locally. The following metadata is confirmed from the APK manifest and DEX headers:

| Field | Verified value |
|---|---|
| Package | `com.sec.android.app.music` |
| Version name | `16.2.46.0` |
| Version code | `1624600200` |
| Minimum SDK | `28` |
| Target SDK | `36` |
| Compile SDK | `36` |
| Application class | `com.samsung.android.app.music.MusicApplication` |
| DEX files | `classes.dex`, `classes2.dex` |
| APK size | `35,571,001` bytes |
| SHA-256 | `9d1e35cf0311f6713acd213df0253ac998a00db84404e047de5cb0d734f06235` |

The APK itself is not stored in this repository. Only metadata and analysis notes are tracked.

## Confirmed player components

The following class and method descriptors were read from the target DEX files. Some class and method names are obfuscated; treat these as fingerprints for this exact APK target, not stable API names.

### Mini Player

- Controller class: `Lcom/samsung/android/app/music/player/miniplayer/e;`
- View/scene setup method: `d(Landroid/view/ViewGroup;Lcom/samsung/context/sdk/samsunganalytics/internal/c;)V`
- The method contains the diagnostic strings `createUi[Mini]`, `MiniPlayer`, and `attachScene`.
- Related methods include `j(ViewGroup)` (scene detachment), `o(): View` (view access), and state helpers.

### Now Playing / Full Player

- Controller class: `Lcom/samsung/android/app/music/player/fullplayer/k;`
- View/scene setup method: `d(Landroid/view/ViewGroup;Lcom/samsung/context/sdk/samsunganalytics/internal/c;)V`
- The method contains `onViewCreated`, `createUi[Full]`, `FullPlayer`, `key_view_type`, and `attachScene`.
- Playback-state callback: `f(Lcom/samsung/android/app/musiclibrary/core/service/v3/aidl/model/f;)V`; its body references `lyricsController`.
- Metadata callback: `m(Lcom/samsung/android/app/musiclibrary/core/service/v3/aidl/model/d;)V`; its body also references `lyricsController`.
- A static accessor `u(Lcom/samsung/android/app/music/player/fullplayer/k;)Lcom/samsung/android/app/music/lyrics/v3/e;` returns the V3 lyrics controller.

These findings identify likely lifecycle and callback locations. They do **not** by themselves prove that a Morphe fingerprint or injected hook has been built or tested.

## Existing synchronized-lyrics pipeline

The APK contains an existing synced-lyrics implementation:

- View class: `Lcom/samsung/android/app/music/lyrics/v3/view/LyricsView;`
- Data setter: `setLyrics(Lcom/samsung/android/app/musiclibrary/core/meta/lyric/data/c;)V`
- Sync toggle: `setSyncedLyricEnabled(Z)V`
- The view exposes its RecyclerView through `getRecyclerView()`.
- Lyrics controller: `Lcom/samsung/android/app/music/lyrics/v3/e;`
- Its load-finished callback is `c(J,Lcom/samsung/android/app/musiclibrary/core/meta/lyric/data/c;,Ljava/lang/Object;)V`. The method checks for the `SyncedLyrics` model and forwards lyric data to `LyricsView.setLyrics(...)`.
- The controller has playback-state/metadata callbacks and a position update method `f(J)V`; its implementation references Choreographer and Handler scheduling.
- Timing lookup class: `Lcom/samsung/android/app/music/lyrics/v3/g;`, whose `c(I):J` method reads the current player position and queries the lyric model.
- The line model exposes a timestamp method `j():J`; the synced collection has a time-based lookup `u0(J):I`.

This is the preferred source for inline lyrics. The intended implementation is to reuse the current synced-lyrics model and playback-position updates, rather than request or parse a second lyrics source.

## Resource observations

The resource table contains named resources for the existing player surfaces, including `full_player_background`, `full_player_lyric_text`, and multiple `mini_player_*` entries (album art sizing, button styling, container height, and background stroke radius). Exact resource IDs and their configuration variants still need to be recorded before any resource replacement is implemented.

## Implementation plan

1. Add version-gated Morphe fingerprints for the verified player/lyrics methods and validate those fingerprints with the patcher.
2. Build the first minimal reversible patch against the Full Player lifecycle.
3. Reuse the app's synced-lyrics model to display the active line in Now Playing; preserve the existing lyrics page.
4. Apply the Liquid Glass treatment incrementally to the Mini Player, Now Playing, Library, and dialogs.
5. Verify the generated patch bundle in CI and test on the exact Samsung Music version before marking any patch compatible.

## Important limits

- No runtime hook is currently declared as tested.
- The APK has been inspected with a local DEX table/instruction-reference parser; a full JADX source reconstruction and on-device test have not been performed.
- Do not infer method behavior solely from obfuscated names.
- Do not add speculative method fingerprints, resource IDs, or extension calls.
- Keep the APK, extracted proprietary resources, signing keys, and personal data out of Git.


## Additional bytecode tracing

A field-table pass confirms that the Full Player controller owns a field of type `Lcom/samsung/android/app/music/lyrics/v3/e;` (the Lyrics V3 controller). The Lyrics V3 controller in turn owns a `LyricsView` and a synced-lyrics position helper.

The active-line lookup method was also traced at instruction level:

- Owner: `Lcom/samsung/android/app/music/lyrics/v3/g;`
- Method: `c(I):J`
- The method reads the active player source's `position():I`.
- It passes that position to `data/h.u0(J):I`, then retrieves the selected line through `data/c.t0(I)`.
- The returned line is checked and its timestamp is read through `data/b.j():J`.

This identifies the result of `data/h.u0(J)` as the active line index inside the current update method. The repository now has a first set of Morphe fingerprint declarations under `patches/src/main/kotlin/app/template/patches/samsungmusic/Fingerprints.kt` for the Full Player setup, Mini Player setup, lyrics-loaded callback, and active-line lookup.

These declarations are source groundwork only. They have not yet been executed against Morphe Patcher or checked by CI, and no UI injection is wired to them yet.

## Experimental inline-lyrics source implementation

The `dev` branch now contains an opt-in source implementation:

- Patch: `patches/src/main/kotlin/app/template/patches/samsungmusic/InlineLyricsPatch.kt`
- Extension: `extensions/extension/src/main/java/app/template/extension/InlineLyricsExtension.java`
- Patch default: disabled (`default = false`) until validated.
- The extension adds a non-clickable overlay to the Full Player container and removes it when that scene detaches.
- It stores the `data/c` lyric model passed to the lyrics-loaded callback. The target callback itself casts this object to Samsung's `SyncedLyrics` before passing it to the native `Lyrics V3` controller.
- Every 250 ms, the extension reads the current player position through the same repository/source chain used by Samsung Music's own helper, calls `u0(position)` for the active line index, and obtains the line with `t0(index)`.
- The line is rendered using `toString()`, matching the exact call used by Samsung Music's own Lyrics V3 helper.
- Metadata events are compared using the media ID returned by `model/d.a():J`; duplicate events for the same track do not clear the current lyric line.
- Reflection lookup checks class methods, superclasses, and implemented interfaces.

### Current device validation and remaining limitations

- The patch was applied to Samsung Music 16.2.46.0 on a Galaxy SM-A266B running Android 17.
- The initial lifecycle hook placement caused a device-side `VerifyError`; it was traced to Samsung Music reusing the `p1/v6` register as a Boolean and fixed by capturing the ViewGroup at method entry.
- CI successfully built the release containing that lifecycle fix, and the user confirmed that Samsung Music opens and an inline lyric line is rendered.
- The first rendered layout placed the lyric card over the seek bar. The current `dev` source moves it upward to a 235 dp bottom margin and changes the opaque charcoal pill into a narrower translucent glass-style surface. This visual revision still needs a fresh release and visual confirmation on-device.
- Lyrics are currently refreshed through a reflective player-position lookup every 250 ms. This is a prototype; the next performance pass should consider reusing Samsung Music's own position/timing callback instead of polling.
- Track changes, switching repeatedly between Mini Player and Full Player, rotation/resizing, and long-duration playback still need systematic testing.
- No Liquid Glass mini-player, full Now Playing redesign, Library, list, or dialog patch has been implemented. Only the Mini Player setup fingerprint is recorded.

Do not mark the complete project as finished until the lyric layout is visually accepted, lifecycle and playback cases are tested, and the remaining Liquid Glass surfaces have been implemented and verified.


## Crash fix — lifecycle register reuse

A device-side VerifyError on Android 17 identified a concrete issue in the first inline-lyrics hook layout:

- In Full Player teardown method `k.j(ViewGroup)`, the incoming `p1` parameter aliases register `v6`.
- Samsung Music reuses `v6` for a Boolean result early in the original method.
- Injecting `detach(p1)` immediately before the final `return-void` therefore passed a Boolean where the extension requires a `ViewGroup`, causing class verification to fail at app startup.

The patch now captures lifecycle arguments at method entry, before the app reuses parameter registers:

- Full Player setup calls `attachAfter(p1)`; the extension posts overlay creation so it runs after the original setup method finishes adding its views.
- Full Player teardown calls `detach(p1)` at method entry, while `p1` still contains the original container.
- Lyrics-loaded callback stores `p3` at method entry, before that parameter register can be reused by the callback body.
- Metadata callback already captured `p1` at method entry.

This change addresses the observed VerifyError. It still requires a fresh build and on-device testing; it does not prove that the separate Universal Morphe Clone App issue has the same cause.


## Experimental Mini Player glass patch

A separate opt-in patch, `Mini Player Liquid Glass`, has been added using the verified Mini Player setup fingerprint:

- Controller: `Lcom/samsung/android/app/music/player/miniplayer/e;`
- Scene setup: `d(ViewGroup, analyticsObject):void`
- The controller's field `j` is the outer scene `ViewGroup`; field `k` is the inflated Mini Player view returned by the layout-inflation path.
- The patch passes the controller instance at method entry. The extension reflects field `k` and styles that view rather than applying a background to the outer host.
- The translucent glass colour is sampled from the largest visible artwork `ImageView` in the Mini Player view; the same treatment is reused for the inline-lyrics card.
- Patch is opt-in (`default = false`) and has not yet been tested on-device. Verify it does not replace required touch feedback, clipping, or the mini-player's existing rounded shape before marking it stable.
