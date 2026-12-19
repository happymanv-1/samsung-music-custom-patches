package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val EXTENSION_CLASS = "Lapp/template/extension/InlineLyricsExtension;"

/**
 * Adds a translucent, artwork-tinted glass surface to Samsung Music's Mini Player.
 *
 * The hook passes the controller instance; the extension styles its inflated
 * Mini Player view (field k), not the outer scene container.
 */
@Suppress("unused")
val miniPlayerGlassPatch = patch(
    name = "Mini Player Liquid Glass",
    description = "Applies a translucent, track-tinted glass surface to the Mini Player.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        MiniPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->styleMiniPlayer(Ljava/lang/Object;)V"
        )
    }
}
