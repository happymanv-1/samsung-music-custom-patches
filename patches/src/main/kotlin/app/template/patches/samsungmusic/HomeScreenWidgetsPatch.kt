package app.template.patches.samsungmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourcePatch
import app.template.patches.shared.Constants.SAMSUNG_MUSIC
import org.w3c.dom.Element

private const val HOME_WIDGETS_EXTENSION =
    "Lapp/template/extension/HomeScreenWidgetsExtension;"
private const val INLINE_LYRICS_EXTENSION =
    "Lapp/template/extension/InlineLyricsExtension;"

/**
 * The .mpe format contributes extension DEX files only. Home-screen widget
 * resources and component declarations therefore have to be injected into the
 * APK being patched, not left in the extension module's AndroidManifest/res.
 */
private object HomeScreenWidgetResourceFiles {
    private val classLoader = HomeScreenWidgetResourceFiles::class.java.classLoader
    private val files = listOf(
        "layout/hm_widget_glass_pair_compact.xml",
        "layout/hm_widget_glass_pair_medium.xml",
        "layout/hm_widget_lyrics_glass.xml",
        "layout/hm_widget_vinyl_glass.xml",
        "drawable/hm_widget_play_pill.xml",
        "drawable/hm_widget_badge.xml",
        "drawable/hm_widget_tonearm.xml",
        "drawable/hm_widget_preview_pair.xml",
        "drawable/hm_widget_preview_lyrics.xml",
        "drawable/hm_widget_preview_vinyl.xml",
        "xml/hm_widget_glass_pair_info.xml",
        "xml/hm_widget_lyrics_glass_info.xml",
        "xml/hm_widget_vinyl_glass_info.xml"
    )

    fun installIntoTargetApk() {
        for (relativePath in files) {
            val bundledPath = "homewidgets/res/$relativePath"
            val input = classLoader.getResourceAsStream(bundledPath)
                ?: throw PatchException("Missing bundled Home Screen Widget resource: $bundledPath")
            val target = resourceFile("res/$relativePath", copy = false)
            target.parentFile.mkdirs()
            input.use { stream -> target.writeBytes(stream.readBytes()) }
        }
    }
}

private data class HomeWidgetProviderDeclaration(
    val className: String,
    val label: String,
    val providerXml: String
)

private val homeScreenWidgetsManifestPatch = resourcePatch {
    execute {
        HomeScreenWidgetResourceFiles.installIntoTargetApk()

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("Samsung Music AndroidManifest.xml has no application element")

            val providers = listOf(
                HomeWidgetProviderDeclaration(
                    "org.ungoogled.samsungmusic.widget.GlassPairWidgetProvider",
                    "Samsung Glass Pair",
                    "@xml/hm_widget_glass_pair_info"
                ),
                HomeWidgetProviderDeclaration(
                    "org.ungoogled.samsungmusic.widget.LyricsGlassWidgetProvider",
                    "Lyrics Glass Widget",
                    "@xml/hm_widget_lyrics_glass_info"
                ),
                HomeWidgetProviderDeclaration(
                    "org.ungoogled.samsungmusic.widget.VinylGlassWidgetProvider",
                    "Vinyl Retro Glass",
                    "@xml/hm_widget_vinyl_glass_info"
                )
            )

            for (provider in providers) {
                val receiver = findDirectChild(application, "receiver", provider.className)
                    ?: manifest.createElement("receiver").also(application::appendChild)

                receiver.setAttribute("android:name", provider.className)
                receiver.setAttribute("android:exported", "true")
                receiver.setAttribute("android:label", provider.label)

                var filter = directChildren(receiver, "intent-filter").firstOrNull()
                if (filter == null) {
                    filter = manifest.createElement("intent-filter")
                    receiver.appendChild(filter)
                }

                val hasUpdateAction = (0 until filter.getElementsByTagName("action").length)
                    .any { index ->
                        val action = filter.getElementsByTagName("action").item(index) as Element
                        action.getAttribute("android:name") ==
                            "android.appwidget.action.APPWIDGET_UPDATE"
                    }
                if (!hasUpdateAction) {
                    filter.appendChild(manifest.createElement("action").apply {
                        setAttribute("android:name", "android.appwidget.action.APPWIDGET_UPDATE")
                    })
                }

                val providerMetadata = (0 until receiver.getElementsByTagName("meta-data").length)
                    .map { receiver.getElementsByTagName("meta-data").item(it) as Element }
                    .firstOrNull {
                        it.getAttribute("android:name") == "android.appwidget.provider"
                    } ?: manifest.createElement("meta-data").also(receiver::appendChild)

                providerMetadata.setAttribute("android:name", "android.appwidget.provider")
                providerMetadata.setAttribute("android:resource", provider.providerXml)
            }

            // Explicit widget-control PendingIntents target this internal receiver.
            val actionReceiverClass = "org.ungoogled.samsungmusic.widget.WidgetActionReceiver"
            val actionReceiver = findDirectChild(
                application, "receiver", actionReceiverClass
            ) ?: manifest.createElement("receiver").also(application::appendChild)
            actionReceiver.setAttribute("android:name", actionReceiverClass)
            actionReceiver.setAttribute("android:exported", "false")

            // The progress view launches this internal Activity from a user tap.
            // It hosts a real SeekBar because launcher RemoteViews cannot forward
            // continuous drag coordinates to the target app.
            val seekActivityClass =
                "org.ungoogled.samsungmusic.widget.WidgetSeekActivity"
            val seekActivity = findDirectChild(
                application, "activity", seekActivityClass
            ) ?: manifest.createElement("activity").also(application::appendChild)
            seekActivity.setAttribute("android:name", seekActivityClass)
            seekActivity.setAttribute("android:exported", "false")
            seekActivity.setAttribute(
                "android:theme", "@android:style/Theme.Material.Dialog.Alert"
            )
            seekActivity.setAttribute("android:excludeFromRecents", "true")

        }
    }
}

private fun directChildren(parent: Element, tagName: String): List<Element> {
    val result = ArrayList<Element>()
    for (index in 0 until parent.childNodes.length) {
        val child = parent.childNodes.item(index)
        if (child is Element && child.tagName == tagName) result += child
    }
    return result
}

private fun findDirectChild(
    parent: Element,
    tagName: String,
    androidName: String
): Element? = directChildren(parent, tagName).firstOrNull {
    it.getAttribute("android:name") == androidName
}

/**
 * Adds three independent Android home-screen widgets. All provider classes,
 * RemoteViews layouts and provider XML are installed into Samsung Music's APK;
 * the extension contributes runtime code only.
 */
@Suppress("unused")
val homeScreenWidgetsPatch = patch(
    name = "Home Screen Widgets",
    description = "EXPERIMENTAL — temporarily disabled by default until playback synchronization, action receiver registration, and launcher layout compatibility are validated.",
    default = false
) {
    compatibleWith(SAMSUNG_MUSIC)
    dependsOn(homeScreenWidgetsManifestPatch)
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
