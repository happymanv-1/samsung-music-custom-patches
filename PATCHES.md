# Patches

> Generated from `patches-list.json` — **v1.0.0-dev.50** (`dev`) · **8 patches** across **1 app** · back to [README](README.md)

---

## Samsung Music (com.sec.android.app.music)

**Supported versions:** `16.2.46.0`

| Patch | Details |
|---|---|
| **Aurora Glass experience** | Applies the static blurred album-art background, floating Library actions, refined My Music tabs, native album-art layout, circular seek thumb, glass transport capsule, expandable lyrics capsule, Mini Player glass and optional slow movement (off by default). |
| **Full Player diagnostics (read-only)** | Read-only diagnostics for Samsung Music 16.2.46.0. Records entry/exit of the native Full Player create, metadata, detach and release methods and correlates them with the album/title/artist/lyrics motion probe using a shared session ID, controller identity and uptime clock. Distinguishes the outer ContentFrameLayout scene host from the native controller_root (resource ID 0x7f0b01b7), logs the geometry and insets of both, and checks queue, favorite, playlist, shuffle, previous, play/pause, next, repeat and seek controls only inside controller_root so duplicate Mini Player IDs cannot contaminate the results. Captures a bounded native View-tree dump (maximum depth 6 and 300 nodes) only when its class/ID/visibility/child-count structure changes. Does not install inset or layout listeners, replace native listeners, create/hide/reparent views, synthesize clicks or touches, or alter playback, seeking, queue, lyrics, favorites or playlists. Use to validate the controller_root lifecycle and measurements before implementing the Full Player content replacement. |
| **Full Player layout refinement** | Places one compact glass capsule behind the measured native transport row without changing button sizes, positions, or click behaviour. |
| **Full Player replacement** | Replaces the Full Player content area with a clean artwork, metadata, synced-lyrics, actions, seek and transport layout. Keeps Samsung's native top toolbar, actual action Views, SeekBar listeners, playback controller, queue and lyrics lifecycle. |
| **Inline synchronized lyrics** | Displays synchronized or plain lyrics inside Now Playing and opens a separate live-synced lyrics screen when tapped. |
| **Library theme refinement** | Adds softly rounded artwork and clearer active My Music tab typography without changing native row bounds or touch targets. |
| **Mini Player Liquid Glass** | Applies a restrained artwork-tinted glass surface to the native Mini Player and restores its original appearance when the scene closes. |
| **Now Playing refinement** | Adds artwork-tinted seek feedback, soft rounded album artwork, and subtle native control ripples. |

---
