# Samsung Music 16.2.46.0 — Reverse-engineering notes

## Known target metadata

| Field | Value | Confidence |
|---|---|---|
| Package | `com.sec.android.app.music` | Previously reported; verify from supplied APK |
| Version name | `16.2.46.0` | User-provided target |
| Version code | `1624600200` | Previously reported; verify from supplied APK |

## Required APK verification

- [ ] Obtain the exact unmodified Samsung Music 16.2.46.0 APK.
- [ ] Record SHA-256, package, version name/code, min SDK, target SDK, and APK split/ABI details.
- [ ] Enumerate DEX files and package/class names.
- [ ] Map the mini-player view hierarchy and its bind/update lifecycle.
- [ ] Map Now Playing view hierarchy and artwork/background rendering.
- [ ] Trace existing lyrics loading, parsing, timing model, and current-line updates.
- [ ] Identify safe method fingerprints and confirm them against bytecode.
- [ ] Build and test a minimal reversible patch before adding visual changes.

## Implementation constraints

Do not add speculative fingerprints or hooks. A class/method name mentioned in notes or inferred from decompiler output is not sufficient evidence by itself. Each hook needs a stable fingerprint and a documented reason for matching.

Prefer Samsung Music's own synchronized-lyrics data and playback position callbacks when technically possible. A third-party lyrics provider is a separate feature and must not be assumed to exist or to be legally redistributable.

## Current state

No Samsung Music runtime fingerprint or hook has been verified in this repository yet.
