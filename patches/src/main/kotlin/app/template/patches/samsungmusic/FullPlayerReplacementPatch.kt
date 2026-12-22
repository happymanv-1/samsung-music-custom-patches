package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val FULL_PLAYER_REPLACEMENT_EXTENSION =
    "Lapp/template/extension/FullPlayerReplacementExtension;"

/**
 * Replaces the native Full Player content area while preserving Samsung's real
 * action views, SeekBar, controller, playback engine, media session and lyrics.
 *
 * The native top toolbar is not replaced. The extension moves the original
 * queue/favorite/playlist/transport controls and SeekBar into the new layout,
 * so their original listeners and state remain authoritative.
 */
@Suppress("unused")
val fullPlayerReplacementPatch = patch(
    name = "Full Player replacement",
    description = "Replaces the Full Player content area with a clean artwork, metadata, synced-lyrics, actions, seek and transport layout. Keeps Samsung's native top toolbar, actual action Views, SeekBar listeners, playback controller, queue and lyrics lifecycle.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(nowPlayingRefinementPatch)
    dependsOn(inlineSyncedLyricsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->onTrackChanged(Ljava/lang/Object;)V"
        )

        FullPlayerPlaybackStateChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->onPlaybackStateChanged(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->detach(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->release(Ljava/lang/Object;)V"
        )
    }
}
