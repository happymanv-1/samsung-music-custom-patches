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
    description = "Logs the Full Player lifecycle, bounded native View hierarchy, WindowInsets and native control state without changing the player UI or playback behaviour.",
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
                "invoke-static { }, $FULL_PLAYER_DIAG_CLASS->onCreateExit()V"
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
                "invoke-static { }, $FULL_PLAYER_DIAG_CLASS->onMetadataExit()V"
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
                "invoke-static { }, $FULL_PLAYER_DIAG_CLASS->onDetachExit()V"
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
                "invoke-static { }, $FULL_PLAYER_DIAG_CLASS->onReleaseExit()V"
            )
        }
    }
}
