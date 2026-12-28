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
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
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
    private static volatile int artworkAccent = Color.rgb(80, 104, 126);
    private static boolean tickerScheduled;
    private static volatile long rotationEpochMs;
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
                "Lyrics Glass Widget  ·  4×3 / 4×4",
                "Vinyl Retro Glass  ·  3×3 / 4×3"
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

        if (type == TYPE_LYRICS) {
            TextView lineLabel = label(context, "Lyrics line count");
            lineLabel.setPadding(0, dp(context, 10), 0, 0);
            content.addView(lineLabel);
            lineCountGroup = new RadioGroup(context);
            lineCountGroup.setOrientation(RadioGroup.HORIZONTAL);
            int savedLines = clamp(prefs.getInt(key(type, "lines"), 3), 2, 4);
            final int[] selectedLines = { savedLines };
            for (int value = 2; value <= 4; value++) {
                RadioButton radio = new RadioButton(context);
                radio.setText(String.valueOf(value));
                radio.setId(View.generateViewId());
                radio.setChecked(value == savedLines);
                final int lineValue = value;
                radio.setOnClickListener(v -> selectedLines[0] = lineValue);
                lineCountGroup.addView(radio);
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
        final RadioGroup linesControl = lineCountGroup;
        final Switch rotationControl = rotationSwitch;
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
                    int lines = selectedRadioValue(linesControl, 3);
                    int size = textSizeControl == null ? 16 : textSizeControl.getProgress() + 11;
                    editor.putInt(key(type, "lines"), lines)
                        .putInt(key(type, "text_size"), size);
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
                if (metadata != null) {
                    String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
                    String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
                    if (artist == null) artist = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                    currentTitle = emptyFallback(title, "Unknown track");
                    currentArtist = emptyFallback(artist, "Unknown artist");
                    durationMs = Math.max(0L,
                        metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
                    Bitmap image = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                    if (image == null) image = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
                    if (image == null) image = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                    if (image == null) {
                        String uri = firstNonEmpty(
                            metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
                            metadata.getString(MediaMetadata.METADATA_KEY_ART_URI),
                            metadata.getString("com.samsung.android.app.music.metadata.ALBUM_ART_URI")
                        );
                        image = decodeArtworkUri(metadataModel, uri);
                    }
                    if (image == null || image.isRecycled()) image = placeholderArtwork();
                    artworkBitmap = scaleArtwork(image, 256);
                    artworkAccent = sampleAccent(artworkBitmap);
                    persistArtwork(metadataModel, artworkBitmap);
                    persistTrack(metadataModel);
                }
            } catch (Throwable error) {
                Log.w(TAG, "Could not read Samsung Music metadata for widgets", error);
            }
            updateAllFromAnyContext(metadataModel);
            startTickerIfNeeded(metadataModel);
        });
    }

    public static void onPlaybackStateChanged(Object playbackState) {
        MAIN.post(() -> {
            Boolean value = readPlaying(playbackState);
            if (value != null) isPlaying = value;
            if (isPlaying) rotationEpochMs = android.os.SystemClock.elapsedRealtime();
            updateAllFromAnyContext(playbackState);
            startTickerIfNeeded(playbackState);
        });
    }

    public static void onLyricsLoaded(Object ignoredModel) {
        MAIN.postDelayed(() -> updateAllFromAnyContext(ignoredModel), 140L);
    }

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
        updateAllInternal(context);
        startTickerIfNeeded(context);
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
            int minHeight = options == null ? 0
                : options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
            int layout = type == TYPE_PAIR
                ? (minHeight >= 90 ? resourceId(context, "layout", "hm_widget_glass_pair_medium")
                    : resourceId(context, "layout", "hm_widget_glass_pair_compact"))
                : type == TYPE_LYRICS ? resourceId(context, "layout", "hm_widget_lyrics_glass")
                : resourceId(context, "layout", "hm_widget_vinyl_glass");
            RemoteViews views = new RemoteViews(context.getPackageName(), layout);
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String theme = prefs.getString(key(type, "theme"), themes(type)[0]);
            int radius = clamp(prefs.getInt(key(type, "radius"),
                type == TYPE_PAIR ? 24 : 28), 8, 32);
            int opacity = clamp(prefs.getInt(key(type, "opacity"),
                type == TYPE_PAIR ? 65 : type == TYPE_LYRICS ? 75 : 70), 0, 100);
            boolean light = isLightTheme(theme);
            int primaryText = light ? Color.rgb(29, 31, 35) : Color.WHITE;
            int secondaryText = light ? Color.rgb(74, 77, 82) : Color.rgb(206, 211, 220);

            views.setImageViewBitmap(resourceId(context, "id", "widget_background"),
                createSurface(context, type, theme, radius, opacity));
            Bitmap cover = getArtwork(context);
            if (type == TYPE_VINYL) {
                views.setImageViewBitmap(resourceId(context, "id", "vinyl_artwork"), circularCrop(cover, 144));
            } else {
                views.setImageViewBitmap(resourceId(context, "id", "widget_artwork"), cover);
            }
            views.setTextViewText(resourceId(context, "id", "widget_title"), currentTitle);
            views.setTextViewText(resourceId(context, "id", "widget_artist"), currentArtist);
            setTextColors(views, context, primaryText, secondaryText);
            setProgress(views, context);

            setAction(views, context, id, resourceId(context, "id", "widget_prev"), WidgetActionReceiver.ACTION_PREVIOUS);
            setAction(views, context, id, resourceId(context, "id", "widget_play"), WidgetActionReceiver.ACTION_PLAY_PAUSE);
            setAction(views, context, id, resourceId(context, "id", "widget_next"), WidgetActionReceiver.ACTION_NEXT);
            if (layout == resourceId(context, "layout", "hm_widget_glass_pair_compact")) {
                setAction(views, context, id, resourceId(context, "id", "widget_shuffle"), WidgetActionReceiver.ACTION_OPEN_PLAYER);
                setAction(views, context, id, resourceId(context, "id", "widget_repeat"), WidgetActionReceiver.ACTION_OPEN_PLAYER);
                views.setTextViewText(resourceId(context, "id", "widget_play"), isPlaying ? "Ⅱ" : "▶");
            } else if (layout == resourceId(context, "layout", "hm_widget_glass_pair_medium")) {
                setAction(views, context, id, resourceId(context, "id", "widget_shuffle"), WidgetActionReceiver.ACTION_OPEN_PLAYER);
                setAction(views, context, id, resourceId(context, "id", "widget_repeat"), WidgetActionReceiver.ACTION_OPEN_PLAYER);
                views.setTextViewText(resourceId(context, "id", "widget_play"), isPlaying ? "Ⅱ" : "▶");
                String[] pairLyrics;
                try { pairLyrics = InlineLyricsExtension.getHomeScreenWidgetLyrics(2); }
                catch (Throwable ignored) { pairLyrics = new String[0]; }
                String pairLine = "";
                for (String line : pairLyrics) {
                    if (line == null || line.isEmpty()) continue;
                    if (line.startsWith(String.valueOf((char) 1))) {
                        pairLine = line.substring(1);
                        break;
                    }
                    if (pairLine.isEmpty()) pairLine = line;
                }
                views.setTextViewText(resourceId(context, "id", "widget_lyric_1"), pairLine);
            } else if (type == TYPE_LYRICS) {
                views.setTextViewText(resourceId(context, "id", "widget_play"), isPlaying ? "Ⅱ" : "▶");
                int lines = clamp(prefs.getInt(key(TYPE_LYRICS, "lines"), 3), 2, 4);
                int textSize = clamp(prefs.getInt(key(TYPE_LYRICS, "text_size"), 16), 11, 24);
                views.setTextViewTextSize(resourceId(context, "id", "widget_lyric_1"), TypedValue.COMPLEX_UNIT_SP, textSize);
                views.setTextViewTextSize(resourceId(context, "id", "widget_lyric_2"), TypedValue.COMPLEX_UNIT_SP, textSize);
                views.setTextViewTextSize(resourceId(context, "id", "widget_lyric_3"), TypedValue.COMPLEX_UNIT_SP, textSize);
                views.setTextViewTextSize(resourceId(context, "id", "widget_lyric_4"), TypedValue.COMPLEX_UNIT_SP, textSize);
                setLyricsLineViews(views, context, lines);
            } else {
                views.setTextViewText(resourceId(context, "id", "widget_play"), isPlaying ? "Ⅱ" : "▶");
                int rotation = prefs.getBoolean(key(TYPE_VINYL, "rotation"), true) && isPlaying
                    ? (int) ((android.os.SystemClock.elapsedRealtime() / 1000L * 6L) % 360L) : 0;
                views.setImageViewBitmap(resourceId(context, "id", "vinyl_disc"), getVinylDisc());
                views.setFloat(resourceId(context, "id", "vinyl_disc"), "setRotation", rotation);
            }
            setOpenPlayer(views, context, id, type);
            manager.updateAppWidget(id, views);
        } catch (Throwable error) {
            Log.e(TAG, "Widget update failed id=" + id + " type=" + type, error);
        }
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
        long position = readPosition();
        long duration = durationMs;
        if (duration <= 0L) duration = readDuration();
        int progress = duration <= 0L ? 0 : (int) Math.max(0,
            Math.min(1000L, position * 1000L / duration));
        try { views.setProgressBar(resourceId(context, "id", "widget_progress"), 1000, progress, false); }
        catch (Throwable ignored) {}
        try {
            views.setTextViewText(resourceId(context, "id", "widget_time_position"), formatTime(position));
            views.setTextViewText(resourceId(context, "id", "widget_time_duration"), formatTime(duration));
        } catch (Throwable ignored) {}
    }

    private static void setLyricsLineViews(RemoteViews views, Context context, int count) {
        String[] lines;
        try {
            lines = InlineLyricsExtension.getHomeScreenWidgetLyrics(count);
        } catch (Throwable ignored) {
            lines = new String[0];
        }
        int[] ids = { resourceId(context, "id", "widget_lyric_1"), resourceId(context, "id", "widget_lyric_2"), resourceId(context, "id", "widget_lyric_3"), resourceId(context, "id", "widget_lyric_4") };
        for (int i = 0; i < ids.length; i++) {
            if (i < count && i < lines.length && lines[i] != null && !lines[i].isEmpty()) {
                String text = lines[i];
                boolean active = text.startsWith(String.valueOf((char) 1));
                if (active) text = text.substring(1);
                views.setTextViewText(ids[i], text);
                views.setViewVisibility(ids[i], View.VISIBLE);
                views.setTextColor(ids[i], active ? Color.WHITE : Color.argb(i == 0 || i == count - 1 ? 145 : 205,
                    224, 229, 238));
                views.setFloat(ids[i], "setAlpha", active ? 1f : (i == 0 || i == count - 1 ? 0.62f : 0.82f));
            } else {
                views.setTextViewText(ids[i], "");
                views.setViewVisibility(ids[i], View.GONE);
            }
        }
        if (count == 1) {
            try {
                if (lines.length > 0) views.setTextViewText(resourceId(context, "id", "widget_lyric_1"), lines[0].replace(String.valueOf((char) 1), ""));
            } catch (Throwable ignored) {}
        }
    }

    private static void setAction(RemoteViews views, Context context, int widgetId, int viewId, String action) {
        Intent intent = new Intent(context, WidgetActionReceiver.class);
        intent.setAction("org.ungoogled.samsungmusic.widget." + action);
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        int requestCode = widgetId * 31 + action.hashCode();
        PendingIntent pending = PendingIntent.getBroadcast(context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(viewId, pending);
    }

    private static void setOpenPlayer(RemoteViews views, Context context, int widgetId, int type) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage(MUSIC_PACKAGE);
            if (intent == null) return;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pending = PendingIntent.getActivity(context, widgetId * 97 + type,
                intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(resourceId(context, "id", "widget_title"), pending);
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------------
    // Widget actions and refresh scheduling
    // ---------------------------------------------------------------------

    public static void handleWidgetAction(Context context, String action) {
        if (context == null || action == null) return;
        if (WidgetActionReceiver.ACTION_OPEN_PLAYER.equals(action)) {
            openMusic(context);
            return;
        }
        int keyCode;
        if (WidgetActionReceiver.ACTION_PREVIOUS.equals(action)) keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        else if (WidgetActionReceiver.ACTION_NEXT.equals(action)) keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
        else if (WidgetActionReceiver.ACTION_PLAY_PAUSE.equals(action)) keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        else return;

        try {
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) return;
            long now = System.currentTimeMillis();
            audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
            MAIN.postDelayed(() -> updateAll(context), 220L);
        } catch (Throwable error) {
            Log.w(TAG, "Media key dispatch failed; opening Samsung Music", error);
            openMusic(context);
        }
    }

    private static void openMusic(Context context) {
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(MUSIC_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(launch);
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
            return input == null ? null : BitmapFactory.decodeStream(input);
        } catch (Throwable error) {
            Log.w(TAG, "Artwork URI could not be decoded", error);
            return null;
        }
    }

    private static void persistArtwork(Object model, Bitmap bitmap) {
        Context context = AppContextHolder.get();
        if (context == null || bitmap == null) return;
        try (FileOutputStream output = context.openFileOutput("hm_widget_artwork.png", Context.MODE_PRIVATE)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 90, output);
        } catch (Throwable error) {
            Log.w(TAG, "Artwork cache write failed", error);
        }
    }

    private static void persistTrack(Object model) {
        Context context = AppContextHolder.get();
        if (context == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("widget_current_title", currentTitle)
            .putString("widget_current_artist", currentArtist)
            .putLong("widget_current_duration", durationMs)
            .apply();
    }

    private static Bitmap getArtwork(Context context) {
        Bitmap value = artworkBitmap;
        if (value != null && !value.isRecycled()) return value;
        try {
            File file = new File(context.getFilesDir(), "hm_widget_artwork.png");
            if (file.isFile()) {
                value = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (value != null) {
                    artworkBitmap = value;
                    artworkAccent = sampleAccent(value);
                    return value;
                }
            }
        } catch (Throwable ignored) {}
        value = placeholderArtwork();
        artworkBitmap = value;
        return value;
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

    private static Bitmap createSurface(Context context, int type, String theme, int radius, int opacity) {
        String cacheKey = type + "|" + theme + "|" + radius + "|" + opacity + "|" + artworkAccent;
        synchronized (SURFACE_CACHE) {
            Bitmap cached = SURFACE_CACHE.get(cacheKey);
            if (cached != null && !cached.isRecycled()) return cached;
            Bitmap bitmap = Bitmap.createBitmap(520, 260, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            int base = surfaceColor(type, theme);
            int color = blend(base, artworkAccent, theme.contains("Dynamic") ? 0.34f : 0.10f);
            int alpha = Math.round(255f * opacity / 100f);
            GradientDrawable drawable = new GradientDrawable();
            drawable.setShape(GradientDrawable.RECTANGLE);
            drawable.setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)));
            drawable.setStroke(Math.max(1, dp(context, 1)),
                Color.argb(Math.min(110, alpha / 2), 255, 255, 255));
            drawable.setCornerRadius(dp(context, radius) * 2f);
            drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            drawable.draw(canvas);
            if (SURFACE_CACHE.size() > 18) SURFACE_CACHE.clear();
            SURFACE_CACHE.put(cacheKey, bitmap);
            return bitmap;
        }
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
        try { return Math.max(0L, InlineLyricsExtension.readPlayerPositionMs()); }
        catch (Throwable ignored) { return 0L; }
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

    /** Called by the config Activity to make the Application context available. */
    public static void registerContext(Context context) {
        AppContextHolder.set(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (observedPreferences != prefs) {
            observedPreferences = prefs;
            prefs.registerOnSharedPreferenceChangeListener(WIDGET_PREFS_LISTENER);
        }
        if (!isPlaying) {
            try {
                AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                if (audio != null) isPlaying = audio.isMusicActive();
            } catch (Throwable ignored) {}
        }
        currentTitle = prefs.getString("widget_current_title", currentTitle);
        currentArtist = prefs.getString("widget_current_artist", currentArtist);
        durationMs = prefs.getLong("widget_current_duration", durationMs);
        getArtwork(context);
    }
}
