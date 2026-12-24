package app.template.patches.samsungmusic

import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

/**
 * One opt-in bundle for the complete Aurora Glass visual experience.
 *
 * The feature-specific patches remain independently testable, while this
 * aggregate patch selects all of them together so the user does not have to
 * guess which visual pieces must be enabled.
 */
@Suppress("unused")
val auroraGlassExperiencePatch = patch(
    name = "Aurora Glass experience",
    description = "Applies the static blurred album-art background, floating Library actions, refined My Music tabs, native album-art layout, circular seek thumb, glass transport capsule, expandable lyrics capsule, Mini Player glass and optional slow movement (off by default).",
    default = true
) {
    compatibleWith(SAMSUNG_MUSIC)

    dependsOn(libraryThemeRefinementPatch)
    dependsOn(nowPlayingRefinementPatch)
    dependsOn(fullPlayerLayoutRefinementPatch)
    dependsOn(inlineSyncedLyricsPatch)
    dependsOn(miniPlayerGlassPatch)

    // This aggregate patch exists to expose one clear selection in Morphe
    // Manager. All runtime hooks and dependencies stay in their verified,
    // individually reviewable feature patches.
    execute { }
}
