package app.template.extension;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.util.WeakHashMap;

/**
 * Small, optional inline-lyrics overlay for Samsung Music 16.2.46.0.
 *
 * It reuses Samsung Music's own synced-lyrics data model and the same player
 * position source used by the app's Lyrics V3 controller. Reflection is used
 * because the app's internal model classes are not part of this extension's
 * compile-time API.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class InlineLyricsExtension {
    private static final String TAG = "InlineLyricsExtension";
    private static final long UPDATE_INTERVAL_MS = 250L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<ViewGroup, FrameLayout> OVERLAYS = new WeakHashMap<>();

    private static volatile Object lyricsModel;
    private static volatile long currentTrackId = Long.MIN_VALUE;
    private static ViewGroup activeRoot;
    private static TextView activeText;
    private static boolean tickerScheduled;
    private static String lastRenderFailureSignature;
    private static int lastRenderedLineIndex = Integer.MIN_VALUE;

    private static final Runnable TICKER = new Runnable() {
        @Override
        public void run() {
            renderCurrentLine();
            if (activeRoot != null) {
                MAIN.postDelayed(this, UPDATE_INTERVAL_MS);
            } else {
                tickerScheduled = false;
            }
        }
    };

    private InlineLyricsExtension() {
    }

    /**
     * Called at the beginning of Samsung Music's Full Player setup method.
     * Posting defers overlay creation until that method has finished adding its own views,
     * while preserving the original ViewGroup before Samsung Music reuses the parameter register.
     */
    public static void attachAfter(ViewGroup root) {
        if (root == null) {
            return;
        }
        Log.i(TAG, "attachAfter: root=" + root.getClass().getName()
            + ", attached=" + root.isAttachedToWindow());
        boolean posted = root.post(() -> {
            Log.i(TAG, "attachAfter callback executed");
            attach(root);
        });
        if (!posted) {
            Log.w(TAG, "attachAfter: View.post returned false");
        }
    }

    /** Called after the Full Player scene has been attached. */
    public static void attach(ViewGroup root) {
        if (root == null) {
            return;
        }

        if (Looper.myLooper() != Looper.getMainLooper()) {
            root.post(() -> attach(root));
            return;
        }

        if (activeRoot != null && activeRoot != root) {
            removeOverlay(activeRoot);
        }

        TextView nextText;
        try {
            nextText = findOrCreateTextView(root);
        } catch (RuntimeException ignored) {
            // An unsupported container should disable the visual feature, not crash playback.
            Log.e(TAG, "attach: could not create overlay", ignored);
            activeRoot = null;
            activeText = null;
            return;
        }

        activeRoot = root;
        activeText = nextText;
        Log.i(TAG, "attach: overlay ready; root=" + root.getClass().getName()
            + ", children=" + root.getChildCount());

        if (!tickerScheduled) {
            tickerScheduled = true;
            MAIN.removeCallbacks(TICKER);
            MAIN.post(TICKER);
        }
    }

    /** Called when the Full Player scene is detached. */
    public static void detach(ViewGroup root) {
        if (root == null) {
            return;
        }

        if (Looper.myLooper() != Looper.getMainLooper()) {
            root.post(() -> detach(root));
            return;
        }

        Log.i(TAG, "detach called; root=" + root.getClass().getName());
        removeOverlay(root);
        if (activeRoot == root) {
            activeRoot = null;
            activeText = null;
            MAIN.removeCallbacks(TICKER);
            tickerScheduled = false;
        }
    }

    /**
     * Called for every Full Player metadata event. Samsung Music can repeat the
     * same metadata event, so clear the active model only when its media id changes.
     */
    public static void onMetadata(Object metadata) {
        if (metadata == null) {
            return;
        }
        try {
            long nextTrackId = ((Number) invoke(metadata, "a", new Class<?>[]{})).longValue();
            if (nextTrackId != currentTrackId) {
                Log.i(TAG, "metadata track changed; clearing previous lyric model");
                currentTrackId = nextTrackId;
                clearLyrics();
            }
        } catch (Exception ignored) {
            // Metadata inspection is best-effort; do not affect playback.
        }
    }

    /** Called after Samsung Music finishes loading a lyric model. */
    public static void setLyrics(Object model) {
        lyricsModel = model;
        lastRenderedLineIndex = Integer.MIN_VALUE;
        lastRenderFailureSignature = null;
        Log.i(TAG, model == null
            ? "setLyrics called with null model"
            : "setLyrics received model type=" + model.getClass().getName());
    }

    /** Clears the active model when a new track starts. */
    public static void clearLyrics() {
        lyricsModel = null;
        TextView textView = activeText;
        if (textView != null) {
            textView.post(() -> {
                if (textView == activeText) {
                    textView.setText("");
                    textView.setVisibility(View.GONE);
                }
            });
        }
    }

    private static TextView findOrCreateTextView(ViewGroup root) {
        FrameLayout overlay = OVERLAYS.get(root);
        if (overlay != null && overlay.getParent() == root && overlay.getChildCount() > 0) {
            return (TextView) overlay.getChildAt(0);
        }

        Context context = root.getContext();
        overlay = new FrameLayout(context);
        overlay.setClipChildren(false);
        overlay.setClipToPadding(false);
        overlay.setClickable(false);
        overlay.setFocusable(false);
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        // A full-size transparent layer lets the lyric card sit above the existing player UI
        // without changing the app's own layout hierarchy or intercepting touch events.
        root.addView(
            overlay,
            new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        );
        OVERLAYS.put(root, overlay);

        TextView textView = new TextView(context);
        textView.setTextColor(Color.WHITE);
        textView.setTextSize(15.0f);
        textView.setGravity(Gravity.CENTER);
        textView.setMaxLines(2);
        textView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        textView.setLineSpacing(dp(context, 2), 1.0f);
        textView.setPadding(dp(context, 18), dp(context, 11), dp(context, 18), dp(context, 11));
        textView.setClickable(false);
        textView.setFocusable(false);
        textView.setVisibility(View.GONE);
        textView.setShadowLayer(
            dp(context, 1.5f),
            0.0f,
            dp(context, 1),
            Color.argb(150, 0, 0, 0)
        );

        // A light, warm translucent gradient creates a glass-like surface while
        // allowing Samsung Music's live background colours to remain visible.
        GradientDrawable background = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
                Color.argb(62, 255, 255, 255),
                Color.argb(28, 255, 255, 255),
                Color.argb(44, 224, 205, 184)
            }
        );
        background.setCornerRadius(dp(context, 22));
        background.setStroke(dp(context, 1), Color.argb(92, 255, 255, 255));
        textView.setBackground(background);
        textView.setElevation(dp(context, 8));

        FrameLayout.LayoutParams textParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
        );
        textParams.leftMargin = dp(context, 28);
        textParams.rightMargin = dp(context, 28);
        // Keep lyrics in the open space between track metadata and playback controls,
        // never over the seek bar. The value is in dp and scales with screen density.
        textParams.bottomMargin = dp(context, 235);
        overlay.addView(textView, textParams);

        return textView;
    }

    private static void removeOverlay(ViewGroup root) {
        FrameLayout overlay = OVERLAYS.remove(root);
        if (overlay != null && overlay.getParent() == root) {
            try {
                root.removeView(overlay);
            } catch (RuntimeException ignored) {
                // Detachment is best-effort; the player must remain unaffected.
            }
        }
    }

    private static void renderCurrentLine() {
        TextView textView = activeText;
        Object model = lyricsModel;

        if (textView == null || model == null) {
            hideText(textView);
            return;
        }

        try {
            long positionMs = readPlayerPositionMs();
            int lineIndex = ((Number) invoke(model, "u0", new Class<?>[]{long.class}, positionMs)).intValue();
            if (lineIndex < 0) {
                hideText(textView);
                return;
            }

            Object line = invoke(model, "t0", new Class<?>[]{int.class}, lineIndex);
            if (line == null) {
                hideText(textView);
                return;
            }

            // Samsung Music's own Lyrics V3 updater reads line text via toString().
            String lyric = line.toString().trim();
            if (lyric.isEmpty()) {
                hideText(textView);
                return;
            }

            if (!lyric.contentEquals(textView.getText())) {
                textView.setText(lyric);
                if (lineIndex != lastRenderedLineIndex) {
                    Log.i(TAG, "Rendered synced lyric line; index=" + lineIndex
                        + ", chars=" + lyric.length());
                    lastRenderedLineIndex = lineIndex;
                }
            }
            lastRenderFailureSignature = null;
            if (textView.getVisibility() != View.VISIBLE) {
                textView.setVisibility(View.VISIBLE);
            }
        } catch (Exception error) {
            Throwable cause = error instanceof InvocationTargetException
                && ((InvocationTargetException) error).getCause() != null
                ? ((InvocationTargetException) error).getCause()
                : error;
            String signature = cause.getClass().getName() + ":" + cause.getMessage();
            if (!signature.equals(lastRenderFailureSignature)) {
                lastRenderFailureSignature = signature;
                Log.e(TAG, "renderCurrentLine failed; model="
                    + model.getClass().getName() + ", error=" + signature, cause);
            }
            hideText(textView);
        }
    }

    private static void hideText(TextView textView) {
        if (textView != null && textView.getVisibility() != View.GONE) {
            textView.setVisibility(View.GONE);
        }
    }

    /**
     * Mirrors the same source chain found in Lyrics V3's time-to-line lookup:
     * service-v3.a.b -> player.x.a -> player.k.b -> player.source.v.position().
     */
    private static long readPlayerPositionMs() throws Exception {
        Object playerRepository = readStaticField(
            "com.samsung.android.app.musiclibrary.core.service.v3.a",
            "b"
        );
        Object player = readField(playerRepository, "a");
        Object source = readField(player, "b");
        Object position = invoke(source, "position", new Class<?>[]{});
        return ((Number) position).longValue();
    }

    private static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object... args)
        throws Exception {
        Method method = findMethod(target.getClass(), name, parameterTypes);
        return method.invoke(target, args);
    }

    private static Method findMethod(Class<?> type, String name, Class<?>[] parameterTypes)
        throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameterTypes);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
            }

            for (Class<?> implementedInterface : current.getInterfaces()) {
                Method method = findInterfaceMethod(implementedInterface, name, parameterTypes);
                if (method != null) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private static Method findInterfaceMethod(Class<?> type, String name, Class<?>[] parameterTypes) {
        try {
            return type.getDeclaredMethod(name, parameterTypes);
        } catch (NoSuchMethodException ignored) {
            for (Class<?> parent : type.getInterfaces()) {
                Method method = findInterfaceMethod(parent, name, parameterTypes);
                if (method != null) {
                    return method;
                }
            }
            return null;
        }
    }

    private static Object readStaticField(String className, String fieldName) throws Exception {
        Class<?> type = Class.forName(className);
        Field field = findField(type, fieldName);
        return field.get(null);
    }

    private static Object readField(Object target, String fieldName) throws Exception {
        Field field = findField(target.getClass(), fieldName);
        return field.get(target);
    }

    private static Field findField(Class<?> type, String fieldName) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + fieldName);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
