package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val FULL_PLAYER_LAYOUT_EXTENSION =
    "Lapp/template/extension/FullPlayerLayoutRefinementExtension;"

/**
 * Adds a reversible, compact layout treatment to Samsung Music's native playback controls.
 *
 * The extension keeps every native control in its original ConstraintLayout chain and
 * refuses to resize the row unless its measured position is safely below the seek bar.
 * The independent lyrics overlay and all lyrics / playback / seek callbacks are untouched.
 */
@Suppress("unused")
val fullPlayerLayoutRefinementPatch = patch(
    name = "Full Player layout refinement",
    description = "Creates a balanced, artwork-tinted transport row with clearer play emphasis and safer spacing below the lyrics/seek area.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_LAYOUT_EXTENSION->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_LAYOUT_EXTENSION->onTrackChanged(Ljava/lang/Object;)V"
        )

        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_LAYOUT_EXTENSION->detach(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_LAYOUT_EXTENSION->release(Ljava/lang/Object;)V"
        )
    }
}
