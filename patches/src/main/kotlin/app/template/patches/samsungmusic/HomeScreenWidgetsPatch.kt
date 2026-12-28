package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val HOME_WIDGETS_EXTENSION =
    "Lapp/template/extension/HomeScreenWidgetsExtension;"
private const val INLINE_LYRICS_EXTENSION =
    "Lapp/template/extension/InlineLyricsExtension;"

/**
 * Adds three independent Android home-screen widgets without replacing or
 * modifying Samsung Music's stock AppWidget providers.
 *
 * Settings, provider updates, media controls, and lyrics are all injected from
 * this patch so the feature does not depend on the Full Player redesign patch.
 */
@Suppress("unused")
val homeScreenWidgetsPatch = patch(
    name = "Home Screen Widgets",
    description = "Adds three independently configurable home-screen widgets: Glass Pair, synchronized Lyrics Glass, and Vinyl Retro Glass.",
    default = true
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        MusicSettingsOnViewCreatedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $HOME_WIDGETS_EXTENSION->installSettingsEntry(Ljava/lang/Object;Landroid/view/View;)V"
        )

        MusicSettingsPreferenceClickFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $HOME_WIDGETS_EXTENSION->onPreferenceClicked(Ljava/lang/Object;Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :home_widgets_continue
                const/4 v0, 0x1
                return v0
                :home_widgets_continue
            """.trimIndent()
        )

        // Capture the data controller without attaching or changing any player views.
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $INLINE_LYRICS_EXTENSION->captureHomeWidgetController(Ljava/lang/Object;)V"
        )

        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $INLINE_LYRICS_EXTENSION->releaseHomeWidgetController(Ljava/lang/Object;)V"
        )

        // These hooks are owned by this patch, not by the optional redesigned player.
        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $INLINE_LYRICS_EXTENSION->onMetadata(Ljava/lang/Object;)V
                invoke-static { p1 }, $HOME_WIDGETS_EXTENSION->onMetadata(Ljava/lang/Object;)V
            """.trimIndent()
        )

        FullPlayerPlaybackStateChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $HOME_WIDGETS_EXTENSION->onPlaybackStateChanged(Ljava/lang/Object;)V"
        )

        SyncedLyricsLoadedFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p3 }, $INLINE_LYRICS_EXTENSION->setLyrics(Ljava/lang/Object;)V
                invoke-static { p3 }, $HOME_WIDGETS_EXTENSION->onLyricsLoaded(Ljava/lang/Object;)V
            """.trimIndent()
        )
    }
}
