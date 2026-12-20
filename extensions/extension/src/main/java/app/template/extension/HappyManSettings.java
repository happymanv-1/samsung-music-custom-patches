package app.template.extension;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

/**
 * Adds Happy Man Patches to Samsung Music's existing AndroidX preference screen.
 *
 * The target Samsung Music build has an obfuscated PreferenceFragmentCompat subclass.
 * This class resolves its PreferenceScreen and PreferenceGroup through the existing
 * preference tree, then adds a regular native Preference row. No extra Activity or
 * manifest entry is required.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class HappyManSettings {
    private static final String TAG = "HappyManSettings";
    private static final String CATEGORY_KEY = "happymanv_patches_category";
    private static final String ENTRY_KEY = "happymanv_patches_entry";
    private static final String PREFS_NAME = "happymanv_patches";
    private static final String KEY_BLUR = "glass_blur_radius";
    private static final String KEY_OPACITY = "glass_opacity";
    private static final int DEFAULT_BLUR = 18;
    private static final int DEFAULT_OPACITY = 32;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<Object, Boolean> INSTALLING = new WeakHashMap<>();

    private HappyManSettings() {
    }

    /** Called from Samsung Music Settings Fragment onViewCreated. */
    public static void installSettingsEntry(Object fragment) {
        if (fragment == null) return;
        MAIN.postDelayed(() -> tryInstall(fragment, 0), 350L);
    }

    /** Return true when this is our Settings row and its click has been handled. */
    public static boolean onPreferenceClicked(Object fragment, Object preference) {
        if (preference == null) return false;
        try {
            Object key = readField(preference, "l");
            if (!ENTRY_KEY.equals(key)) return false;
            Context context = contextOf(fragment);
            if (context == null) return true;
            showSettingsDialog(context);
            return true;
        } catch (Exception error) {
            Log.e(TAG, "Could not handle settings preference click", error);
            return false;
        }
    }

    public static int getBlurRadius(Context context) {
        return preferences(context).getInt(KEY_BLUR, DEFAULT_BLUR);
    }

    public static int getOpacity(Context context) {
        return preferences(context).getInt(KEY_OPACITY, DEFAULT_OPACITY);
    }

    private static void tryInstall(Object fragment, int attempt) {
        if (fragment == null) return;
        try {
            Object existing = findPreference(fragment, ENTRY_KEY);
            if (existing != null) {
                INSTALLING.put(fragment, Boolean.TRUE);
                return;
            }

            Object anchor = findPreference(fragment, "my_music_mode_option");
            if (anchor == null) anchor = findPreference(fragment, "more_settings");
            Object screen = anchor == null ? findPreferenceScreenDeep(fragment, 0) : findRootScreen(anchor);
            if (screen == null) {
                if (attempt < 6) {
                    MAIN.postDelayed(() -> tryInstall(fragment, attempt + 1), 300L);
                } else {
                    Log.w(TAG, "PreferenceScreen not found after retries");
                }
                return;
            }

            Context context = contextOf(fragment);
            if (context == null) {
                if (attempt < 6) MAIN.postDelayed(() -> tryInstall(fragment, attempt + 1), 300L);
                return;
            }

            Class<?> categoryClass = Class.forName("androidx.preference.PreferenceCategory");
            Class<?> preferenceClass = Class.forName("androidx.preference.Preference");
            Constructor<?> categoryConstructor = categoryClass.getConstructor(Context.class);
            Constructor<?> preferenceConstructor = preferenceClass.getConstructor(Context.class);
            Object category = categoryConstructor.newInstance(context);
            Object entry = preferenceConstructor.newInstance(context);

            setPreferenceFields(category, "happymanv", CATEGORY_KEY,
                "Glass appearance, lyrics and playback cards.", Integer.MAX_VALUE - 10);
            setPreferenceFields(entry, "Happy Man Patches", ENTRY_KEY,
                "Blur, transparency and live glass preview.", Integer.MAX_VALUE - 9);

            addPreference(screen, category);
            addPreference(category, entry);
            notifyPreferenceChanged(category);
            notifyPreferenceChanged(entry);
            INSTALLING.put(fragment, Boolean.TRUE);
            Log.i(TAG, "Happy Man Patches preference added to Samsung Music Settings");
        } catch (Exception error) {
            Log.e(TAG, "Could not install Happy Man Patches preference", error);
            if (attempt < 6) {
                MAIN.postDelayed(() -> tryInstall(fragment, attempt + 1), 350L);
            }
        }
    }

    private static Object findPreference(Object fragment, String key) {
        if (fragment == null || key == null) return null;
        for (Class<?> type = fragment.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterTypes().length == 1
                    && method.getParameterTypes()[0] == String.class
                    && "androidx.preference.Preference".equals(method.getReturnType().getName())) {
                    try {
                        method.setAccessible(true);
                        return method.invoke(fragment, key);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return null;
    }

    private static Object findRootScreen(Object preference) {
        Object current = preference;
        for (int i = 0; i < 12 && current != null; i++) {
            if ("androidx.preference.PreferenceScreen".equals(current.getClass().getName())) {
                return current;
            }
            Object parent = null;
            try {
                parent = readField(current, "h0");
            } catch (Exception ignored) {
            }
            current = parent;
        }
        return null;
    }

    private static Object findPreferenceScreenDeep(Object value, int depth) {
        if (value == null || depth > 5) return null;
        if ("androidx.preference.PreferenceScreen".equals(value.getClass().getName())) return value;
        Package pkg = value.getClass().getPackage();
        String packageName = pkg == null ? "" : pkg.getName();
        if (!(packageName.startsWith("androidx.preference")
            || packageName.startsWith("androidx.compose.runtime"))) {
            return null;
        }

        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType().isPrimitive() || field.getType().isEnum()) continue;
                try {
                    field.setAccessible(true);
                    Object nested = field.get(value);
                    if (nested == value) continue;
                    Object found = findPreferenceScreenDeep(nested, depth + 1);
                    if (found != null) return found;
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private static void addPreference(Object group, Object preference) throws Exception {
        Class<?> preferenceClass = Class.forName("androidx.preference.Preference");
        for (Class<?> type = group.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 1 && params[0].isAssignableFrom(preferenceClass)
                    && method.getReturnType() == Void.TYPE) {
                    method.setAccessible(true);
                    method.invoke(group, preference);
                    return;
                }
            }
        }
        throw new NoSuchMethodException("PreferenceGroup.addPreference(Preference)");
    }

    private static void setPreferenceFields(
        Object preference,
        CharSequence title,
        String key,
        CharSequence summary,
        int order
    ) throws Exception {
        setField(preference, "h", title);   // Preference title
        setField(preference, "i", summary); // Preference summary
        setField(preference, "l", key);     // Preference key
        setField(preference, "j", order);   // Preference order
    }

    private static void notifyPreferenceChanged(Object preference) {
        try {
            Method method = preference.getClass().getMethod("l");
            method.invoke(preference);
        } catch (Exception ignored) {
        }
    }

    private static Context contextOf(Object fragment) {
        if (fragment == null) return null;
        for (String name : new String[] {"requireContext", "getContext"}) {
            try {
                Method method = fragment.getClass().getMethod(name);
                Object result = method.invoke(fragment);
                if (result instanceof Context) return (Context) result;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static void showSettingsDialog(Context context) {
        SharedPreferences stored = preferences(context);
        int originalBlur = stored.getInt(KEY_BLUR, DEFAULT_BLUR);
        int originalOpacity = stored.getInt(KEY_OPACITY, DEFAULT_OPACITY);

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int horizontal = dp(context, 20);
        content.setPadding(horizontal, dp(context, 14), horizontal, dp(context, 18));
        scroll.addView(content, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        TextView heading = text(context, "happymanv", 20, true);
        content.addView(heading, matchWrap());
        TextView subtitle = text(context, "Samsung Music • Glass & lyrics", 13, false);
        subtitle.setAlpha(0.72f);
        LinearLayout.LayoutParams subtitleParams = matchWrap();
        subtitleParams.topMargin = dp(context, 3);
        content.addView(subtitle, subtitleParams);

        GlassPreviewView preview = new GlassPreviewView(context);
        LinearLayout.LayoutParams previewParams = matchWrap();
        previewParams.height = dp(context, 164);
        previewParams.topMargin = dp(context, 18);
        previewParams.bottomMargin = dp(context, 22);
        content.addView(preview, previewParams);

        TextView blurLabel = text(context, "", 14, true);
        content.addView(blurLabel, matchWrap());
        SeekBar blurSeek = new SeekBar(context);
        blurSeek.setMax(40);
        blurSeek.setProgress(originalBlur);
        LinearLayout.LayoutParams blurSeekParams = matchWrap();
        blurSeekParams.topMargin = dp(context, 3);
        blurSeekParams.bottomMargin = dp(context, 14);
        content.addView(blurSeek, blurSeekParams);

        TextView opacityLabel = text(context, "", 14, true);
        content.addView(opacityLabel, matchWrap());
        SeekBar opacitySeek = new SeekBar(context);
        opacitySeek.setMax(80);
        opacitySeek.setProgress(originalOpacity);
        LinearLayout.LayoutParams opacitySeekParams = matchWrap();
        opacitySeekParams.topMargin = dp(context, 3);
        content.addView(opacitySeek, opacitySeekParams);

        final int[] values = new int[] {originalBlur, originalOpacity};
        Runnable update = () -> {
            blurLabel.setText("Backdrop blur  •  " + values[0] + " dp");
            opacityLabel.setText("Glass tint  •  " + values[1] + "%");
            preview.setSettings(values[0], values[1]);
        };
        blurSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                values[0] = value;
                update.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        opacitySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                values[1] = value;
                update.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        update.run();

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = dp(context, 20);
        content.addView(actions, actionsParams);

        Button reset = new Button(context);
        reset.setText("Reset");
        Button cancel = new Button(context);
        cancel.setText("Cancel");
        Button save = new Button(context);
        save.setText("Save");
        actions.addView(reset, buttonParams(context));
        actions.addView(cancel, buttonParams(context));
        actions.addView(save, buttonParams(context));

        AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle("Happy Man Patches")
            .setView(scroll)
            .create();

        reset.setOnClickListener(v -> {
            blurSeek.setProgress(DEFAULT_BLUR);
            opacitySeek.setProgress(DEFAULT_OPACITY);
        });
        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> {
            stored.edit()
                .putInt(KEY_BLUR, values[0])
                .putInt(KEY_OPACITY, values[1])
                .apply();
            InlineLyricsExtension.updateGlassSettings(values[0], values[1]);
            dialog.dismiss();
        });
        dialog.setOnShowListener(ignored -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                );
            }
        });
        dialog.show();
    }

    private static TextView text(Context context, String value, int sizeSp, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(sizeSp);
        if (bold) view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        return view;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
    }

    private static LinearLayout.LayoutParams buttonParams(Context context) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            0, dp(context, 48), 1.0f
        );
        params.leftMargin = dp(context, 3);
        params.rightMargin = dp(context, 3);
        return params;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static Object readField(Object target, String name) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(target.getClass().getName() + "." + name);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(target.getClass().getName() + "." + name);
    }
}
