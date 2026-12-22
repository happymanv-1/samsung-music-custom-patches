package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC
import com.android.tools.smali.dexlib2.Opcode

private const val FULL_PLAYER_DIAG_CLASS = "Lapp/template/extension/FullPlayerDiag;"

/**
 * Read-only Full Player diagnostics for Samsung Music 16.2.46.0.
 *
 * This optional patch records lifecycle boundaries, the native View hierarchy,
 * root WindowInsets and the nine known player controls. It does not alter UI,
 * click listeners, playback state, lyrics or native layout behaviour.
 */
@Suppress("unused")
val fullPlayerDiagnosticsPatch = patch(
    name = "Full Player diagnostics (read-only)",
    description = "Read-only diagnostics for Samsung Music 16.2.46.0. Records entry/exit of the native Full Player create, metadata, detach and release methods and correlates them with the album/title/artist/lyrics motion probe using a shared session ID, controller identity and uptime clock. Distinguishes the outer ContentFrameLayout scene host from the native controller_root (resource ID 0x7f0b01b7), logs the geometry and insets of both, and checks queue, favorite, playlist, shuffle, previous, play/pause, next, repeat and seek controls only inside controller_root so duplicate Mini Player IDs cannot contaminate the results. Captures a bounded native View-tree dump (maximum depth 6 and 300 nodes) only when its class/ID/visibility/child-count structure changes. Does not install inset or layout listeners, replace native listeners, create/hide/reparent views, synthesize clicks or touches, or alter playback, seeking, queue, lyrics, favorites or playlists. Use to validate the controller_root lifecycle and measurements before implementing the Full Player content replacement.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_DIAG_CLASS->onCreateEnter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )
        val createReturns = FullPlayerCreateUiFingerprint.method.implementation?.instructions
            ?.mapIndexedNotNull { index, instruction ->
                if (instruction.opcode == Opcode.RETURN_VOID) index else null
            } ?: error("FullPlayer.k.d() has no implementation")
        check(createReturns.isNotEmpty()) { "FullPlayer.k.d() has no RETURN_VOID" }
        createReturns.asReversed().forEach { index ->
            FullPlayerCreateUiFingerprint.method.addInstructions(
                index,
                "invoke-static {}, $FULL_PLAYER_DIAG_CLASS->onCreateExit()V"
            )
        }

        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_DIAG_CLASS->onMetadataEnter(Ljava/lang/Object;)V"
        )
        val metadataReturns = FullPlayerMetadataChangedFingerprint.method.implementation?.instructions
            ?.mapIndexedNotNull { index, instruction ->
                if (instruction.opcode == Opcode.RETURN_VOID) index else null
            } ?: error("FullPlayer.k.m() has no implementation")
        check(metadataReturns.isNotEmpty()) { "FullPlayer.k.m() has no RETURN_VOID" }
        metadataReturns.asReversed().forEach { index ->
            FullPlayerMetadataChangedFingerprint.method.addInstructions(
                index,
                "invoke-static {}, $FULL_PLAYER_DIAG_CLASS->onMetadataExit()V"
            )
        }

        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_DIAG_CLASS->onDetachEnter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )
        val detachReturns = FullPlayerDetachFingerprint.method.implementation?.instructions
            ?.mapIndexedNotNull { index, instruction ->
                if (instruction.opcode == Opcode.RETURN_VOID) index else null
            } ?: error("FullPlayer.k.j() has no implementation")
        check(detachReturns.isNotEmpty()) { "FullPlayer.k.j() has no RETURN_VOID" }
        detachReturns.asReversed().forEach { index ->
            FullPlayerDetachFingerprint.method.addInstructions(
                index,
                "invoke-static {}, $FULL_PLAYER_DIAG_CLASS->onDetachExit()V"
            )
        }

        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_DIAG_CLASS->onReleaseEnter(Ljava/lang/Object;)V"
        )
        val releaseReturns = FullPlayerReleaseFingerprint.method.implementation?.instructions
            ?.mapIndexedNotNull { index, instruction ->
                if (instruction.opcode == Opcode.RETURN_VOID) index else null
            } ?: error("FullPlayer.k.release() has no implementation")
        check(releaseReturns.isNotEmpty()) { "FullPlayer.k.release() has no RETURN_VOID" }
        releaseReturns.asReversed().forEach { index ->
            FullPlayerReleaseFingerprint.method.addInstructions(
                index,
                "invoke-static {}, $FULL_PLAYER_DIAG_CLASS->onReleaseExit()V"
            )
        }
    }
}
