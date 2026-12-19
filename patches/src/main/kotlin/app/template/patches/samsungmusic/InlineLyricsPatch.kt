package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC
import com.android.tools.smali.dexlib2.Opcode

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
        // Attach the overlay only after Samsung Music has attached the Full Player scene.
        val fullPlayerCreate = FullPlayerCreateUiFingerprint.method
        val fullPlayerCreateInstructions = fullPlayerCreate.implementation!!.instructions
        val fullPlayerCreateReturn = fullPlayerCreateInstructions.indexOfLast {
            it.opcode == Opcode.RETURN_VOID
        }
        check(fullPlayerCreateReturn >= 0) {
            "Samsung Music Full Player setup method has no RETURN_VOID instruction."
        }
        fullPlayerCreate.addInstructions(
            fullPlayerCreateReturn,
            "invoke-static { p1 }, $EXTENSION_CLASS->attach(Landroid/view/ViewGroup;)V"
        )

        // Clear only when the metadata track id changes; metadata callbacks may repeat.
        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onMetadata(Ljava/lang/Object;)V"
        )

        // The callback receives the app's own lyric model as its second parameter.
        // Store it after Samsung Music has finished configuring its LyricsView.
        val lyricsLoaded = SyncedLyricsLoadedFingerprint.method
        val lyricsLoadedInstructions = lyricsLoaded.implementation!!.instructions
        val lyricsLoadedReturn = lyricsLoadedInstructions.indexOfLast {
            it.opcode == Opcode.RETURN_VOID
        }
        check(lyricsLoadedReturn >= 0) {
            "Samsung Music lyrics-loaded callback has no RETURN_VOID instruction."
        }
        lyricsLoaded.addInstructions(
            lyricsLoadedReturn,
            "invoke-static { p3 }, $EXTENSION_CLASS->setLyrics(Ljava/lang/Object;)V"
        )

        // Stop the ticker and remove the overlay when the Full Player scene detaches.
        val fullPlayerDetach = FullPlayerDetachFingerprint.method
        val fullPlayerDetachInstructions = fullPlayerDetach.implementation!!.instructions
        val fullPlayerDetachReturn = fullPlayerDetachInstructions.indexOfLast {
            it.opcode == Opcode.RETURN_VOID
        }
        check(fullPlayerDetachReturn >= 0) {
            "Samsung Music Full Player teardown method has no RETURN_VOID instruction."
        }
        fullPlayerDetach.addInstructions(
            fullPlayerDetachReturn,
            "invoke-static { p1 }, $EXTENSION_CLASS->detach(Landroid/view/ViewGroup;)V"
        )
    }
}
