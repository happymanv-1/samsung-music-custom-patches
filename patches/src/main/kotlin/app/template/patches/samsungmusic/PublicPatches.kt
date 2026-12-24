package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC

private const val EXTENSION_CLASS = "Lapp/template/extension/InlineLyricsExtension;"
private const val FULL_PLAYER_REPLACEMENT_EXTENSION =
    "Lapp/template/extension/FullPlayerReplacementExtension;"
private const val FULL_PLAYER_LAYOUT_EXTENSION =
    "Lapp/template/extension/FullPlayerLayoutRefinementExtension;"
private const val NOW_PLAYING_EXTENSION =
    "Lapp/template/extension/NowPlayingRefinementExtension;"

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
private val inlineSyncedLyricsPatch = patch(
    name = "Inline synchronized lyrics",
    description = "Displays synchronized or plain lyrics inside Now Playing and opens a separate live-synced lyrics screen when the lyrics capsule is tapped. Album-art taps retain Samsung's stock behavior.",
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

        // Observe native playback-state transitions for read-only album/metadata motion diagnostics.
        FullPlayerPlaybackStateChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onPlaybackStateChanged(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        // Capture the generic lyric model; the extension handles both timed and untimed models.
        SyncedLyricsLoadedFingerprint.method.addInstructions(
            0,
            "invoke-static { p3 }, $EXTENSION_CLASS->setLyrics(Ljava/lang/Object;)V"
        )

        // Close the extension-owned lyrics Dialog and remove its inline card at Full Player teardown.
        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onFullPlayerSceneDetaching(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        // release() is the final controller-disposal boundary.
        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onFullPlayerReleased(Ljava/lang/Object;)V"
        )



    }
}

@Suppress("unused")
private val fullPlayerReplacementPatch = patch(
    name = "Full Player replacement",
    description = "Replaces the Full Player content area with a clean artwork, metadata, synced-lyrics, actions, seek and transport layout. Keeps Samsung's native top toolbar, every original action View and the OEM SeekBar in their original parents; independent controls mirror state and forward clicks/seeks to the native views.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(inlineSyncedLyricsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        // Exact target for Samsung Music 16.2.46.0:
        // FullPlayer.k.d(ViewGroup, SamsungAnalytics) with p0=this and p1=sceneHost.
        // attachAfter() emits SMusicFP/HOOK_FIRED before attempting any view lookup.
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->onMetadata(Ljava/lang/Object;Ljava/lang/Object;)V
                invoke-static { p0 }, $FULL_PLAYER_REPLACEMENT_EXTENSION->onTrackChanged(Ljava/lang/Object;)V
            """.trimIndent()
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

@Suppress("unused")
private val fullPlayerLayoutRefinementPatch = patch(
    name = "Full Player layout refinement",
    description = "Places one compact glass capsule behind the measured native transport row without changing button sizes, positions, or click behaviour.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_LAYOUT_EXTENSION->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_LAYOUT_EXTENSION->onTrackChanged(Ljava/lang/Object;)V"
        )

        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $FULL_PLAYER_LAYOUT_EXTENSION->detach(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $FULL_PLAYER_LAYOUT_EXTENSION->release(Ljava/lang/Object;)V"
        )
    }
}

@Suppress("unused")
private val nowPlayingRefinementPatch = patch(
    name = "Now Playing refinement",
    description = "Adds artwork-tinted seek feedback, soft rounded album artwork, and subtle native control ripples.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        // Capture the original Full Player and host before Samsung finishes scene creation.
        FullPlayerCreateUiFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $NOW_PLAYING_EXTENSION->attachAfter(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        // Refresh the artwork-derived accent after a track's metadata starts changing.
        FullPlayerMetadataChangedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $NOW_PLAYING_EXTENSION->onTrackChanged(Ljava/lang/Object;)V"
        )

        // Restore the exact native view appearance as the Full Player scene is detached.
        FullPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $NOW_PLAYING_EXTENSION->detach(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )

        // Final cleanup fallback for controller disposal.
        FullPlayerReleaseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $NOW_PLAYING_EXTENSION->release(Ljava/lang/Object;)V"
        )
    }
}

/**
 * Adds an artwork-tinted, adjustable Liquid Glass surface to the Mini Player.
 */
@Suppress("unused")
val miniPlayerGlassPatch = patch(
    name = "Mini Player Liquid Glass",
    description = "Adds a subtle artwork-tinted frosted glass style to the floating Mini Player.",
    default = true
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

        // Restore Samsung's original Mini Player background and clipping before scene teardown.
        MiniPlayerDetachFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onMiniPlayerSceneDetaching(Ljava/lang/Object;Landroid/view/ViewGroup;)V"
        )
    }
}

private const val LIBRARY_THEME_EXTENSION =
    "Lapp/template/extension/LibraryThemeRefinementExtension;"

/**
 * Adds the Library Theme row to the existing Happy Man settings category.
 * Kept as an unnamed dependency so it is bundled with Library refinement.
 */
private val happyManLibraryThemeSettingsPatch = patch(default = false) {
    compatibleWith(SAMSUNG_MUSIC)
    extendWith("extensions/extension.mpe")

    execute {
        MusicSettingsOnViewCreatedFingerprint.method.addInstructions(
            0,
            "invoke-static { p0, p1 }, $LIBRARY_THEME_EXTENSION->installThemeSettingsEntry(Ljava/lang/Object;Landroid/view/View;)V"
        )

        MusicSettingsPreferenceClickFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $LIBRARY_THEME_EXTENSION->onThemePreferenceClicked(Ljava/lang/Object;Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :happy_man_theme_continue
                const/4 v0, 0x1
                return v0
                :happy_man_theme_continue
            """.trimIndent()
        )
    }
}

/**
 * Adds restrained artwork clipping and clearer active-tab typography to Samsung Music's native My Music library.
 *
 * The native list/grid adapters, row layouts, selection controls, popup actions,
 * and navigation remain unchanged. The extension adds reversible artwork clipping
 * and selected-tab typography only; it does not change item bounds or touch targets.
 */
@Suppress("unused")
private val libraryThemeRefinementPatch = patch(
    name = "Library theme refinement",
    description = "Internal Library theme implementation.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(happyManLibraryThemeSettingsPatch)
    extendWith("extensions/extension.mpe")

    execute {
        // x0(View, Bundle, boolean) is the verified My Music view-setup method.
        // Capture the root View immediately; runtime styling is deferred until layout.
        MyMusicTabViewSetupFingerprint.method.addInstructions(
            0,
            "invoke-static { p1 }, $LIBRARY_THEME_EXTENSION->attach(Landroid/view/View;)V"
        )
    }
}

@Suppress("unused")
val redesignedFullPlayerPatch = patch(
    name = "Redesigned Full Player",
    description = "Modern Full Player with dynamic album-art colors, synced inline lyrics, floating hearts animation, and rounded glass controls.",
    default = true
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(fullPlayerReplacementPatch)
    dependsOn(fullPlayerLayoutRefinementPatch)
    dependsOn(nowPlayingRefinementPatch)
    execute { }
}

@Suppress("unused")
val dynamicLibraryThemePatch = patch(
    name = "Dynamic Library Theme",
    description = "Calm artwork-tinted matte Library cards with a Theme picker and live preview inside Happy Man settings.",
    default = true
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(libraryThemeRefinementPatch)
    execute { }
}

