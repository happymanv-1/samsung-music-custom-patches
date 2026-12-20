package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val EXTENSION_CLASS = "Lapp/template/extension/InlineLyricsExtension;"

/**
 * Adds the Happy Man Patches entry to Samsung Music's existing Settings screen.
 * This dependency is intentionally unnamed so it is bundled with the two public
 * visual patches, rather than appearing as a separate patch in Morphe Manager.
 */
private val happyManSettingsPatch = patch(default = false) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        MusicSettingsOnViewCreatedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->installSettingsEntry(Ljava/lang/Object;Landroid/view/View;)V"
        )

        MusicSettingsPreferenceClickFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $EXTENSION_CLASS->onPreferenceClicked(Ljava/lang/Object;Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :happy_man_continue
                const/4 v0, 0x1
                return v0
                :happy_man_continue
            """.trimIndent()
        )

    }
}

@Suppress("unused")
val inlineSyncedLyricsPatch = patch(
    name = "Inline synchronized lyrics",
    description = "Displays synchronized or plain lyrics inside Now Playing and opens Samsung Music's native lyrics view when tapped.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(happyManSettingsPatch)

    execute {
        // Preserve the original controller and ViewGroup before Samsung Music reuses p1.
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        // Capture the incoming metadata object before the app reuses its parameter register.
        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onMetadata(Ljava/lang/Object;)V"
        )

        // Capture the generic lyric model; the extension handles both timed and untimed models.
        SyncedLyricsLoadedFingerprint.method.addInstructions(
            0,
            "invoke-static { p3 }, $EXTENSION_CLASS->setLyrics(Ljava/lang/Object;)V"
        )

        AlbumViewArtworkBoundFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->blockAlbumViewHolder(Ljava/lang/Object;)V"
        )

        // Use p0 (the Full Player controller), not p1 (a reused ViewGroup register).
        // This avoids the register-type VerifyError previously seen on Android 17.
        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->detachActive(Ljava/lang/Object;)V"
        )
    }
}

/**
 * Adds an artwork-tinted, adjustable Liquid Glass surface to the Mini Player.
 */
@Suppress("unused")
val miniPlayerGlassPatch = patch(
    name = "Mini Player Liquid Glass",
    description = "Applies a translucent, track-tinted glass surface to the Mini Player.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(happyManSettingsPatch)

    execute {
        MiniPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->styleMiniPlayer(Ljava/lang/Object;)V"
        )

        // Refresh the tint when Samsung Music starts loading another album artwork.
        MiniPlayerAlbumUpdatedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onMiniPlayerAlbumUpdated(Ljava/lang/Object;)V"
        )
    }
}
