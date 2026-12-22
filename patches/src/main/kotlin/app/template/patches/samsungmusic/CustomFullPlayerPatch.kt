package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val CUSTOM_FULL_PLAYER_EXTENSION =
    "Lapp/template/extension/CustomFullPlayerExtension;"

/**
 * Replaces the visible Full Player surface while retaining Samsung's controller,
 * native actions, SeekBar callbacks, playback engine and media session.
 */
@Suppress("unused")
val customFullPlayerPatch = patch(
    name = "Custom Full Player",
    description = "Displays the George Wassouf glass-player layout using a custom surface while forwarding transport, queue, favorite, playlist and seek actions to Samsung Music's original controller.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(nowPlayingRefinementPatch)
    dependsOn(inlineSyncedLyricsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $CUSTOM_FULL_PLAYER_EXTENSION->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $CUSTOM_FULL_PLAYER_EXTENSION->onTrackChanged(Ljava/lang/Object;)V"
        )

        FullPlayerPlaybackStateChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $CUSTOM_FULL_PLAYER_EXTENSION->onPlaybackStateChanged(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $CUSTOM_FULL_PLAYER_EXTENSION->detach(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $CUSTOM_FULL_PLAYER_EXTENSION->release(Ljava/lang/Object;)V"
        )
    }
}
