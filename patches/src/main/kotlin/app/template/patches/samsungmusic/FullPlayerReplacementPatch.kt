package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC
import com.android.tools.smali.dexlib2.Opcode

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
    default = true
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(inlineSyncedLyricsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        val createReturns = FullPlayerCreateUiFingerprint.method.implementation?.instructions
            ?.mapIndexedNotNull { index, instruction ->
                if (instruction.opcode == Opcode.RETURN_VOID) index else null
            } ?: error("FullPlayer.k.d() has no implementation")
        check(createReturns.isNotEmpty()) { "FullPlayer.k.d() has no RETURN_VOID" }
        createReturns.asReversed().forEach { index ->
            FullPlayerCreateUiFingerprint.method.addInstructions(
                index,
                "invoke-static { p0, p1 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->onCreateExit(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
            )
        }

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
