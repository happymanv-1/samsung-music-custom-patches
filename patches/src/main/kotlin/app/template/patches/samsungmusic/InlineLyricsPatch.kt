package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val EXTENSION_CLASS = "Lapp/template/extension/InlineLyricsExtension;"

@Suppress("unused")
val inlineSyncedLyricsPatch = patch(
    name = "Inline synchronized lyrics",
    description = "Displays the current synchronized lyric line on the Now Playing screen.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        // Preserve the original ViewGroup parameter before Samsung Music reuses p1
        // as a temporary register. The extension posts attach until the scene setup
        // method has returned, so the overlay is added above the completed UI.
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->attachAfter(Landroid/view/ViewGroup;)V"
        )

        // Capture the incoming metadata object before the app reuses its parameter register.
        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onMetadata(Ljava/lang/Object;)V"
        )

        // Capture the lyric model at method entry; p3 may be reused later in the callback.
        SyncedLyricsLoadedFingerprint.method.addInstructions(
            0,
            "invoke-static { p3 }, $EXTENSION_CLASS->setLyrics(Ljava/lang/Object;)V"
        )

        // The original ViewGroup is only guaranteed to remain in p1 at method entry.
        // Samsung Music overwrites this register during teardown (with a Boolean).
        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->detach(Landroid/view/ViewGroup;)V"
        )
    }
}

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
