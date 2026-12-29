package app.template.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RemoteViews;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.util.Base64;
import android.util.TypedValue;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;

import org.ungoogled.samsungmusic.widget.GlassPairWidgetProvider;
import org.ungoogled.samsungmusic.widget.LyricsGlassWidgetProvider;
import org.ungoogled.samsungmusic.widget.VinylGlassWidgetProvider;
import org.ungoogled.samsungmusic.widget.WidgetActionReceiver;
import org.ungoogled.samsungmusic.widget.WidgetSeekActivity;

/**
 * Independent Home Screen Widgets runtime for Samsung Music 16.2.46.0.
 *
 * The widget surface uses Android RemoteViews only. No One UI or Samsung
 * proprietary view classes are referenced by the widget host-facing layouts.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class HomeScreenWidgetsExtension {
    private static final String TAG = "HappyManWidgets";
    private static final String PREFS = "happyman_patches";
    private static final String CATEGORY_KEY = "happy_man_category";
    private static final String ENTRY_KEY = "home_screen_widgets";
    private static final String MUSIC_PACKAGE = "com.sec.android.app.music";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static final int TYPE_PAIR = 1;
    public static final int TYPE_LYRICS = 2;
    public static final int TYPE_VINYL = 3;

    private static final String[] PAIR_THEMES = {
        "Frosted Dark Glass", "Clear Liquid Glass", "Dynamic Album Tint", "Monochrome Matte"
    };
    private static final String[] LYRICS_THEMES = {
        "Cinema Dim Glass", "Dynamic Lyric Glow", "OLED Pitch Glass", "Soft Editorial Light"
    };
    private static final String[] VINYL_THEMES = {
        "Classic Vinyl Smoke", "Champagne Gold Trim", "Dynamic Sleeve Match", "Minimal Ring Glass"
    };

    private static volatile String currentTitle = "Nothing playing";
    private static volatile String currentArtist = "Open Samsung Music to start playback";
    private static volatile long durationMs;
    private static volatile boolean isPlaying;
    private static volatile Bitmap artworkBitmap;
    private static volatile boolean cachedTrackRestored;
    private static volatile int artworkAccent = Color.rgb(80, 104, 126);
    private static boolean tickerScheduled;
    private static volatile long rotationEpochMs;
    private static volatile MediaController activeMediaController;
    private static volatile PlaybackState mediaPlaybackState;
    private static volatile String currentTrackKey = "";
    private static volatile String lastPersistedLyricsSignature = "";
    private static volatile boolean widgetPreviewsAttempted;
    private static boolean sessionPollScheduled;
    private static SharedPreferences observedPreferences;
    private static final SharedPreferences.OnSharedPreferenceChangeListener WIDGET_PREFS_LISTENER =
        (preferences, changedKey) -> {
            if (changedKey == null || !(changedKey.startsWith("widget_pair_")
                || changedKey.startsWith("widget_lyrics_")
                || changedKey.startsWith("widget_vinyl_"))) return;
            clearSurfaceCache();
            Context current = AppContextHolder.get();
            if (current != null) MAIN.post(() -> updateAll(current));
        };

    private static final Map<String, Bitmap> SURFACE_CACHE = new HashMap<>();
    private static final Map<String, Integer> APP_RESOURCE_IDS = new HashMap<>();
    private static Bitmap vinylDiscBitmap;

    private HomeScreenWidgetsExtension() {}

    // ---------------------------------------------------------------------
    // Happy Man Settings entry
    // ---------------------------------------------------------------------

    public static void installSettingsEntry(Object fragment, View anchor) {
        if (fragment == null || anchor == null) return;
        Context context = anchor.getContext();
        MAIN.postDelayed(() -> tryInstallSettingsEntry(fragment, context, 0), 420L);
    }

    private static void tryInstallSettingsEntry(Object fragment, Context context, int attempt) {
        try {
            Object stateHolder = readField(fragment, "b");
            Object screen = readField(stateHolder, "g");
            if (screen == null) {
                retrySettingsEntry(fragment, context, attempt);
                return;
            }

            Class<?> preferenceClass = Class.forName("androidx.preference.Preference");
            Object category = invokePreference(screen, "H",
                new Class<?>[] { CharSequence.class }, CATEGORY_KEY);
            if (category == null) {
                Class<?> categoryClass = Class.forName("androidx.preference.PreferenceCategory");
                category = categoryClass.getConstructor(Context.class).newInstance(context);
                writeField(category, "l", CATEGORY_KEY);
                writeField(category, "h", "Happy Man");
                writeField(category, "g", Integer.MAX_VALUE - 100);
                invokePreference(screen, "G", new Class<?>[] { preferenceClass }, category);
            }

            Object entry = invokePreference(screen, "H",
                new Class<?>[] { CharSequence.class }, ENTRY_KEY);
            if (entry == null) {
                entry = preferenceClass.getConstructor(Context.class).newInstance(context);
                writeField(entry, "l", ENTRY_KEY);
                writeField(entry, "h", "Home Screen Widgets");
                writeField(entry, "i",
                    "Configure Samsung Glass Pair, Lyrics Glass and Vinyl Retro widgets.");
                writeField(entry, "g", Integer.MAX_VALUE - 97);
                invokePreference(category, "G", new Class<?>[] { preferenceClass }, entry);
            }
            Log.i(TAG, "Home Screen Widgets settings entry installed");
        } catch (Throwable error) {
            Log.e(TAG, "Could not install Home Screen Widgets settings entry", error);
            retrySettingsEntry(fragment, context, attempt);
        }
    }

    private static void retrySettingsEntry(Object fragment, Context context, int attempt) {
        if (attempt < 10) {
            MAIN.postDelayed(() -> tryInstallSettingsEntry(fragment, context, attempt + 1), 300L);
        }
    }

    public static boolean onPreferenceClicked(Object fragment, Object preference) {
        if (fragment == null || preference == null) return false;
        try {
            Object key = readField(preference, "l");
            if (!ENTRY_KEY.equals(key)) return false;
            Context context = (Context) readField(preference, "a");
            if (context == null) return false;
            showWidgetsManager(context);
            return true;
        } catch (Throwable error) {
            Log.e(TAG, "Widgets Manager click failed; forwarding to Samsung", error);
            return false;
        }
    }

    private static void showWidgetsManager(Context context) {
        new AlertDialog.Builder(context)
            .setTitle("Home Screen Widgets")
            .setItems(new String[] {
                "Samsung Glass Pair  ·  4×1 / 4×2",
                "Lyrics Glass Widget  ·  4×2",
                "Vinyl Retro Glass  ·  4×2"
            }, (dialog, which) -> showWidgetSettings(context, which + 1))
            .setNegativeButton("Close", null)
            .show();
    }

    private static void showWidgetSettings(Context context, int type) {
        registerContext(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String themeKey = key(type, "theme");
        String radiusKey = key(type, "radius");
        String opacityKey = key(type, "opacity");
        String[] themes = themes(type);
        String savedTheme = prefs.getString(themeKey, themes[0]);
        int selectedTheme = indexOf(themes, savedTheme);
        int defaultRadius = type == TYPE_PAIR ? 24 : 28;
        int defaultOpacity = type == TYPE_PAIR ? 65 : type == TYPE_LYRICS ? 75 : 70;
        int savedRadius = clamp(prefs.getInt(radiusKey, defaultRadius), 8, 32);
        int savedOpacity = clamp(prefs.getInt(opacityKey, defaultOpacity), 0, 100);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 20);
        content.setPadding(pad, dp(context, 10), pad, dp(context, 8));

        TextView themeLabel = label(context, "Theme");
        content.addView(themeLabel);
        RadioGroup themeGroup = new RadioGroup(context);
        themeGroup.setOrientation(RadioGroup.VERTICAL);
        final int[] checkedTheme = { selectedTheme };
        for (int i = 0; i < themes.length; i++) {
            RadioButton radio = new RadioButton(context);
            radio.setText(themes[i]);
            radio.setId(View.generateViewId());
            radio.setChecked(i == selectedTheme);
            final int themeIndex = i;
            radio.setOnClickListener(v -> checkedTheme[0] = themeIndex);
            themeGroup.addView(radio);
        }
        content.addView(themeGroup);

        TextView radiusLabel = label(context, "Corner radius  ·  " + savedRadius + " dp");
        content.addView(radiusLabel);
        SeekBar radius = new SeekBar(context);
        radius.setMax(24);
        radius.setProgress(savedRadius - 8);
        content.addView(radius);
        radius.setOnSeekBarChangeListener(simpleListener(value ->
            radiusLabel.setText("Corner radius  ·  " + (value + 8) + " dp")));

        TextView opacityLabel = label(context, "Background opacity  ·  " + savedOpacity + "%");
        content.addView(opacityLabel);
        SeekBar opacity = new SeekBar(context);
        opacity.setMax(100);
        opacity.setProgress(savedOpacity);
        content.addView(opacity);
        opacity.setOnSeekBarChangeListener(simpleListener(value ->
            opacityLabel.setText("Background opacity  ·  " + value + "%")));

        SeekBar textSize = null;
        RadioGroup lineCountGroup = null;
        Switch rotationSwitch = null;
        Switch albumBackgroundSwitch = null;
        final int[] selectedLyricsLines = {
            clamp(prefs.getInt(key(TYPE_LYRICS, "lines"), 2), 2, 4)
        };

        if (type == TYPE_LYRICS) {
            TextView lineLabel = label(context, "Lyrics line count");
            lineLabel.setPadding(0, dp(context, 10), 0, 0);
            content.addView(lineLabel);
            lineCountGroup = new RadioGroup(context);
            lineCountGroup.setOrientation(RadioGroup.HORIZONTAL);
            for (int value = 2; value <= 4; value++) {
                RadioButton radio = new RadioButton(context);
                radio.setText(String.valueOf(value));
                radio.setId(View.generateViewId());
                lineCountGroup.addView(radio);
                if (value == selectedLyricsLines[0]) lineCountGroup.check(radio.getId());
                final int lineValue = value;
                radio.setOnClickListener(v -> selectedLyricsLines[0] = lineValue);
            }
            content.addView(lineCountGroup);

            int savedTextSize = clamp(prefs.getInt(key(type, "text_size"), 16), 11, 24);
            TextView textSizeLabel = label(context, "Lyrics text size  ·  " + savedTextSize + " sp");
            textSizeLabel.setPadding(0, dp(context, 8), 0, 0);
            content.addView(textSizeLabel);
            textSize = new SeekBar(context);
            textSize.setMax(13);
            textSize.setProgress(savedTextSize - 11);
            content.addView(textSize);
            textSize.setOnSeekBarChangeListener(simpleListener(value ->
                textSizeLabel.setText("Lyrics text size  ·  " + (value + 11) + " sp")));

            albumBackgroundSwitch = new Switch(context);
            albumBackgroundSwitch.setText("Use blurred album artwork as background");
            albumBackgroundSwitch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            albumBackgroundSwitch.setChecked(prefs.getBoolean(key(type, "art_background"), false));
            albumBackgroundSwitch.setPadding(0, dp(context, 12), 0, 0);
            content.addView(albumBackgroundSwitch);
            TextView backdropHint = label(context,
                "Applies a softly blurred, darkened version of the current cover behind the lyrics.");
            backdropHint.setTextSize(11);
            backdropHint.setAlpha(0.72f);
            content.addView(backdropHint);
        } else if (type == TYPE_VINYL) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(context, 14), 0, 0);
            TextView spinLabel = label(context, "Spin while music is playing");
            row.addView(spinLabel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            rotationSwitch = new Switch(context);
            rotationSwitch.setChecked(prefs.getBoolean(key(type, "rotation"), true));
            row.addView(rotationSwitch);
            content.addView(row);
            TextView hint = label(context, "Off keeps the vinyl disc completely static.");
            hint.setTextSize(11);
            hint.setAlpha(0.7f);
            content.addView(hint);
        }

        final SeekBar textSizeControl = textSize;
        final Switch rotationControl = rotationSwitch;
        final Switch albumBackgroundControl = albumBackgroundSwitch;
        AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle(title(type))
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Add to Home Screen", null)
            .setPositiveButton("Save", (d, which) -> {
                SharedPreferences.Editor editor = prefs.edit()
                    .putString(themeKey, themes[checkedTheme[0]])
                    .putInt(radiusKey, radius.getProgress() + 8)
                    .putInt(opacityKey, opacity.getProgress());
                if (type == TYPE_LYRICS) {
                    int lines = selectedLyricsLines[0];
                    int size = textSizeControl == null ? 16 : textSizeControl.getProgress() + 11;
                    editor.putInt(key(type, "lines"), lines)
                        .putInt(key(type, "text_size"), size)
                        .putBoolean(key(type, "art_background"),
                            albumBackgroundControl != null && albumBackgroundControl.isChecked());
                } else if (type == TYPE_VINYL && rotationControl != null) {
                    editor.putBoolean(key(type, "rotation"), rotationControl.isChecked());
                }
                editor.apply();
                clearSurfaceCache();
                updateAll(context);
            })
            .create();

        dialog.setOnShowListener(ignored -> {
            android.widget.Button pin = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (pin != null) pin.setOnClickListener(v -> requestPin(context, type));
        });
        dialog.show();
    }

    private interface ProgressChanged { void changed(int progress); }

    private static SeekBar.OnSeekBarChangeListener simpleListener(ProgressChanged changed) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                changed.changed(value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        };
    }

    private static int selectedRadioValue(RadioGroup group, int fallback) {
        if (group == null) return fallback;
        int checked = group.getCheckedRadioButtonId();
        if (checked == View.NO_ID) return fallback;
        View selected = group.findViewById(checked);
        if (!(selected instanceof RadioButton)) return fallback;
        try { return Integer.parseInt(((RadioButton) selected).getText().toString()); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private static TextView label(Context context, String value) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(13);
        text.setPadding(0, dp(context, 7), 0, dp(context, 2));
        return text;
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return i;
        return 0;
    }

    private static String[] themes(int type) {
        return type == TYPE_PAIR ? PAIR_THEMES : type == TYPE_LYRICS ? LYRICS_THEMES : VINYL_THEMES;
    }

    private static String title(int type) {
        return type == TYPE_PAIR ? "Samsung Glass Pair"
            : type == TYPE_LYRICS ? "Lyrics Glass Widget" : "Vinyl Retro Glass Widget";
    }

    private static String key(int type, String suffix) {
        String prefix = type == TYPE_PAIR ? "widget_pair_" :
            type == TYPE_LYRICS ? "widget_lyrics_" : "widget_vinyl_";
        return prefix + suffix;
    }

    private static void requestPin(Context context, int type) {
        Context appContext = context.getApplicationContext();
        AppWidgetManager manager = AppWidgetManager.getInstance(appContext);
        Class<?> providerClass = providerClass(type);
        ComponentName provider = new ComponentName(appContext, providerClass);

        List<AppWidgetProviderInfo> installed =
            manager.getInstalledProvidersForPackage(appContext.getPackageName(), Process.myUserHandle());
        boolean registeredForHomeScreen = false;
        for (AppWidgetProviderInfo info : installed) {
            if (provider.equals(info.provider)
                && (info.widgetCategory & AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) != 0) {
                registeredForHomeScreen = true;
                break;
            }
        }
        if (!registeredForHomeScreen) {
            Log.e(TAG, "PIN_ABORT provider is not registered as a home-screen widget: "
                + provider.flattenToShortString() + "; registeredProviders=" + installed.size());
            Toast.makeText(context,
                "This widget is missing from Samsung Music's registered providers. Update the Home Screen Widgets patch.",
                Toast.LENGTH_LONG).show();
            return;
        }

        if (!manager.isRequestPinAppWidgetSupported()) {
            Toast.makeText(context, "This launcher does not support widget pinning.",
                Toast.LENGTH_LONG).show();
            return;
        }

        try {
            boolean requested = manager.requestPinAppWidget(provider, null, null);
            if (!requested) {
                Log.e(TAG, "PIN_NOT_SUBMITTED provider=" + provider.flattenToShortString()
                    + "; launcher support was true; check profile restrictions or app-lock policy");
                Toast.makeText(context,
                    "Android could not submit the widget pin request. Check profile restrictions or app-lock settings.",
                    Toast.LENGTH_LONG).show();
            } else {
                Log.i(TAG, "PIN_REQUEST_SUBMITTED provider=" + provider.flattenToShortString());
            }
        } catch (IllegalStateException error) {
            Log.e(TAG, "PIN_REQUEST_REQUIRES_FOREGROUND", error);
            Toast.makeText(context, "Open Samsung Music in the foreground, then try again.",
                Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------------
    // Player and lyrics event bridge
    // ---------------------------------------------------------------------

    public static void onMetadata(Object metadataModel) {
        if (metadataModel == null) return;
        MAIN.post(() -> {
            try {
                MediaMetadata metadata = findMediaMetadata(metadataModel);
                if (metadata != null) applyMediaMetadata(AppContextHolder.get(), metadata, true);
                else Log.w(TAG, "Samsung metadata hook fired without a MediaMetadata object: "
                    + metadataModel.getClass().getName());
            } catch (Throwable error) {
                Log.w(TAG, "Could not read Samsung Music metadata for widgets", error);
            }
            updateAllFromAnyContext(metadataModel);
            startTickerIfNeeded(metadataModel);
        });
    }

    public static void onPlaybackStateChanged(Object playbackState) {
        MAIN.post(() -> {
            if (activeMediaController == null) {
                Boolean value = readPlaying(playbackState);
                if (value != null) isPlaying = value;
            }
            if (isPlaying) rotationEpochMs = SystemClock.elapsedRealtime();
            updateAllFromAnyContext(playbackState);
            startTickerIfNeeded(playbackState);
        });
    }

    public static void onLyricsLoaded(Object loadedModel) {
        MAIN.post(() -> {
            Context context = AppContextHolder.get();
            Log.i(TAG, "LYRICS_MODEL_UPDATED available=" + (loadedModel != null));
            if (context != null) updateAllInternal(context);
            else MAIN.postDelayed(() -> updateAllFromAnyContext(loadedModel), 140L);
        });
    }

    /**
     * Android 17 exposes the app's own active media-session tokens without
     * MEDIA_CONTENT_CONTROL. This uses Samsung Music's actual media session,
     * rather than synthesizing generic media keys.
     *
     * Reflection keeps the extension linkable on API 28-36, where this API
     * does not exist; those releases continue to use the Samsung player hooks.
     */
    private static void refreshOwnMediaSession(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 37) return;
        try {
            Object manager = context.getSystemService("media_session");
            if (manager == null) {
                Log.w(TAG, "MEDIA_SESSION_MANAGER_UNAVAILABLE");
                return;
            }
            Method getTokens = manager.getClass().getMethod(
                "getActiveSessionsForPackage", String.class
            );
            Object value = getTokens.invoke(manager, MUSIC_PACKAGE);
            if (!(value instanceof List)) {
                Log.w(TAG, "MEDIA_SESSION_TOKENS_UNAVAILABLE");
                return;
            }

            MediaController selected = null;
            for (Object tokenValue : (List<?>) value) {
                if (!(tokenValue instanceof MediaSession.Token)) continue;
                MediaController candidate = new MediaController(
                    context, (MediaSession.Token) tokenValue
                );
                if (!MUSIC_PACKAGE.equals(candidate.getPackageName())) continue;
                PlaybackState state = candidate.getPlaybackState();
                if (selected == null) selected = candidate;
                if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                    selected = candidate;
                    break;
                }
            }

            MediaController previous = activeMediaController;
            if (selected == null) {
                if (previous != null) {
                    try { previous.unregisterCallback(MEDIA_SESSION_CALLBACK); }
                    catch (Throwable ignored) {}
                    activeMediaController = null;
                    mediaPlaybackState = null;
                    resetAfterMediaSessionEnded(context);
                    Log.i(TAG, "MEDIA_SESSION_DISCONNECTED package=" + MUSIC_PACKAGE);
                }
                return;
            }

            boolean sameSession = previous != null
                && previous.getSessionToken().equals(selected.getSessionToken());
            if (!sameSession) {
                if (previous != null) {
                    try { previous.unregisterCallback(MEDIA_SESSION_CALLBACK); }
                    catch (Throwable ignored) {}
                }
                activeMediaController = selected;
                selected.registerCallback(MEDIA_SESSION_CALLBACK, MAIN);
                Log.i(TAG, "MEDIA_SESSION_CONNECTED package=" + selected.getPackageName()
                    + " tag=" + selected.getTag());
            } else {
                selected = previous;
            }

            MediaMetadata metadata = selected.getMetadata();
            if (metadata != null) applyMediaMetadata(context, metadata, false);
            applyMediaPlaybackState(selected.getPlaybackState());
        } catch (SecurityException error) {
            Log.e(TAG, "MEDIA_SESSION_ACCESS_DENIED for own package", error);
        } catch (Throwable error) {
            Log.w(TAG, "MEDIA_SESSION_REFRESH_FAILED", error);
        }
    }

    private static final MediaController.Callback MEDIA_SESSION_CALLBACK =
        new MediaController.Callback() {
            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                Context context = AppContextHolder.get();
                if (context == null || metadata == null) return;
                applyMediaMetadata(context, metadata, true);
                updateAllInternal(context);
            }

            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                Context context = AppContextHolder.get();
                applyMediaPlaybackState(state);
                if (context != null) {
                    updateAllInternal(context);
                    startTickerIfNeeded(context);
                }
            }

            @Override
            public void onSessionDestroyed() {
                Context context = AppContextHolder.get();
                activeMediaController = null;
                mediaPlaybackState = null;
                if (context != null) {
                    resetAfterMediaSessionEnded(context);
                    updateAllInternal(context);
                    startMediaSessionPolling(context);
                }
            }
        };

    private static void applyMediaMetadata(
        Context context, MediaMetadata metadata, boolean forceArtworkRefresh
    ) {
        if (metadata == null) return;
        try {
            String title = emptyFallback(
                metadata.getString(MediaMetadata.METADATA_KEY_TITLE), "Unknown track"
            );
            String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (artist == null) artist = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            artist = emptyFallback(artist, "Unknown artist");
            long nextDuration = Math.max(0L,
                metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
            String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
            String nextTrackKey = (mediaId == null ? "" : mediaId) + "|"
                + title + "|" + artist + "|" + nextDuration;
            boolean sameCachedTrack = title.equals(currentTitle) && artist.equals(currentArtist)
                && (durationMs <= 0L || nextDuration <= 0L || durationMs == nextDuration);
            boolean trackChanged = !nextTrackKey.equals(currentTrackKey) && !sameCachedTrack;
            currentTitle = title;
            currentArtist = artist;
            durationMs = nextDuration;
            currentTrackKey = nextTrackKey;
            cachedTrackRestored = true;
            if (context != null) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("widget_current_title", title)
                    .putString("widget_current_artist", artist)
                    .putLong("widget_current_duration", nextDuration)
                    .putString("widget_current_track_key", nextTrackKey)
                    .apply();
            }

            Bitmap image = null;
            try { image = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART); }
            catch (Throwable ignored) {}
            if (image == null) {
                try { image = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART); }
                catch (Throwable ignored) {}
            }
            if (image == null) {
                try { image = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON); }
                catch (Throwable ignored) {}
            }
            String uri = firstNonEmpty(
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
                metadata.getString(MediaMetadata.METADATA_KEY_ART_URI),
                metadata.getString("com.samsung.android.app.music.metadata.ALBUM_ART_URI")
            );
            boolean decodedUri = false;
            if ((image == null || image.isRecycled()) && uri != null) {
                image = decodeArtworkUri(metadata, uri);
                decodedUri = image != null;
            }

            boolean artworkChanged = false;
            if (image != null && !image.isRecycled()) {
                Bitmap scaled = scaleArtwork(image, 256);
                if (decodedUri && image != scaled && !image.isRecycled()) image.recycle();
                if (scaled != null && !scaled.isRecycled()) {
                    Bitmap previous = artworkBitmap;
                    boolean pixelsChanged = previous == null || previous.isRecycled()
                        || !previous.sameAs(scaled);
                    if (trackChanged || pixelsChanged) {
                        artworkBitmap = scaled;
                        artworkAccent = sampleAccent(scaled);
                        persistArtwork(context, scaled);
                        clearSurfaceCache();
                        artworkChanged = true;
                    } else if (scaled != previous && !scaled.isRecycled()) {
                        scaled.recycle();
                    }
                }
            } else if (trackChanged || artworkBitmap == null || artworkBitmap.isRecycled()) {
                // Never keep the previous song's cover when the next track has not
                // published its artwork yet. A later metadata poll will replace this
                // placeholder as soon as the real bitmap/URI becomes available.
                artworkBitmap = placeholderArtwork();
                artworkAccent = sampleAccent(artworkBitmap);
                persistArtwork(context, artworkBitmap);
                clearSurfaceCache();
                artworkChanged = true;
            }

            Log.i(TAG, "MEDIA_METADATA_UPDATED track=" + nextTrackKey
                + " trackChanged=" + trackChanged
                + " artworkChanged=" + artworkChanged
                + " artworkSource=" + (uri != null ? "uri-or-bitmap"
                    : image != null ? "bitmap" : "not-yet-published")
                + " forced=" + forceArtworkRefresh
                + " durationMs=" + durationMs);
        } catch (Throwable error) {
            Log.w(TAG, "MEDIA_METADATA_PARSE_FAILED", error);
        }
    }

    private static void applyMediaPlaybackState(PlaybackState state) {
        mediaPlaybackState = state;
        if (state == null) return;
        int value = state.getState();
        isPlaying = value == PlaybackState.STATE_PLAYING;
        if (isPlaying) rotationEpochMs = SystemClock.elapsedRealtime();
        Log.d(TAG, "MEDIA_PLAYBACK_STATE state=" + value
            + " positionMs=" + state.getPosition()
            + " speed=" + state.getPlaybackSpeed());
    }

    private static void resetAfterMediaSessionEnded(Context context) {
        currentTitle = "Nothing playing";
        currentArtist = "Open Samsung Music to start playback";
        currentTrackKey = "";
        cachedTrackRestored = true;
        durationMs = 0L;
        isPlaying = false;
        mediaPlaybackState = null;
        artworkBitmap = placeholderArtwork();
        artworkAccent = sampleAccent(artworkBitmap);
        clearSurfaceCache();
        if (context != null) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove("widget_current_title")
                .remove("widget_current_artist")
                .remove("widget_current_duration")
                .remove("widget_current_track_key")
                .remove("widget_lyrics_snapshot")
                .remove("widget_lyrics_snapshot_track")
                .apply();
            File cachedArtwork = artworkCacheFile(context);
            if (cachedArtwork.exists() && !cachedArtwork.delete()) {
                Log.w(TAG, "Could not delete stale cached widget artwork");
            }
        }
    }

    private static void startMediaSessionPolling(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 37 || sessionPollScheduled
            || !hasActiveWidgets(context)) return;
        sessionPollScheduled = true;
        MAIN.postDelayed(MEDIA_SESSION_POLL, isPlaying ? 1_500L : 3_500L);
    }

    private static final Runnable MEDIA_SESSION_POLL = () -> {
        sessionPollScheduled = false;
        Context context = AppContextHolder.get();
        if (context == null || !hasActiveWidgets(context)) return;
        refreshOwnMediaSession(context);
        updateAllInternal(context);
        startTickerIfNeeded(context);
        startMediaSessionPolling(context);
    };

    private static void updateAllFromAnyContext(Object object) {
        Context context = object instanceof Context ? (Context) object : null;
        if (context == null) {
            // The patched app process owns the application context; obtain it through a
            // live widget provider only when available, otherwise rely on the next provider update.
            context = AppContextHolder.get();
        }
        if (context != null) updateAll(context);
    }

    /** Called by widget providers after pinning, restoration, and options changes. */
    public static void updateAll(Context context) {
        if (context == null) return;
        AppContextHolder.set(context);
        refreshOwnMediaSession(context);
        updateAllInternal(context);
        startTickerIfNeeded(context);
        startMediaSessionPolling(context);
    }

    private static void updateAllInternal(Context context) {
        if (context == null) return;
        updateType(context, TYPE_PAIR);
        updateType(context, TYPE_LYRICS);
        updateType(context, TYPE_VINYL);
    }

    public static void updateType(Context context, int type) {
        if (context == null) return;
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        Class<?> provider = providerClass(type);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, provider));
        for (int id : ids) updateOne(context, manager, id, type);
    }

    public static void updateOne(Context context, AppWidgetManager manager, int id, int type) {
        if (context == null || manager == null) return;
        try {
            Bundle options = manager.getAppWidgetOptions(id);
            int[] dimensions = resolveWidgetSizeDp(context, options, type);
            int widthDp = dimensions[0];
            int heightDp = dimensions[1];
            int compactLayout = resourceId(context, "layout", "hm_widget_glass_pair_compact");
            int mediumLayout = resourceId(context, "layout", "hm_widget_glass_pair_medium");
            int layout = type == TYPE_PAIR
                ? (heightDp >= 100 ? mediumLayout : compactLayout)
                : type == TYPE_LYRICS ? resourceId(context, "layout", "hm_widget_lyrics_glass")
                : resourceId(context, "layout", "hm_widget_vinyl_glass");
            RemoteViews views = new RemoteViews(context.getPackageName(), layout);
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String theme = prefs.getString(key(type, "theme"), themes(type)[0]);
            int requestedRadius = clamp(prefs.getInt(key(type, "radius"), 28), 8, 32);
            int radius = Math.max(4, Math.min(requestedRadius, Math.min(widthDp, heightDp) / 2));
            int opacity = clamp(prefs.getInt(key(type, "opacity"),
                type == TYPE_PAIR ? 65 : type == TYPE_LYRICS ? 75 : 70), 0, 100);
            boolean artworkBackground = type == TYPE_LYRICS
                && prefs.getBoolean(key(TYPE_LYRICS, "art_background"), false);
            boolean light = !artworkBackground && isLightTheme(theme);
            int primaryText = light ? Color.rgb(29, 31, 35) : Color.WHITE;
            int secondaryText = light ? Color.rgb(74, 77, 82) : Color.rgb(206, 211, 220);

            Bitmap cover = getArtwork(context);
            Bitmap background = artworkBackground
                ? createArtworkBackdrop(context, cover, widthDp, heightDp, radius, opacity)
                : createSurface(context, type, theme, radius, opacity, widthDp, heightDp);
            views.setImageViewBitmap(resourceId(context, "id", "widget_background"), background);
            int extraInset = Math.max(0, requestedRadius - 18);
            int baseHorizontal = type == TYPE_LYRICS ? 11 : type == TYPE_VINYL ? 9 : 8;
            int baseVertical = type == TYPE_PAIR ? 5 : type == TYPE_LYRICS ? 3 : 8;
            int verticalExtra = type == TYPE_PAIR && layout == compactLayout ? 0
                : type == TYPE_PAIR ? Math.round(extraInset * 0.15f)
                : type == TYPE_LYRICS ? 0 : Math.round(extraInset * 0.25f);
            int horizontalInset = dp(context, baseHorizontal + Math.round(extraInset * 0.35f));
            int verticalInset = dp(context, baseVertical + verticalExtra);
            views.setViewPadding(resourceId(context, "id", "widget_content"),
                horizontalInset, verticalInset, horizontalInset, verticalInset);

            if (type == TYPE_VINYL) {
                views.setImageViewBitmap(resourceId(context, "id", "vinyl_artwork"),
                    circularCrop(cover, 144));
            } else {
                views.setImageViewBitmap(resourceId(context, "id", "widget_artwork"), cover);
            }
            views.setTextViewText(resourceId(context, "id", "widget_title"), currentTitle);
            views.setTextViewText(resourceId(context, "id", "widget_artist"), currentArtist);
            setTextColors(views, context, primaryText, secondaryText);
            setProgress(views, context);
            setSeekControl(views, context, id, type,
                resourceId(context, "id", "widget_progress"));

            setAction(views, context, id, type, resourceId(context, "id", "widget_prev"),
                WidgetActionReceiver.ACTION_PREVIOUS);
            setAction(views, context, id, type, resourceId(context, "id", "widget_play"),
                WidgetActionReceiver.ACTION_PLAY_PAUSE);
            setAction(views, context, id, type, resourceId(context, "id", "widget_next"),
                WidgetActionReceiver.ACTION_NEXT);
            views.setTextViewText(resourceId(context, "id", "widget_play"), isPlaying ? "Ⅱ" : "▶");

            if (type == TYPE_PAIR && layout == mediumLayout) {
                String[] pairLyrics = getWidgetLyrics(context, 2);
                String pairLine = "";
                for (String line : pairLyrics) {
                    if (line == null || line.isEmpty()) continue;
                    if (line.startsWith(String.valueOf((char) 1))) {
                        pairLine = line.substring(1);
                        break;
                    }
                    if (pairLine.isEmpty()) pairLine = line;
                }
                views.setTextViewText(resourceId(context, "id", "widget_lyric_1"),
                    pairLine.isEmpty() ? "Synced lyrics unavailable" : pairLine);
            } else if (type == TYPE_LYRICS) {
                int lines = clamp(prefs.getInt(key(TYPE_LYRICS, "lines"), 2), 2, 4);
                int textSize = clamp(prefs.getInt(key(TYPE_LYRICS, "text_size"), 16), 11, 24);
                setLyricsLineViews(views, context, lines, textSize, heightDp);
            } else if (type == TYPE_VINYL) {
                int rotation = prefs.getBoolean(key(TYPE_VINYL, "rotation"), true) && isPlaying
                    ? (int) ((SystemClock.elapsedRealtime() / 1000L * 6L) % 360L) : 0;
                views.setImageViewBitmap(resourceId(context, "id", "vinyl_disc"), getVinylDisc());
                views.setFloat(resourceId(context, "id", "vinyl_disc"), "setRotation", rotation);
            }

            setOpenPlayer(views, context, id, type);
            manager.updateAppWidget(id, views);
            if (type == TYPE_LYRICS) {
                Log.d(TAG, "LYRICS_BACKDROP enabled=" + artworkBackground
                    + " artAvailable=" + (cover != null && !cover.isRecycled()));
            }
            Log.i(TAG, "WIDGET_RENDER id=" + id + " type=" + type + " sizeDp="
                + widthDp + "x" + heightDp + " radiusDp=" + radius
                + " layout=" + (layout == compactLayout ? "pair-compact"
                    : layout == mediumLayout ? "pair-medium"
                    : type == TYPE_LYRICS ? "lyrics" : "vinyl")
                + " session=" + (activeMediaController != null));
        } catch (Throwable error) {
            Log.e(TAG, "Widget update failed id=" + id + " type=" + type, error);
        }
    }

    private static int[] resolveWidgetSizeDp(Context context, Bundle options, int type) {
        int fallbackWidth = 250;
        int fallbackHeight = type == TYPE_PAIR ? 56 : 136;
        int width = fallbackWidth;
        int height = fallbackHeight;
        if (options != null) {
            boolean landscape = context.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
            String widthKey = landscape ? AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
                : AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH;
            String heightKey = landscape ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT;
            int resolvedWidth = options.getInt(widthKey, 0);
            int resolvedHeight = options.getInt(heightKey, 0);
            if (resolvedWidth <= 0) {
                resolvedWidth = Math.max(
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
                );
            }
            if (resolvedHeight <= 0) {
                resolvedHeight = Math.max(
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
                );
            }
            if (resolvedWidth > 0) width = resolvedWidth;
            if (resolvedHeight > 0) height = resolvedHeight;
        }
        return new int[] { clamp(width, 180, 700), clamp(height, 48, 500) };
    }

    private static void setTextColors(RemoteViews views, Context context, int primary, int secondary) {
        int[] primaryIds = { resourceId(context, "id", "widget_title") };
        int[] secondaryIds = { resourceId(context, "id", "widget_artist"), resourceId(context, "id", "widget_time_position"), resourceId(context, "id", "widget_time_duration") };
        for (int id : primaryIds) {
            try { views.setTextColor(id, primary); } catch (Throwable ignored) {}
        }
        for (int id : secondaryIds) {
            try { views.setTextColor(id, secondary); } catch (Throwable ignored) {}
        }
    }

    private static void setProgress(RemoteViews views, Context context) {
        long duration = durationMs;
        if (duration <= 0L) duration = readDuration();
        long position = readPosition();
        if (duration > 0L) position = Math.min(position, duration);
        int progress = duration <= 0L ? 0 : (int) Math.max(0,
            Math.min(1000L, position * 1000L / duration));
        try { views.setProgressBar(resourceId(context, "id", "widget_progress"), 1000, progress, false); }
        catch (Throwable ignored) {}
        try {
            views.setTextViewText(resourceId(context, "id", "widget_time_position"), formatTime(position));
            views.setTextViewText(resourceId(context, "id", "widget_time_duration"), formatTime(duration));
        } catch (Throwable ignored) {}
    }

    private static String[] getWidgetLyrics(Context context, int count) {
        try {
            String[] live = InlineLyricsExtension.getHomeScreenWidgetLyrics(count);
            if (live != null && live.length > 0) {
                persistWidgetLyrics(context, live);
                return live;
            }
        } catch (Throwable error) {
            Log.w(TAG, "LYRICS_READ_FAILED; checking last parsed snapshot", error);
        }
        return readPersistedWidgetLyrics(context, count);
    }

    /**
     * Keeps the most recently synchronized display window across process death.
     * Live lyrics always win; the persisted snapshot is only a cold-process fallback.
     */
    private static void persistWidgetLyrics(Context context, String[] lines) {
        if (context == null || lines == null || lines.length == 0) return;
        try {
            StringBuilder encoded = new StringBuilder();
            for (String line : lines) {
                if (line == null) continue;
                if (encoded.length() > 0) encoded.append(',');
                encoded.append(Base64.encodeToString(
                    line.getBytes(java.nio.charset.StandardCharsets.UTF_8), Base64.NO_WRAP));
            }
            String track = currentTrackKey == null ? "" : currentTrackKey;
            String value = encoded.toString();
            String signature = track + "|" + value;
            if (signature.equals(lastPersistedLyricsSignature)) return;
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("widget_lyrics_snapshot_track", track)
                .putString("widget_lyrics_snapshot", value)
                .apply();
            lastPersistedLyricsSignature = signature;
        } catch (Throwable error) {
            Log.w(TAG, "Could not cache the latest widget lyric window", error);
        }
    }

    private static String[] readPersistedWidgetLyrics(Context context, int count) {
        if (context == null) return new String[0];
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String storedTrack = prefs.getString("widget_lyrics_snapshot_track", "");
            String activeTrack = currentTrackKey == null ? "" : currentTrackKey;
            if (!activeTrack.isEmpty() && !activeTrack.equals(storedTrack)) return new String[0];
            String stored = prefs.getString("widget_lyrics_snapshot", "");
            if (stored.isEmpty()) return new String[0];
            String[] parts = stored.split(",", -1);
            ArrayList<String> decoded = new ArrayList<>();
            for (String part : parts) {
                if (part.isEmpty()) continue;
                byte[] bytes = Base64.decode(part, Base64.NO_WRAP);
                decoded.add(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                if (decoded.size() >= Math.max(2, Math.min(4, count))) break;
            }
            return decoded.toArray(new String[0]);
        } catch (Throwable error) {
            Log.w(TAG, "Could not restore cached widget lyrics", error);
            return new String[0];
        }
    }

    private static void setLyricsLineViews(
        RemoteViews views, Context context, int count, int preferredTextSize, int widgetHeightDp
    ) {
        String[] lines = getWidgetLyrics(context, count);
        int[] ids = {
            resourceId(context, "id", "widget_lyric_1"),
            resourceId(context, "id", "widget_lyric_2"),
            resourceId(context, "id", "widget_lyric_3"),
            resourceId(context, "id", "widget_lyric_4")
        };

        // Header, progress row, transport row and 3dp top/bottom insets.
        // Fit the selected number of lyric rows to the real widget height instead of
        // letting the launcher clip rows while the settings still claim they are visible.
        int reservedHeightDp = 27 + 12 + 22 + 6;
        int lineSlotDp = Math.max(11, (widgetHeightDp - reservedHeightDp) / count);
        int fittedTextSize = Math.max(11,
            Math.min(preferredTextSize, (int) Math.floor(lineSlotDp / 1.16f)));

        int visibleLines = 0;
        for (int i = 0; i < ids.length; i++) {
            views.setViewPadding(ids[i], 0, 0, 0, 0);
            views.setTextViewTextSize(ids[i], TypedValue.COMPLEX_UNIT_SP, fittedTextSize);
            if (i < count && i < lines.length && lines[i] != null && !lines[i].isEmpty()) {
                String text = lines[i];
                boolean active = text.startsWith(String.valueOf((char) 1));
                if (active) text = text.substring(1);
                views.setTextViewText(ids[i], text);
                views.setViewVisibility(ids[i], View.VISIBLE);
                views.setTextColor(ids[i], active ? Color.WHITE : Color.argb(
                    i == 0 || i == count - 1 ? 145 : 205, 224, 229, 238));
                views.setFloat(ids[i], "setAlpha",
                    active ? 1f : (i == 0 || i == count - 1 ? 0.62f : 0.82f));
                visibleLines++;
            } else {
                views.setTextViewText(ids[i], "");
                views.setViewVisibility(ids[i], View.GONE);
            }
        }
        if (visibleLines == 0) {
            views.setTextViewText(ids[0], "No synced lyrics for this track");
            views.setTextColor(ids[0], Color.rgb(183, 192, 205));
            views.setFloat(ids[0], "setAlpha", 0.72f);
            views.setViewVisibility(ids[0], View.VISIBLE);
            visibleLines = 1;
        }
        Log.d(TAG, "LYRICS_WIDGET_LAYOUT selected=" + count
            + " visible=" + visibleLines + " textSizeSp=" + fittedTextSize
            + " heightDp=" + widgetHeightDp);
    }

    private static void setSeekControl(
        RemoteViews views, Context context, int widgetId, int widgetType, int viewId
    ) {
        Intent intent = new Intent(context, WidgetSeekActivity.class);
        intent.setPackage(context.getPackageName());
        intent.setAction("org.ungoogled.samsungmusic.widget.SEEK."
            + widgetId + "." + widgetType);
        intent.setData(Uri.parse("happyman-widget://seek/" + widgetId + "/" + widgetType));
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        intent.putExtra(WidgetActionReceiver.EXTRA_WIDGET_TYPE, widgetType);
        PendingIntent pending = PendingIntent.getActivity(
            context, 0x51000000 + widgetId * 31 + widgetType, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(viewId, pending);
    }

    private static void setAction(
        RemoteViews views, Context context, int widgetId, int widgetType, int viewId, String action
    ) {
        Intent intent = new Intent(context, WidgetActionReceiver.class);
        intent.setPackage(context.getPackageName());
        intent.setAction("org.ungoogled.samsungmusic.widget.ACTION."
            + widgetId + "." + widgetType + "." + viewId + "." + action);
        intent.setData(Uri.parse("happyman-widget://action/" + widgetId + "/"
            + widgetType + "/" + viewId + "/" + action));
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        intent.putExtra(WidgetActionReceiver.EXTRA_WIDGET_ACTION, action);
        intent.putExtra(WidgetActionReceiver.EXTRA_WIDGET_TYPE, widgetType);
        int requestCode = ((widgetId * 31) + widgetType) * 31 + viewId;
        PendingIntent pending = PendingIntent.getBroadcast(context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(viewId, pending);
    }

    private static void setOpenPlayer(RemoteViews views, Context context, int widgetId, int type) {
        try {
            MediaController controller = activeMediaController;
            PendingIntent sessionActivity = controller != null
                && MUSIC_PACKAGE.equals(controller.getPackageName())
                ? controller.getSessionActivity() : null;
            if (sessionActivity != null) {
                // Samsung Music owns this PendingIntent and points it at its actual
                // Now Playing destination; this avoids guessing an obfuscated Activity.
                views.setOnClickPendingIntent(resourceId(context, "id", "widget_root"),
                    sessionActivity);
                views.setOnClickPendingIntent(resourceId(context, "id", "widget_title"),
                    sessionActivity);
                return;
            }

            Intent intent = context.getPackageManager().getLaunchIntentForPackage(MUSIC_PACKAGE);
            if (intent == null) return;
            intent.setPackage(MUSIC_PACKAGE);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pending = PendingIntent.getActivity(context, widgetId * 97 + type,
                intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(resourceId(context, "id", "widget_root"), pending);
            views.setOnClickPendingIntent(resourceId(context, "id", "widget_title"), pending);
        } catch (Throwable error) {
            Log.w(TAG, "Could not bind widget body click", error);
        }
    }

    // ---------------------------------------------------------------------
    // Widget actions and refresh scheduling
    // ---------------------------------------------------------------------

    /** Current playback duration used by the native seek surface. */
    public static long getWidgetSeekDurationMs(Context context) {
        if (context == null) return 0L;
        Context appContext = context.getApplicationContext();
        AppContextHolder.set(appContext);
        restoreCachedTrack(appContext);
        if (Build.VERSION.SDK_INT >= 37) refreshOwnMediaSession(appContext);
        long duration = durationMs > 0L ? durationMs : readDuration();
        return Math.max(0L, duration);
    }

    /** Current playback position used by the native seek surface. */
    public static long getWidgetSeekPositionMs(Context context) {
        if (context == null) return 0L;
        Context appContext = context.getApplicationContext();
        AppContextHolder.set(appContext);
        if (Build.VERSION.SDK_INT >= 37) refreshOwnMediaSession(appContext);
        return Math.max(0L, readPosition());
    }

    /** Applies a seek requested through the native seek surface. */
    public static boolean seekFromWidgetActivity(Context context, long requestedPositionMs) {
        if (context == null) return false;
        Context appContext = context.getApplicationContext();
        AppContextHolder.set(appContext);
        restoreCachedTrack(appContext);
        if (Build.VERSION.SDK_INT >= 37) refreshOwnMediaSession(appContext);

        MediaController controller = activeMediaController;
        if (controller == null || !MUSIC_PACKAGE.equals(controller.getPackageName())) {
            Log.w(TAG, "WIDGET_SEEK_UNAVAILABLE no Samsung Music media session");
            return false;
        }

        try {
            PlaybackState state = controller.getPlaybackState();
            if (state == null || (state.getActions() & PlaybackState.ACTION_SEEK_TO) == 0L) {
                Log.w(TAG, "WIDGET_SEEK_UNAVAILABLE session does not expose ACTION_SEEK_TO");
                return false;
            }
            long duration = durationMs > 0L ? durationMs : readDuration();
            long target = Math.max(0L, requestedPositionMs);
            if (duration > 0L) target = Math.min(duration, target);
            controller.getTransportControls().seekTo(target);
            Log.i(TAG, "WIDGET_SEEK_APPLIED targetMs=" + target);
            scheduleWidgetRefresh(appContext, 180L);
            return true;
        } catch (Throwable error) {
            Log.e(TAG, "WIDGET_SEEK_FAILED", error);
            return false;
        }
    }

    public static void handleWidgetAction(Context context, String action) {
        if (context == null || action == null) return;
        Context appContext = context.getApplicationContext();
        AppContextHolder.set(appContext);
        restoreCachedTrack(appContext);

        if (WidgetActionReceiver.ACTION_OPEN_PLAYER.equals(action)) {
            openMusic(appContext);
            return;
        }

        // A widget PendingIntent cold-starts this process after Android reclaims it.
        // Reconnect to our own session before dispatch; API 37 supports package-scoped
        // session discovery, while older releases use AudioManager's media-key route.
        MediaController controller = activeMediaController;
        if (controller == null && Build.VERSION.SDK_INT >= 37) {
            refreshOwnMediaSession(appContext);
            controller = activeMediaController;
        }

        if (WidgetActionReceiver.ACTION_SEEK_BACK.equals(action)
            || WidgetActionReceiver.ACTION_SEEK_FORWARD.equals(action)) {
            boolean backward = WidgetActionReceiver.ACTION_SEEK_BACK.equals(action);
            if (controller != null && MUSIC_PACKAGE.equals(controller.getPackageName())) {
                try {
                    PlaybackState state = controller.getPlaybackState();
                    long duration = durationMs > 0L ? durationMs : readDuration();
                    long position = readPosition();
                    long target = position + (backward ? -10_000L : 10_000L);
                    target = Math.max(0L, duration > 0L ? Math.min(duration, target) : target);
                    if (state != null
                        && (state.getActions() & PlaybackState.ACTION_SEEK_TO) != 0L) {
                        controller.getTransportControls().seekTo(target);
                        Log.i(TAG, "MEDIA_SESSION_SEEK targetMs=" + target);
                        scheduleWidgetRefresh(appContext, 180L);
                        return;
                    }
                } catch (Throwable error) {
                    Log.w(TAG, "MEDIA_SESSION_SEEK_FAILED; falling back to media key", error);
                }
            }
            dispatchMediaKey(appContext, backward
                ? KeyEvent.KEYCODE_MEDIA_REWIND : KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, action);
            scheduleWidgetRefresh(appContext, 250L);
            return;
        }

        if (controller != null && MUSIC_PACKAGE.equals(controller.getPackageName())) {
            try {
                MediaController.TransportControls controls = controller.getTransportControls();
                if (WidgetActionReceiver.ACTION_PREVIOUS.equals(action)) {
                    controls.skipToPrevious();
                } else if (WidgetActionReceiver.ACTION_NEXT.equals(action)) {
                    controls.skipToNext();
                } else if (WidgetActionReceiver.ACTION_PLAY_PAUSE.equals(action)) {
                    if (isPlaying) controls.pause();
                    else controls.play();
                } else {
                    return;
                }
                Log.i(TAG, "MEDIA_SESSION_ACTION action=" + action);
                scheduleWidgetRefresh(appContext, 180L);
                return;
            } catch (Throwable error) {
                Log.w(TAG, "MEDIA_SESSION_ACTION_FAILED; falling back to media key", error);
            }
        }

        int keyCode;
        if (WidgetActionReceiver.ACTION_PREVIOUS.equals(action)) keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        else if (WidgetActionReceiver.ACTION_NEXT.equals(action)) keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
        else if (WidgetActionReceiver.ACTION_PLAY_PAUSE.equals(action)) keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        else return;
        dispatchMediaKey(appContext, keyCode, action);
        scheduleWidgetRefresh(appContext, 250L);
    }

    private static void dispatchMediaKey(Context context, int keyCode, String action) {
        try {
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) {
                Log.e(TAG, "MEDIA_KEY_FALLBACK_UNAVAILABLE action=" + action);
                return;
            }
            long now = System.currentTimeMillis();
            audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
            Log.i(TAG, "MEDIA_KEY_FALLBACK action=" + action);
        } catch (Throwable error) {
            Log.e(TAG, "Media key dispatch failed action=" + action, error);
        }
    }

    private static void scheduleWidgetRefresh(Context context, long delayMs) {
        MAIN.postDelayed(() -> {
            if (Build.VERSION.SDK_INT >= 37) refreshOwnMediaSession(context);
            updateAllInternal(context);
            startTickerIfNeeded(context);
            startMediaSessionPolling(context);
        }, delayMs);
    }

    private static void openMusic(Context context) {
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(MUSIC_PACKAGE);
            if (launch != null) {
                launch.setPackage(MUSIC_PACKAGE);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(launch);
            } else {
                Log.e(TAG, "Samsung Music launch intent is missing");
            }
        } catch (Throwable error) {
            Log.w(TAG, "Could not open Samsung Music", error);
        }
    }

    private static void startTickerIfNeeded(Object contextOrObject) {
        Context context = contextOrObject instanceof Context ? (Context) contextOrObject
            : AppContextHolder.get();
        if (context == null || tickerScheduled || !isPlaying || !hasActiveWidgets(context)) return;
        tickerScheduled = true;
        MAIN.postDelayed(TICKER, 1000L);
    }

    private static final Runnable TICKER = new Runnable() {
        @Override public void run() {
            tickerScheduled = false;
            Context context = AppContextHolder.get();
            if (context == null) return;
            if (isPlaying && hasActiveWidgets(context)) {
                updateAllInternal(context);
                tickerScheduled = true;
                MAIN.postDelayed(this, 1000L);
            }
        }
    };

    private static boolean hasActiveWidgets(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        return manager.getAppWidgetIds(new ComponentName(context, GlassPairWidgetProvider.class)).length > 0
            || manager.getAppWidgetIds(new ComponentName(context, LyricsGlassWidgetProvider.class)).length > 0
            || manager.getAppWidgetIds(new ComponentName(context, VinylGlassWidgetProvider.class)).length > 0;
    }

    private static Class<?> providerClass(int type) {
        return type == TYPE_PAIR ? GlassPairWidgetProvider.class
            : type == TYPE_LYRICS ? LyricsGlassWidgetProvider.class
            : VinylGlassWidgetProvider.class;
    }

    // ---------------------------------------------------------------------
    // MediaMetadata and artwork
    // ---------------------------------------------------------------------

    private static MediaMetadata findMediaMetadata(Object model) {
        if (model instanceof MediaMetadata) return (MediaMetadata) model;
        for (Class<?> type = model == null ? null : model.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(model);
                    if (value instanceof MediaMetadata) return (MediaMetadata) value;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static Bitmap decodeArtworkUri(Object model, String uriText) {
        if (uriText == null || uriText.isEmpty()) return null;
        Context context = AppContextHolder.get();
        if (context == null) return null;
        try (InputStream input = context.getContentResolver().openInputStream(Uri.parse(uriText))) {
            Bitmap decoded = input == null ? null : BitmapFactory.decodeStream(input);
            if (decoded != null) {
                Log.i(TAG, "ARTWORK_URI_DECODED scheme=" + Uri.parse(uriText).getScheme()
                    + " size=" + decoded.getWidth() + "x" + decoded.getHeight());
            }
            return decoded;
        } catch (Throwable error) {
            Log.w(TAG, "ARTWORK_URI_DECODE_FAILED uri=" + uriText, error);
            return null;
        }
    }

    private static Bitmap getArtwork(Context context) {
        Bitmap value = artworkBitmap;
        if (value != null && !value.isRecycled()) return value;
        if (context != null) {
            value = loadPersistedArtwork(context);
            if (value != null && !value.isRecycled()) {
                artworkBitmap = value;
                artworkAccent = sampleAccent(value);
                return value;
            }
        }
        value = placeholderArtwork();
        artworkBitmap = value;
        return value;
    }

    private static void restoreCachedTrack(Context context) {
        if (context == null || cachedTrackRestored) return;
        cachedTrackRestored = true;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            currentTitle = emptyFallback(
                prefs.getString("widget_current_title", null), currentTitle
            );
            currentArtist = emptyFallback(
                prefs.getString("widget_current_artist", null), currentArtist
            );
            durationMs = Math.max(0L, prefs.getLong("widget_current_duration", durationMs));
            currentTrackKey = prefs.getString("widget_current_track_key", currentTrackKey);
            Bitmap saved = loadPersistedArtwork(context);
            if (saved != null && !saved.isRecycled()) {
                artworkBitmap = saved;
                artworkAccent = sampleAccent(saved);
            }
            Log.i(TAG, "RESTORED_CACHED_WIDGET_TRACK track=" + currentTrackKey
                + " artwork=" + (artworkBitmap != null));
        } catch (Throwable error) {
            Log.w(TAG, "Could not restore cached widget track", error);
        }
    }

    private static File artworkCacheFile(Context context) {
        return new File(context.getCacheDir(), "happy_man_widget_album_art.png");
    }

    private static void persistArtwork(Context context, Bitmap bitmap) {
        if (context == null || bitmap == null || bitmap.isRecycled()) return;
        File temporary = new File(context.getCacheDir(), "happy_man_widget_album_art.tmp");
        File target = artworkCacheFile(context);
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw new IllegalStateException("Album-art PNG compression returned false");
            }
            output.flush();
            if (target.exists() && !target.delete()) {
                throw new IllegalStateException("Could not replace the previous artwork cache");
            }
            if (!temporary.renameTo(target)) {
                throw new IllegalStateException("Could not atomically move artwork cache into place");
            }
        } catch (Throwable error) {
            Log.w(TAG, "Could not persist widget album artwork", error);
            if (temporary.exists()) temporary.delete();
        }
    }

    private static Bitmap loadPersistedArtwork(Context context) {
        if (context == null) return null;
        File file = artworkCacheFile(context);
        if (!file.isFile() || file.length() <= 0L) return null;
        try {
            Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (decoded == null) return null;
            Bitmap scaled = scaleArtwork(decoded, 256);
            if (scaled != decoded && !decoded.isRecycled()) decoded.recycle();
            return scaled;
        } catch (Throwable error) {
            Log.w(TAG, "Could not load persisted widget artwork", error);
            return null;
        }
    }

    private static Bitmap placeholderArtwork() {
        Bitmap bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new android.graphics.LinearGradient(0, 0, 256, 256,
            Color.rgb(49, 64, 82), Color.rgb(24, 31, 43), Shader.TileMode.CLAMP));
        canvas.drawRoundRect(new RectF(0, 0, 256, 256), 34, 34, paint);
        paint.setShader(null);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(84);
        canvas.drawText("♪", 128, 158, paint);
        return bitmap;
    }

    private static Bitmap scaleArtwork(Bitmap source, int maxSize) {
        if (source == null || source.isRecycled()) return null;
        int longest = Math.max(source.getWidth(), source.getHeight());
        if (longest <= maxSize) return source.copy(Bitmap.Config.ARGB_8888, false);
        float scale = maxSize / (float) longest;
        return Bitmap.createScaledBitmap(source,
            Math.max(1, Math.round(source.getWidth() * scale)),
            Math.max(1, Math.round(source.getHeight() * scale)), true);
    }

    private static Bitmap circularCrop(Bitmap source, int size) {
        Bitmap result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bitmap safe = source == null || source.isRecycled() ? placeholderArtwork() : source;
        BitmapShader shader = new BitmapShader(safe, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float scale = Math.max(size / (float) safe.getWidth(), size / (float) safe.getHeight());
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate((size - safe.getWidth() * scale) / 2f,
            (size - safe.getHeight() * scale) / 2f);
        shader.setLocalMatrix(matrix);
        paint.setShader(shader);
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 1, paint);
        return result;
    }

    private static int sampleAccent(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return Color.rgb(80, 104, 126);
        long r = 0, g = 0, b = 0;
        int samples = 0;
        for (int y = 0; y < bitmap.getHeight(); y += Math.max(1, bitmap.getHeight() / 12)) {
            for (int x = 0; x < bitmap.getWidth(); x += Math.max(1, bitmap.getWidth() / 12)) {
                int color = bitmap.getPixel(x, y);
                r += Color.red(color); g += Color.green(color); b += Color.blue(color);
                samples++;
            }
        }
        return samples == 0 ? Color.rgb(80, 104, 126)
            : Color.rgb((int) (r / samples), (int) (g / samples), (int) (b / samples));
    }

    // ---------------------------------------------------------------------
    // Programmatic RemoteViews artwork
    // ---------------------------------------------------------------------

    private static Bitmap createSurface(
        Context context, int type, String theme, int radiusDp, int opacity,
        int widthDp, int heightDp
    ) {
        int widthPx = Math.max(1, Math.min(1200, dp(context, widthDp)));
        int heightPx = Math.max(1, Math.min(1000, dp(context, heightDp)));
        int safeRadiusDp = Math.max(0, Math.min(radiusDp, Math.min(widthDp, heightDp) / 2));
        String cacheKey = type + "|" + theme + "|" + safeRadiusDp + "|" + opacity
            + "|" + widthPx + "x" + heightPx + "|" + artworkAccent;
        synchronized (SURFACE_CACHE) {
            Bitmap cached = SURFACE_CACHE.get(cacheKey);
            if (cached != null && !cached.isRecycled()) return cached;
            Bitmap bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            int base = surfaceColor(type, theme);
            int color = blend(base, artworkAccent, theme.contains("Dynamic") ? 0.34f : 0.10f);
            int alpha = Math.round(255f * opacity / 100f);
            GradientDrawable drawable = new GradientDrawable();
            drawable.setShape(GradientDrawable.RECTANGLE);
            drawable.setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)));
            drawable.setStroke(Math.max(1, dp(context, 1)),
                Color.argb(Math.min(110, alpha / 2), 255, 255, 255));
            // The slider is already expressed in dp; do not double it.
            drawable.setCornerRadius(dp(context, safeRadiusDp));
            drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            drawable.draw(canvas);
            if (SURFACE_CACHE.size() > 18) SURFACE_CACHE.clear();
            SURFACE_CACHE.put(cacheKey, bitmap);
            return bitmap;
        }
    }

    /**
     * Creates a cached, low-resolution blurred cover backdrop for the Lyrics widget.
     * RemoteViews receives a plain Bitmap; no custom launcher-side views or API-specific
     * blur effects are required.
     */
    private static Bitmap createArtworkBackdrop(
        Context context, Bitmap source, int widthDp, int heightDp, int radiusDp, int opacity
    ) {
        int widthPx = Math.max(1, Math.min(1200, dp(context, widthDp)));
        int heightPx = Math.max(1, Math.min(700, dp(context, heightDp)));
        int radiusPx = dp(context, Math.max(0, radiusDp));
        String cacheKey = "lyrics-art|" + currentTrackKey + "|" + widthPx + "x" + heightPx
            + "|" + radiusPx + "|" + opacity + "|" + artworkAccent;
        synchronized (SURFACE_CACHE) {
            Bitmap cached = SURFACE_CACHE.get(cacheKey);
            if (cached != null && !cached.isRecycled()) return cached;
        }

        Bitmap safe = source == null || source.isRecycled() ? placeholderArtwork() : source;
        int blurWidth = Math.max(48, Math.min(256, widthPx / 3));
        int blurHeight = Math.max(32, Math.min(160, heightPx / 3));
        Bitmap lowRes = Bitmap.createBitmap(blurWidth, blurHeight, Bitmap.Config.ARGB_8888);
        Canvas lowCanvas = new Canvas(lowRes);
        BitmapShader shader = new BitmapShader(
            safe, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP
        );
        float scale = Math.max(
            blurWidth / (float) safe.getWidth(), blurHeight / (float) safe.getHeight()
        );
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(
            (blurWidth - safe.getWidth() * scale) / 2f,
            (blurHeight - safe.getHeight() * scale) / 2f
        );
        shader.setLocalMatrix(matrix);
        Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        coverPaint.setShader(shader);
        lowCanvas.drawRect(0, 0, blurWidth, blurHeight, coverPaint);

        Bitmap blurred = boxBlur(lowRes, Math.max(4, Math.min(12, Math.min(blurWidth, blurHeight) / 6)));
        lowRes.recycle();

        Bitmap result = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        RectF bounds = new RectF(0, 0, widthPx, heightPx);
        android.graphics.Path clip = new android.graphics.Path();
        clip.addRoundRect(bounds, radiusPx, radiusPx, android.graphics.Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(blurred, null, bounds, imagePaint);
        blurred.recycle();

        Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        tint.setColor(Color.argb(28, Color.red(artworkAccent),
            Color.green(artworkAccent), Color.blue(artworkAccent)));
        canvas.drawRect(bounds, tint);

        Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
        int shadeAlpha = clamp(255 - Math.round(opacity * 1.8f), 64, 255);
        shade.setColor(Color.argb(shadeAlpha, 5, 8, 14));
        canvas.drawRoundRect(bounds, radiusPx, radiusPx, shade);
        canvas.restore();

        synchronized (SURFACE_CACHE) {
            if (SURFACE_CACHE.size() > 18) clearSurfaceCache();
            SURFACE_CACHE.put(cacheKey, result);
        }
        return result;
    }

    /** Two-pass box blur on a small bitmap; work is cached per track and widget size. */
    private static Bitmap boxBlur(Bitmap source, int radius) {
        int width = source.getWidth();
        int height = source.getHeight();
        int length = width * height;
        int[] input = new int[length];
        int[] horizontal = new int[length];
        int[] output = new int[length];
        source.getPixels(input, 0, width, 0, 0, width, height);

        int window = radius * 2 + 1;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                long a = 0L, r = 0L, g = 0L, b = 0L;
                for (int k = -radius; k <= radius; k++) {
                    int color = input[row + clamp(x + k, 0, width - 1)];
                    a += Color.alpha(color); r += Color.red(color);
                    g += Color.green(color); b += Color.blue(color);
                }
                horizontal[row + x] = Color.argb((int) (a / window), (int) (r / window),
                    (int) (g / window), (int) (b / window));
            }
        }

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                long a = 0L, r = 0L, g = 0L, b = 0L;
                for (int k = -radius; k <= radius; k++) {
                    int color = horizontal[clamp(y + k, 0, height - 1) * width + x];
                    a += Color.alpha(color); r += Color.red(color);
                    g += Color.green(color); b += Color.blue(color);
                }
                output[y * width + x] = Color.argb((int) (a / window), (int) (r / window),
                    (int) (g / window), (int) (b / window));
            }
        }

        Bitmap blurred = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        blurred.setPixels(output, 0, width, 0, 0, width, height);
        return blurred;
    }

    private static int surfaceColor(int type, String theme) {
        if (theme.contains("OLED")) return Color.BLACK;
        if (theme.contains("Editorial")) return Color.rgb(238, 234, 224);
        if (theme.contains("Champagne")) return Color.rgb(48, 39, 27);
        if (theme.contains("Monochrome")) return Color.rgb(31, 34, 39);
        if (theme.contains("Liquid")) return Color.rgb(112, 132, 150);
        if (theme.contains("Dynamic")) return Color.rgb(27, 35, 45);
        if (theme.contains("Minimal")) return Color.rgb(18, 22, 28);
        if (theme.contains("Cinema")) return Color.rgb(12, 14, 19);
        return type == TYPE_VINYL ? Color.rgb(20, 21, 24) : Color.rgb(17, 23, 31);
    }

    private static int blend(int first, int second, float amount) {
        float t = Math.max(0f, Math.min(1f, amount));
        return Color.rgb(
            Math.round(Color.red(first) * (1f - t) + Color.red(second) * t),
            Math.round(Color.green(first) * (1f - t) + Color.green(second) * t),
            Math.round(Color.blue(first) * (1f - t) + Color.blue(second) * t));
    }

    private static boolean isLightTheme(String theme) {
        return theme != null && theme.contains("Editorial");
    }

    private static Bitmap getVinylDisc() {
        if (vinylDiscBitmap != null && !vinylDiscBitmap.isRecycled()) return vinylDiscBitmap;
        int size = 220;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(12, 13, 16));
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 2, paint);
        paint.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 18; i++) {
            paint.setStrokeWidth(i % 3 == 0 ? 2f : 1f);
            paint.setColor(Color.argb(i % 2 == 0 ? 85 : 46, 190, 196, 205));
            float radius = 44f + i * 3.0f;
            canvas.drawCircle(size / 2f, size / 2f, radius, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(61, 64, 69));
        canvas.drawCircle(size / 2f, size / 2f, 40, paint);
        paint.setColor(Color.rgb(186, 153, 94));
        canvas.drawCircle(size / 2f, size / 2f, 8, paint);
        vinylDiscBitmap = bitmap;
        return bitmap;
    }

    // ---------------------------------------------------------------------
    // Player position and reflection helpers
    // ---------------------------------------------------------------------

    private static long readPosition() {
        PlaybackState state = mediaPlaybackState;
        if (state != null) {
            try {
                long position = Math.max(0L, state.getPosition());
                if (state.getState() == PlaybackState.STATE_PLAYING) {
                    long updatedAt = state.getLastPositionUpdateTime();
                    if (updatedAt > 0L) {
                        long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - updatedAt);
                        position += Math.round(elapsed * state.getPlaybackSpeed());
                    }
                }
                return durationMs > 0L ? Math.min(position, durationMs) : position;
            } catch (Throwable error) {
                Log.w(TAG, "MEDIA_SESSION_POSITION_READ_FAILED", error);
            }
        }
        try { return Math.max(0L, InlineLyricsExtension.readPlayerPositionMs()); }
        catch (Throwable error) {
            Log.d(TAG, "Samsung player position fallback is not ready", error);
            return 0L;
        }
    }

    private static long readDuration() {
        try { return Math.max(0L, InlineLyricsExtension.readPlayerDurationMs()); }
        catch (Throwable ignored) { return 0L; }
    }

    private static Boolean readPlaying(Object state) {
        if (state == null) return null;
        for (String name : new String[] {"isPlaying", "getIsPlaying", "isPlay", "playing"}) {
            Object value = invokeNoArg(state, name);
            if (value instanceof Boolean) return (Boolean) value;
            if (value instanceof Number) return ((Number) value).intValue() != 0;
        }
        for (String name : new String[] {"getState", "state", "getPlaybackState", "a"}) {
            Object value = invokeNoArg(state, name);
            if (value instanceof CharSequence) {
                String text = value.toString().toLowerCase(Locale.ROOT);
                if (text.contains("playing")) return true;
                if (text.contains("paused") || text.contains("stopped")) return false;
            }
            if (value instanceof Number) return ((Number) value).intValue() == 3;
        }
        return null;
    }

    private static Object invokeNoArg(Object receiver, String name) {
        if (receiver == null) return null;
        for (Class<?> type = receiver.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod(name);
                method.setAccessible(true);
                return method.invoke(receiver);
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable error) {
                return null;
            }
        }
        return null;
    }

    private static Object readField(Object receiver, String name) throws Exception {
        if (receiver == null) return null;
        for (Class<?> type = receiver.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(receiver);
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name + " on " + receiver.getClass().getName());
    }

    private static void writeField(Object receiver, String name, Object value) throws Exception {
        if (receiver == null) throw new IllegalArgumentException("Preference is null");
        for (Class<?> type = receiver.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(receiver, value);
                return;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name + " on " + receiver.getClass().getName());
    }

    private static Object invokePreference(Object receiver, String name,
        Class<?>[] parameterTypes, Object... args) throws Exception {
        if (receiver == null) return null;
        for (Class<?> type = receiver.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod(name, parameterTypes);
                method.setAccessible(true);
                return method.invoke(receiver, args);
            } catch (NoSuchMethodException ignored) {}
        }
        throw new NoSuchMethodException(name + " on " + receiver.getClass().getName());
    }

    private static String firstNonEmpty(String... values) {
        if (values == null) return null;
        for (String value : values) if (value != null && !value.trim().isEmpty()) return value;
        return null;
    }

    private static String emptyFallback(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String formatTime(long millis) {
        long seconds = Math.max(0L, millis / 1000L);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    private static int resourceId(Context context, String type, String name) {
        String key = context.getPackageName() + ":" + type + "/" + name;
        synchronized (APP_RESOURCE_IDS) {
            Integer cached = APP_RESOURCE_IDS.get(key);
            if (cached != null) return cached;
            int id = context.getResources().getIdentifier(name, type, context.getPackageName());
            if (id == 0) {
                throw new IllegalStateException("Missing patched app resource " + type + "/" + name
                    + " in " + context.getPackageName());
            }
            APP_RESOURCE_IDS.put(key, id);
            return id;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static void clearSurfaceCache() {
        synchronized (SURFACE_CACHE) {
            for (Bitmap bitmap : SURFACE_CACHE.values()) {
                // RemoteViews owns a marshalled copy after updateAppWidget().
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            }
            SURFACE_CACHE.clear();
        }
    }

    private static final class AppContextHolder {
        private static volatile Context context;
        static void set(Context value) {
            if (value != null) context = value.getApplicationContext();
        }
        static Context get() { return context; }
    }

    /**
     * Android 15+ prefers generated RemoteViews previews. The XML previewLayout
     * and previewImage remain the fallback for older launchers and rate limits.
     */
    private static void installWidgetPreviews(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 35 || widgetPreviewsAttempted) return;
        widgetPreviewsAttempted = true;
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        try {
            Method setPreview = AppWidgetManager.class.getMethod(
                "setWidgetPreview", ComponentName.class, int.class, RemoteViews.class
            );
            int category = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN;
            boolean pair = applyGeneratedPreview(context, manager, setPreview,
                TYPE_PAIR, category);
            boolean lyrics = applyGeneratedPreview(context, manager, setPreview,
                TYPE_LYRICS, category);
            boolean vinyl = applyGeneratedPreview(context, manager, setPreview,
                TYPE_VINYL, category);
            Log.i(TAG, "WIDGET_PREVIEWS pair=" + pair + " lyrics=" + lyrics
                + " vinyl=" + vinyl + " xmlFallback=true");
        } catch (Throwable error) {
            Log.w(TAG, "GENERATED_WIDGET_PREVIEW_UNAVAILABLE; using XML previews", error);
        }
    }

    private static boolean applyGeneratedPreview(
        Context context, AppWidgetManager manager, Method setPreview,
        int type, int category
    ) {
        try {
            String layoutName = type == TYPE_PAIR ? "hm_widget_glass_pair_compact"
                : type == TYPE_LYRICS ? "hm_widget_lyrics_glass" : "hm_widget_vinyl_glass";
            int layout = resourceId(context, "layout", layoutName);
            int width = 250;
            int height = type == TYPE_PAIR ? 56 : 126;
            RemoteViews preview = new RemoteViews(context.getPackageName(), layout);
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String theme = prefs.getString(key(type, "theme"), themes(type)[0]);
            int radius = clamp(prefs.getInt(key(type, "radius"), 28), 8, 32);
            int opacity = clamp(prefs.getInt(key(type, "opacity"),
                type == TYPE_PAIR ? 65 : type == TYPE_LYRICS ? 75 : 70), 0, 100);
            Bitmap cover = getArtwork(context);
            boolean artworkBackground = type == TYPE_LYRICS
                && prefs.getBoolean(key(TYPE_LYRICS, "art_background"), false);
            Bitmap previewBackground = artworkBackground
                ? createArtworkBackdrop(context, cover, width, height, radius, opacity)
                : createSurface(context, type, theme, radius, opacity, width, height);
            preview.setImageViewBitmap(resourceId(context, "id", "widget_background"),
                previewBackground);
            if (type == TYPE_VINYL) {
                preview.setImageViewBitmap(resourceId(context, "id", "vinyl_artwork"),
                    circularCrop(cover, 144));
                preview.setImageViewBitmap(resourceId(context, "id", "vinyl_disc"),
                    getVinylDisc());
            } else {
                preview.setImageViewBitmap(resourceId(context, "id", "widget_artwork"), cover);
            }
            preview.setTextViewText(resourceId(context, "id", "widget_title"), "Now playing");
            preview.setTextViewText(resourceId(context, "id", "widget_artist"), "Samsung Music");
            try {
                preview.setTextViewText(resourceId(context, "id", "widget_play"), "Ⅱ");
            } catch (Throwable ignored) {}
            if (type == TYPE_LYRICS) {
                String[] samples = {
                    "Synchronized lyrics preview",
                    "Current line appears here",
                    "Next line follows playback",
                    " "
                };
                for (int i = 0; i < samples.length; i++) {
                    int id = resourceId(context, "id", "widget_lyric_" + (i + 1));
                    preview.setTextViewText(id, samples[i]);
                    preview.setViewVisibility(id, i < 3 ? View.VISIBLE : View.GONE);
                }
            }
            Object result = setPreview.invoke(manager,
                new ComponentName(context, providerClass(type)), category, preview);
            boolean accepted = Boolean.TRUE.equals(result);
            if (!accepted) {
                Log.w(TAG, "WIDGET_PREVIEW_RATE_LIMITED type=" + type
                    + "; XML preview fallback remains enabled");
            }
            return accepted;
        } catch (Throwable error) {
            Log.w(TAG, "WIDGET_PREVIEW_FAILED type=" + type, error);
            return false;
        }
    }

    /** Makes the target app context available without restoring a stale track snapshot. */
    public static void registerContext(Context context) {
        if (context == null) return;
        AppContextHolder.set(context);
        restoreCachedTrack(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (observedPreferences != prefs) {
            observedPreferences = prefs;
            prefs.registerOnSharedPreferenceChangeListener(WIDGET_PREFS_LISTENER);
        }
        getArtwork(context);
        installWidgetPreviews(context);
        if (Build.VERSION.SDK_INT >= 37) {
            refreshOwnMediaSession(context);
            startMediaSessionPolling(context);
        } else if (!isPlaying) {
            try {
                AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                if (audio != null) isPlaying = audio.isMusicActive();
            } catch (Throwable ignored) {}
        }
    }

}
