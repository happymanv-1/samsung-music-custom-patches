package app.template.extension;

import android.content.Context;
import android.content.ContextWrapper;
import android.app.Activity;
import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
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
    private static final int FALLBACK_GLASS_COLOR = Color.rgb(78, 55, 52);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<ViewGroup, FrameLayout> OVERLAYS = new WeakHashMap<>();
    private static final WeakHashMap<ViewGroup, PlayerRootAttachListener> DETACH_LISTENERS =
        new WeakHashMap<>();
    private static final WeakHashMap<ViewGroup, CardPositionObserver> POSITION_OBSERVERS =
        new WeakHashMap<>();
    private static final int SEEK_BAR_VIEW_ID = 0x7f0b04f2;

    private static volatile Object lyricsModel;
    private static volatile long currentTrackId = Long.MIN_VALUE;
    private static ViewGroup activeRoot;
    private static TextView activeText;
    private static boolean tickerScheduled;
    private static String lastRenderFailureSignature;
    private static int lastRenderedLineIndex = Integer.MIN_VALUE;
    private static int activeGlassColor = FALLBACK_GLASS_COLOR;
    private static WeakReference<View> activeMiniPlayerView = new WeakReference<>(null);
    private static WeakReference<Object> activeMiniPlayerController = new WeakReference<>(null);
    private static WeakReference<Object> activeMiniPlayerAlbumController = new WeakReference<>(null);
    private static WeakReference<Object> activeFullPlayerController = new WeakReference<>(null);
    private static WeakReference<ViewGroup> fullPlayerRootRef = new WeakReference<>(null);
    private static boolean lyricsOpenedFromCard;
    private static boolean nativeLyricsWasVisible;
    private static volatile long latestPlayerPositionMs = -1L;

    private static final WeakHashMap<ViewGroup, NativeLyricsBackCallbackState>
        NATIVE_LYRICS_BACK_CALLBACKS = new WeakHashMap<>();
    private static final WeakHashMap<ViewGroup, NativeLyricsSyncStartObserver>
        NATIVE_LYRICS_SYNC_START_OBSERVERS = new WeakHashMap<>();
    private static long fullPlayerAttachGeneration;
    private static boolean fullPlayerSceneActive;

    private static int glassBlurRadiusDp = 18;
    private static int glassOpacityPercent = 32;
    private static final WeakHashMap<View, GlassBackdropDrawable> GLASS_BACKDROPS = new WeakHashMap<>();

    private static final class PlayerRootAttachListener
        implements View.OnAttachStateChangeListener {

        private final WeakReference<ViewGroup> rootRef;
        private final WeakReference<Object> controllerRef;

        PlayerRootAttachListener(ViewGroup root, Object controller) {
            rootRef = new WeakReference<>(root);
            controllerRef = new WeakReference<>(controller);
        }

        boolean belongsTo(Object controller) {
            return controllerRef.get() == controller;
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            ViewGroup root = rootRef.get();
            Object controller = controllerRef.get();
            if (root == null || controller == null) return;
            if (!fullPlayerSceneActive
                || fullPlayerRootRef.get() != root
                || activeFullPlayerController.get() != controller) return;
            attach(root);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            ViewGroup root = rootRef.get();
            Object controller = controllerRef.get();
            if (root == null || controller == null) return;
            if (fullPlayerRootRef.get() != root
                || activeFullPlayerController.get() != controller) return;
            // Samsung detaches the Full Player root while switching to its native Lyrics
            // scene. Keep only our passive card overlay alive during that transition; the
            // native LyricsView remains in Samsung's original parent and owns its lifecycle.
            if (fullPlayerSceneActive && lyricsOpenedFromCard && nativeLyricsWasVisible) {
                hideText(activeText);
                MAIN.removeCallbacks(TICKER);
                tickerScheduled = false;
                Log.i(TAG, "Full Player root detached for native Lyrics; preserving Samsung hierarchy");
                return;
            }
            detach(root);
        }
    }

    private static final class CardPositionObserver {
        private final WeakReference<ViewGroup> rootRef;
        private final WeakReference<TextView> cardRef;
        private WeakReference<View> anchorRef = new WeakReference<>(null);

        private final View.OnLayoutChangeListener rootLayoutListener =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                updateAnchorAndPosition();

        private final View.OnLayoutChangeListener anchorLayoutListener =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                updatePosition();

        CardPositionObserver(ViewGroup root, TextView card) {
            rootRef = new WeakReference<>(root);
            cardRef = new WeakReference<>(card);
            root.addOnLayoutChangeListener(rootLayoutListener);
            updateAnchorAndPosition();
        }

        private void updateAnchorAndPosition() {
            ViewGroup root = rootRef.get();
            if (root == null) return;
            View nextAnchor = root.findViewById(SEEK_BAR_VIEW_ID);
            View previousAnchor = anchorRef.get();

            if (nextAnchor != previousAnchor) {
                if (previousAnchor != null) {
                    previousAnchor.removeOnLayoutChangeListener(anchorLayoutListener);
                }
                anchorRef = new WeakReference<>(nextAnchor);
                if (nextAnchor != null) {
                    nextAnchor.addOnLayoutChangeListener(anchorLayoutListener);
                }
            }
            updatePosition();
        }

        private void updatePosition() {
            ViewGroup root = rootRef.get();
            TextView card = cardRef.get();
            if (root == null || card == null || root.getHeight() <= 0) return;

            ViewGroup.LayoutParams rawParams = card.getLayoutParams();
            // The card is inside our FrameLayout. Never cast Samsung's ConstraintLayout params.
            if (!(rawParams instanceof FrameLayout.LayoutParams)) return;

            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) rawParams;
            View anchor = anchorRef.get();
            int desiredBottomMargin;

            if (anchor != null && anchor.getHeight() > 0) {
                int[] rootPosition = new int[2];
                int[] anchorPosition = new int[2];
                root.getLocationInWindow(rootPosition);
                anchor.getLocationInWindow(anchorPosition);
                int anchorTopInRoot = anchorPosition[1] - rootPosition[1];
                desiredBottomMargin = root.getHeight()
                    - anchorTopInRoot + dp(root.getContext(), 12);
            } else {
                // Temporary layout fallback; the anchor listener replaces it after measurement.
                desiredBottomMargin = Math.round(root.getHeight() * 0.22f);
            }

            desiredBottomMargin = Math.max(dp(root.getContext(), 8), desiredBottomMargin);
            if (params.bottomMargin != desiredBottomMargin) {
                params.bottomMargin = desiredBottomMargin;
                card.setLayoutParams(params);
            }
        }

        void release() {
            ViewGroup root = rootRef.get();
            View anchor = anchorRef.get();
            if (root != null) root.removeOnLayoutChangeListener(rootLayoutListener);
            if (anchor != null) anchor.removeOnLayoutChangeListener(anchorLayoutListener);
            rootRef.clear();
            cardRef.clear();
            anchorRef.clear();
        }
    }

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

    private static void enableNativeSyncedLyrics(View nativeLyricsView) {
        if (nativeLyricsView == null) return;
        try {
            Method method = findMethod(
                nativeLyricsView.getClass(),
                "setSyncedLyricEnabled",
                new Class<?>[] { boolean.class }
            );
            method.invoke(nativeLyricsView, true);
            Log.i(TAG, "Enabled Samsung LyricsView synced-line highlighting");
        } catch (Exception error) {
            Log.e(TAG, "Could not enable Samsung synced-line highlighting", error);
        }
    }

    /**
     * Waits for Samsung's real LyricsView to complete its first fullscreen measure/layout
     * before restarting its own Choreographer-driven sync loop. Calling f(0) from a plain
     * root.post() can run before the reparented RecyclerView has a usable viewport.
     */
    private static final class NativeLyricsSyncStartObserver
        implements ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<ViewGroup> rootRef;
        private final WeakReference<Object> controllerRef;
        private final WeakReference<View> lyricsViewRef;
        private ViewTreeObserver observer;
        private int failedAttempts;

        NativeLyricsSyncStartObserver(Object controller, ViewGroup root, View lyricsView) {
            controllerRef = new WeakReference<>(controller);
            rootRef = new WeakReference<>(root);
            lyricsViewRef = new WeakReference<>(lyricsView);
        }

        void install() {
            ViewGroup root = rootRef.get();
            if (root == null) {
                release();
                return;
            }
            observer = root.getViewTreeObserver();
            if (!observer.isAlive()) {
                Log.w(TAG, "Cannot wait for fullscreen Lyrics pre-draw: root observer is not alive");
                release();
                return;
            }
            observer.addOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            ViewGroup root = rootRef.get();
            Object controller = controllerRef.get();
            View lyricsView = lyricsViewRef.get();
            if (root == null || controller == null || lyricsView == null
                || activeFullPlayerController.get() != controller
                || fullPlayerRootRef.get() != root
                || !lyricsOpenedFromCard || !nativeLyricsWasVisible) {
                release();
                return true;
            }

            // Keep waiting until the moved LyricsView is attached and has its final viewport.
            if (!lyricsView.isAttachedToWindow()
                || lyricsView.getWidth() <= 0
                || lyricsView.getHeight() <= 0
                || !isNativeLyricsVisible()) {
                return true;
            }

            try {
                Object lyricsController = readField(controller, "s");
                enableNativeSyncedLyrics(lyricsView);
                // f(long) starts Samsung's internal frame loop; it is not a position setter.
                invoke(lyricsController, "f", new Class<?>[] { long.class }, 0L);
                Log.i(TAG, "Started Samsung Lyrics V3 sync after fullscreen layout; view="
                    + lyricsView.getWidth() + "x" + lyricsView.getHeight());
                release();
            } catch (Exception error) {
                failedAttempts++;
                if (failedAttempts >= 3) {
                    Log.e(TAG, "Could not start Samsung Lyrics V3 sync after three layout attempts",
                        error);
                    release();
                } else {
                    Log.w(TAG, "Samsung Lyrics V3 sync start failed; retrying next pre-draw",
                        error);
                }
            }
            return true;
        }

        void release() {
            ViewTreeObserver current = observer;
            if (current != null && current.isAlive()) {
                current.removeOnPreDrawListener(this);
            }
            observer = null;
            ViewGroup root = rootRef.get();
            if (root != null) {
                synchronized (NATIVE_LYRICS_SYNC_START_OBSERVERS) {
                    if (NATIVE_LYRICS_SYNC_START_OBSERVERS.get(root) == this) {
                        NATIVE_LYRICS_SYNC_START_OBSERVERS.remove(root);
                    }
                }
            }
            rootRef.clear();
            controllerRef.clear();
            lyricsViewRef.clear();
        }
    }

    private static void releaseNativeLyricsSyncStartObserver(ViewGroup root) {
        if (root == null) return;
        NativeLyricsSyncStartObserver observer;
        synchronized (NATIVE_LYRICS_SYNC_START_OBSERVERS) {
            observer = NATIVE_LYRICS_SYNC_START_OBSERVERS.remove(root);
        }
        if (observer != null) observer.release();
    }

    /**
     * Re-arms Samsung's own Lyrics V3 frame loop only after the fullscreen LyricsView
     * has been reparented and measured. We deliberately do not poll f(position): DEX
     * inspection shows f(long) manages the Choreographer/Handler loop itself.
     */
    private static void restartNativeLyricsPositionLoop(Object fullPlayer, ViewGroup root) {
        if (fullPlayer == null || root == null) return;
        try {
            Object lyricsController = readField(fullPlayer, "s");
            Object nativeView = readField(lyricsController, "g");
            if (!(nativeView instanceof View)) {
                Log.w(TAG, "Cannot start native Lyrics sync: LyricsView is unavailable");
                return;
            }
            releaseNativeLyricsSyncStartObserver(root);
            NativeLyricsSyncStartObserver observer = new NativeLyricsSyncStartObserver(
                fullPlayer, root, (View) nativeView
            );
            synchronized (NATIVE_LYRICS_SYNC_START_OBSERVERS) {
                NATIVE_LYRICS_SYNC_START_OBSERVERS.put(root, observer);
            }
            observer.install();
        } catch (Exception error) {
            Log.e(TAG, "Could not prepare Samsung Lyrics V3 sync start", error);
        }
    }

    private InlineLyricsExtension() {
    }

    /**
     * Called at the beginning of Samsung Music's Full Player setup method.
     * Posting defers overlay creation until that method has finished adding its own views,
     * while preserving the original ViewGroup before Samsung Music reuses the parameter register.
     */
    public static void attachAfter(Object controller, ViewGroup root) {
        if (controller == null || root == null) return;

        ViewGroup previousRoot = fullPlayerRootRef.get();
        if (previousRoot != null && previousRoot != root) {
            removeRootAttachListener(previousRoot);
            detach(previousRoot);
        }

        final long requestGeneration = ++fullPlayerAttachGeneration;
        activeFullPlayerController = new WeakReference<>(controller);
        fullPlayerRootRef = new WeakReference<>(root);
        fullPlayerSceneActive = true;
        loadGlassSettings(root.getContext());

        boolean posted = root.post(() -> {
            if (requestGeneration != fullPlayerAttachGeneration
                || activeFullPlayerController.get() != controller
                || fullPlayerRootRef.get() != root) return;
            attach(root);
        });
        if (!posted) Log.w(TAG, "attachAfter: View.post returned false");
    }

    /** Called after the Full Player scene has been attached. */
    public static void attach(ViewGroup root) {
        if (root == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> attach(root));
            return;
        }

        Object controller = activeFullPlayerController.get();
        if (!fullPlayerSceneActive
            || controller == null || fullPlayerRootRef.get() != root) return;

        if (activeRoot != null && activeRoot != root) {
            TextView oldText = activeText;
            if (oldText != null) GLASS_BACKDROPS.remove(oldText);
            removeOverlay(activeRoot);
        }

        TextView nextText;
        try {
            nextText = findOrCreateTextView(root);
        } catch (RuntimeException error) {
            Log.e(TAG, "attach: could not create overlay", error);
            activeRoot = null;
            activeText = null;
            return;
        }

        activeRoot = root;
        activeText = nextText;
        ensureRootAttachListener(root, controller);
        ensureCardPositionObserver(root, nextText);
        loadGlassSettings(root.getContext());

        // FullPlayer.k.u() is hooked at its return point as well. This attach-time
        // check is a safe fallback in case Samsung recreates its album controller.
        suppressAlbumArtworkLyricsTap(controller);

        Log.i(TAG, "attach: overlay ready; root=" + root.getClass().getName()
            + ", children=" + root.getChildCount());
        scheduleGlassTintUpdate(root, 180L);

        if (!lyricsOpenedFromCard && !tickerScheduled) {
            tickerScheduled = true;
            MAIN.removeCallbacks(TICKER);
            MAIN.post(TICKER);
        }
    }

    private static void ensureRootAttachListener(ViewGroup root, Object controller) {
        synchronized (DETACH_LISTENERS) {
            PlayerRootAttachListener existing = DETACH_LISTENERS.get(root);
            if (existing != null && existing.belongsTo(controller)) return;
            if (existing != null) {
                root.removeOnAttachStateChangeListener(existing);
                DETACH_LISTENERS.remove(root);
            }
            PlayerRootAttachListener listener = new PlayerRootAttachListener(root, controller);
            root.addOnAttachStateChangeListener(listener);
            DETACH_LISTENERS.put(root, listener);
        }
    }

    private static void removeRootAttachListener(ViewGroup root) {
        if (root == null) return;
        PlayerRootAttachListener listener;
        synchronized (DETACH_LISTENERS) {
            listener = DETACH_LISTENERS.remove(root);
        }
        // Unregister unconditionally, even if Android is already dispatching detach.
        if (listener != null) root.removeOnAttachStateChangeListener(listener);
    }

    private static void ensureCardPositionObserver(ViewGroup root, TextView card) {
        if (POSITION_OBSERVERS.containsKey(root)) return;
        POSITION_OBSERVERS.put(root, new CardPositionObserver(root, card));
    }

    private static void releaseCardPositionObserver(ViewGroup root) {
        CardPositionObserver observer = POSITION_OBSERVERS.remove(root);
        if (observer != null) observer.release();
    }

    private static void releaseNativeLyricsCloseObserver(ViewGroup root) {
        if (root == null) return;
        NativeLyricsCloseObserver observer;
        synchronized (NATIVE_LYRICS_CLOSE_OBSERVERS) {
            observer = NATIVE_LYRICS_CLOSE_OBSERVERS.get(root);
        }
        if (observer != null) observer.release();
    }

    /** Internal scene detach: remove our overlay immediately but preserve the Lyrics session. */
    public static void onFullPlayerSceneDetaching(
        Object controller, ViewGroup sceneContainer
    ) {
        if (controller == null || activeFullPlayerController.get() != controller) return;

        // The scene callback's ViewGroup parameter is not guaranteed to be the exact
        // overlay host on every Samsung transition. Use the root captured by createUi.
        ViewGroup root = fullPlayerRootRef.get();
        if (root == null) root = sceneContainer;
        if (root == null) return;

        if (lyricsOpenedFromCard && nativeLyricsWasVisible) {
            // This is the native Lyrics scene transition, not a Full Player exit.
            // Preserve only the extension card host; Samsung's LyricsView stays native.
            hideText(activeText);
            MAIN.removeCallbacks(TICKER);
            tickerScheduled = false;
            Log.i(TAG, "Full Player scene detaching for native Lyrics; Samsung hierarchy preserved");
            return;
        }

        fullPlayerSceneActive = false;
        Log.i(TAG, "Full Player scene detaching outside Lyrics; removing inline overlay");
        detach(root);
    }

    /** Final disposal; unlike detachScene(), release() ends the Full Player controller. */
    public static void onFullPlayerReleased(Object controller) {
        if (controller == null || activeFullPlayerController.get() != controller) return;

        ViewGroup root = fullPlayerRootRef.get();
        if (root != null) {
            removeRootAttachListener(root);
            detach(root);
        } else {
            MAIN.removeCallbacks(TICKER);
            tickerScheduled = false;
        }

        fullPlayerAttachGeneration++;
        fullPlayerSceneActive = false;
        lyricsOpenedFromCard = false;
        nativeLyricsWasVisible = false;
        activeRoot = null;
        activeText = null;
        fullPlayerRootRef.clear();
        activeFullPlayerController = new WeakReference<>(null);
        lyricsModel = null;
        currentTrackId = Long.MIN_VALUE;
        latestPlayerPositionMs = -1L;
        lyricsOpenedFromCard = false;
        nativeLyricsWasVisible = false;
        lastRenderedLineIndex = Integer.MIN_VALUE;
        lastRenderFailureSignature = null;
        Log.i(TAG, "Full Player released; inline lyrics session cleared");
    }

    /**
     * FullPlayer.k.u() installs G9(action=21, lyricsController, fullPlayer) as albumview.k.s.
     * G9.onClick() switches the player state to "albumView"; it is not the Lyrics V3 opener.
     * Samsung's D.a singleton implements albumview.E with a no-op onClick, so installing it
     * disables only the album-art tap callback while leaving the RecyclerView swipe machinery
     * and ViewPager2 navigation intact.
     */
    public static void onAlbumViewCallbackInstalled(Object fullPlayer) {
        suppressAlbumArtworkLyricsTap(fullPlayer);
    }

    private static void suppressAlbumArtworkLyricsTap(Object fullPlayer) {
        if (fullPlayer == null) return;
        try {
            Object albumViewController = readField(fullPlayer, "I");
            if (albumViewController == null) return;

            Field clickCallback = findField(albumViewController.getClass(), "s");
            Object currentCallback = clickCallback.get(albumViewController);
            if (currentCallback == null) return;

            // Do not replace an unrelated Samsung callback. Only suppress the exact G9
            // callback created by FullPlayer.k.u() for this controller.
            if (!"com.google.android.gms.internal.ads.G9".equals(
                    currentCallback.getClass().getName())) return;

            int action = ((Number) readField(currentCallback, "a")).intValue();
            Object callbackLyricsController = readField(currentCallback, "b");
            Object callbackFullPlayer = readField(currentCallback, "c");
            Object activeLyricsController = readField(fullPlayer, "s");

            // DEX 35c register order in FullPlayer.k.u() is
            // {new G9, LyricsController, action=21, FullPlayer}.
            // Verify both owner objects before replacing this exact callback.
            if (action != 21
                || activeLyricsController == null
                || callbackLyricsController != activeLyricsController
                || callbackFullPlayer != fullPlayer
                || !"com.samsung.android.app.music.lyrics.v3.e".equals(
                    activeLyricsController.getClass().getName())) {
                return;
            }

            Object defaultNoOpListener = readStaticField(
                "com.samsung.android.app.music.player.v3.fullplayer.albumview.D", "a"
            );
            if (defaultNoOpListener == null
                || !clickCallback.getType().isInstance(defaultNoOpListener)) {
                Log.w(TAG, "Samsung album-art no-op callback did not match albumview.E");
                return;
            }

            clickCallback.set(albumViewController, defaultNoOpListener);
            Log.i(TAG,
                "Disabled album-art tap source: replaced G9(action=21) with Samsung D.a no-op");
        } catch (Exception error) {
            Log.w(TAG, "Could not disable the album-art tap callback", error);
        }
    }

    /** Called for every Full Player metadata event. Samsung Music can repeat the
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
                ViewGroup root = activeRoot;
                if (root != null) {
                    scheduleGlassTintUpdate(root, 350L);
                }
                scheduleMiniPlayerTintUpdate(350L);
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
        ViewGroup root = activeRoot;
        if (root != null) {
            scheduleGlassTintUpdate(root, 120L);
        }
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
        textView.setClickable(true);
        textView.setFocusable(true);
        textView.setOnClickListener(v -> openNativeLyrics());
        textView.setVisibility(View.GONE);
        textView.setShadowLayer(
            dp(context, 2),
            0.0f,
            dp(context, 1),
            Color.argb(150, 0, 0, 0)
        );

        // The real backdrop is recorded from the parent and clipped to this rounded card.
        GlassBackdropDrawable lyricGlass = new GlassBackdropDrawable(
            textView,
            root,
            overlay,
            activeGlassColor,
            glassBlurRadiusDp,
            glassOpacityPercent,
            dp(context, 22)
        );
        GLASS_BACKDROPS.put(textView, lyricGlass);
        textView.setBackground(lyricGlass);
        textView.setElevation(dp(context, 8));

        FrameLayout.LayoutParams textParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
        );
        textParams.leftMargin = dp(context, 28);
        textParams.rightMargin = dp(context, 28);
        // CardPositionObserver aligns the card above Samsung's actual seek bar.
        textParams.bottomMargin = dp(context, 8);
        overlay.addView(textView, textParams);

        return textView;
    }

    /**
     * Styles the actual inflated Mini Player view held by the Samsung Music
     * controller (field k), not the external scene host (field j).
     */
    public static void styleMiniPlayer(Object controller) {
        if (controller == null) {
            return;
        }
        activeMiniPlayerController = new WeakReference<>(controller);
        try {
            Object albumController = readField(controller, "m");
            if (albumController != null) {
                activeMiniPlayerAlbumController = new WeakReference<>(albumController);
            }
            Object host = readField(controller, "j");
            if (host instanceof View) {
                loadGlassSettings(((View) host).getContext());
            }
        } catch (Exception ignored) {
        }
        // Wait until Samsung Music has inflated and measured field k before reading it.
        MAIN.postDelayed(() -> resolveMiniPlayerView(controller, 0), 180L);
    }

    private static void resolveMiniPlayerView(Object controller, int attempt) {
        try {
            Object miniPlayerObject = readField(controller, "k");
            if (!(miniPlayerObject instanceof View)) {
                if (attempt < 3) {
                    MAIN.postDelayed(
                        () -> resolveMiniPlayerView(controller, attempt + 1),
                        180L
                    );
                } else {
                    Log.w(TAG, "styleMiniPlayer: controller field k is not a View after retries");
                }
                return;
            }

            View miniPlayerView = (View) miniPlayerObject;
            if ((miniPlayerView.getWidth() <= 0 || miniPlayerView.getHeight() <= 0)
                && attempt < 3) {
                MAIN.postDelayed(
                    () -> resolveMiniPlayerView(controller, attempt + 1),
                    180L
                );
                return;
            }

            activeMiniPlayerView = new WeakReference<>(miniPlayerView);
            applyMiniPlayerGlass(miniPlayerView);
        } catch (Exception error) {
            Log.e(TAG, "styleMiniPlayer: could not read Mini Player view", error);
        }
    }

    private static void scheduleMiniPlayerTintUpdate(long delayMs) {
        MAIN.postDelayed(() -> {
            View miniPlayerView = activeMiniPlayerView.get();
            if (miniPlayerView != null) {
                applyMiniPlayerGlass(miniPlayerView);
            }
        }, delayMs);
    }

    /** Called at the start of MiniPlayerAlbumSwitcher controller's metadata/artwork callback. */
    public static void onMiniPlayerAlbumUpdated(Object albumController) {
        if (albumController == null) return;
        activeMiniPlayerAlbumController = new WeakReference<>(albumController);
        // Glide loads asynchronously; sample the currently displayed ImageSwitcher child
        // after the new drawable has had a chance to arrive.
        scheduleMiniPlayerTintUpdate(450L);
        scheduleMiniPlayerTintUpdate(900L);
    }

    /** Reads the exact current child of Samsung Music's MiniPlayerAlbumSwitcher. */
    private static ImageView currentMiniPlayerArtwork() throws Exception {
        Object albumController = activeMiniPlayerAlbumController.get();
        if (albumController == null) {
            Object controller = activeMiniPlayerController.get();
            if (controller == null) return null;
            albumController = readField(controller, "m");
        }
        Object albumSwitcher = readField(albumController, "a");
        Object currentView = invoke(albumSwitcher, "getCurrentView", new Class<?>[]{});
        return currentView instanceof ImageView ? (ImageView) currentView : null;
    }

    private static void applyMiniPlayerGlass(View miniPlayerView) {
        if (miniPlayerView == null) {
            return;
        }
        try {
            GLASS_BACKDROPS.remove(miniPlayerView);
            ImageView artwork = null;
            try {
                artwork = currentMiniPlayerArtwork();
            } catch (Exception error) {
                Log.w(TAG, "Could not read current album switcher image", error);
            }
            if (artwork == null || artwork.getDrawable() == null) {
                artwork = findLargestArtworkView(miniPlayerView, new long[] { 0L });
            }
            int tint = artwork == null ? FALLBACK_GLASS_COLOR : sampleViewColor(artwork);
            activeGlassColor = tint;

            ViewGroup parent = miniPlayerView.getParent() instanceof ViewGroup
                ? (ViewGroup) miniPlayerView.getParent()
                : null;
            Drawable glass;
            if (parent != null) {
                GlassBackdropDrawable backdrop = new GlassBackdropDrawable(
                    miniPlayerView,
                    parent,
                    miniPlayerView,
                    tint,
                    glassBlurRadiusDp,
                    glassOpacityPercent,
                    dp(miniPlayerView.getContext(), 18)
                );
                GLASS_BACKDROPS.put(miniPlayerView, backdrop);
                glass = backdrop;
            } else {
                GradientDrawable fallback = createGlassBackground(tint, miniPlayerView.getContext());
                fallback.setCornerRadius(dp(miniPlayerView.getContext(), 18));
                glass = fallback;
            }

            miniPlayerView.setBackground(glass);
            miniPlayerView.setClipToOutline(true);
            miniPlayerView.setElevation(dp(miniPlayerView.getContext(), 4));
            miniPlayerView.invalidate();

            Log.i(TAG, "Mini Player glass applied from current album switcher; tint=#"
                + Integer.toHexString(tint));
        } catch (Exception error) {
            Log.e(TAG, "Mini Player glass styling failed", error);
        }
    }

    private static void scheduleGlassTintUpdate(ViewGroup root, long delayMs) {
        if (root == null) {
            return;
        }
        root.postDelayed(() -> updateGlassTint(root), delayMs);
    }

    private static void updateGlassTint(ViewGroup root) {
        if (root == null || root != activeRoot) {
            return;
        }

        ImageView artwork = findLargestArtworkView(root, new long[] { 0L });
        int sampledColor = artwork == null ? FALLBACK_GLASS_COLOR : sampleViewColor(artwork);
        activeGlassColor = sampledColor;

        TextView textView = activeText;
        if (textView != null) {
            GlassBackdropDrawable backdrop = GLASS_BACKDROPS.get(textView);
            if (backdrop != null) {
                backdrop.setTintColor(sampledColor);
            } else {
                textView.setBackground(createGlassBackground(sampledColor, root.getContext()));
            }
        }

        Log.i(TAG, "glass tint updated; source="
            + (artwork == null ? "fallback" : artwork.getClass().getName())
            + ", color=#" + Integer.toHexString(sampledColor));
    }

    private static ImageView findLargestArtworkView(View view, long[] largestArea) {
        ImageView best = null;
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            long area = (long) image.getWidth() * (long) image.getHeight();
            if (image.getVisibility() == View.VISIBLE
                && image.getDrawable() != null
                && image.getWidth() >= dp(image.getContext(), 32)
                && image.getHeight() >= dp(image.getContext(), 32)
                && area > largestArea[0]) {
                largestArea[0] = area;
                best = image;
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView childBest = findLargestArtworkView(group.getChildAt(i), largestArea);
                if (childBest != null) {
                    best = childBest;
                }
            }
        }
        return best;
    }

    /**
     * Samples the largest visible artwork/background ImageView. This is done only
     * on attach and track changes, not on every lyric tick.
     */
    private static int sampleViewColor(ImageView imageView) {
        int sampleSize = 32;
        Bitmap sample = null;
        try {
            sample = Bitmap.createBitmap(sampleSize, sampleSize, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(sample);
            Drawable artwork = imageView.getDrawable();
            if (artwork == null) {
                return FALLBACK_GLASS_COLOR;
            }

            // Sample the artwork drawable itself, not ImageView.draw(). Drawing the
            // whole ImageView also includes its background, padding and overlays,
            // which can swamp the album-art colours with the old dark card colour.
            android.graphics.Rect oldBounds = new android.graphics.Rect(artwork.getBounds());
            artwork.setBounds(0, 0, sampleSize, sampleSize);
            artwork.draw(canvas);
            artwork.setBounds(oldBounds);

            long red = 0L;
            long green = 0L;
            long blue = 0L;
            long count = 0L;
            int[] pixels = new int[sampleSize * sampleSize];
            sample.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize);
            for (int pixel : pixels) {
                if (Color.alpha(pixel) < 48) {
                    continue;
                }
                red += Color.red(pixel);
                green += Color.green(pixel);
                blue += Color.blue(pixel);
                count++;
            }

            if (count == 0L) {
                return FALLBACK_GLASS_COLOR;
            }

            int average = Color.rgb(
                (int) (red / count),
                (int) (green / count),
                (int) (blue / count)
            );
            float[] hsv = new float[3];
            Color.colorToHSV(average, hsv);
            // Preserve the artwork's hue while keeping the glass muted and readable.
            hsv[1] = Math.max(0.16f, Math.min(0.48f, hsv[1] * 1.18f));
            hsv[2] = Math.max(0.18f, Math.min(0.48f, hsv[2] * 0.78f));
            return Color.HSVToColor(hsv);
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not sample artwork color; using fallback", error);
            return FALLBACK_GLASS_COLOR;
        } finally {
            if (sample != null && !sample.isRecycled()) {
                sample.recycle();
            }
        }
    }

    private static GradientDrawable createGlassBackground(int baseColor, Context context) {
        int highlight = blendColor(baseColor, Color.WHITE, 0.22f);
        int shadow = blendColor(baseColor, Color.BLACK, 0.16f);
        GradientDrawable background = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
                withAlpha(highlight, 76),
                withAlpha(baseColor, 58),
                withAlpha(shadow, 72)
            }
        );
        background.setCornerRadius(dp(context, 22));
        background.setStroke(
            dp(context, 1),
            Color.argb(108, 255, 255, 255)
        );
        return background;
    }

    private static int blendColor(int from, int to, float amount) {
        float t = Math.max(0.0f, Math.min(1.0f, amount));
        int red = Math.round(Color.red(from) * (1.0f - t) + Color.red(to) * t);
        int green = Math.round(Color.green(from) * (1.0f - t) + Color.green(to) * t);
        int blue = Math.round(Color.blue(from) * (1.0f - t) + Color.blue(to) * t);
        return Color.rgb(red, green, blue);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(
            alpha,
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        );
    }

    /**
     * Removes only our overlay when the Full Player root is actually detached or released.
     * The native Lyrics transition must not call this: it keeps Samsung's own scene tree intact.
     */
    public static void detach(ViewGroup root) {
        if (root == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> detach(root));
            return;
        }

        // Restore native fullscreen state and clear a pending pre-open visibility snapshot.
        restoreNativeLyricsPresentation(root);
        synchronized (NATIVE_LYRICS_ORIGINAL_VISIBILITY) {
            NATIVE_LYRICS_ORIGINAL_VISIBILITY.remove(root);
        }

        // Release all root-bound observers regardless of whether Android is currently
        // inside its detach dispatch. Do not gate listener cleanup on isAttachedToWindow().
        releaseNativeLyricsCloseObserver(root);
        TextView oldText = activeRoot == root ? activeText : null;
        if (oldText != null) {
            hideText(oldText);
            GLASS_BACKDROPS.remove(oldText);
        }
        removeOverlay(root);
        if (activeRoot == root) {
            activeRoot = null;
            activeText = null;
            MAIN.removeCallbacks(TICKER);
            tickerScheduled = false;
        }
    }

    private static void removeOverlay(ViewGroup root) {
        releaseCardPositionObserver(root);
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
        if (textView == null) return;

        if (isNativeLyricsVisible() || lyricsOpenedFromCard) {
            hideText(textView);
            return;
        }
        if (model == null) {
            hideText(textView);
            return;
        }

        try {
            Object syncedFlag = invoke(model, "I", new Class<?>[]{});
            if (syncedFlag instanceof Boolean && !((Boolean) syncedFlag)) {
                renderPlainLyrics(model, textView);
                return;
            }

            long positionMs = readPlayerPositionMs();
            Object fullPlayer = activeFullPlayerController.get();
            if (fullPlayer == null) {
                hideText(textView);
                return;
            }
            Object lyricsController = readField(fullPlayer, "s");
            Object positionHelper = readField(lyricsController, "p");
            Object timingModel = readField(positionHelper, "b");
            int lineIndex = ((Number) invoke(
                timingModel, "u0", new Class<?>[]{long.class}, positionMs
            )).intValue();
            if (lineIndex < 0) {
                renderPlainLyrics(model, textView);
                return;
            }

            Object line = invoke(model, "t0", new Class<?>[]{int.class}, lineIndex);
            if (line == null) {
                renderPlainLyrics(model, textView);
                return;
            }

            String lyric = line.toString().trim();
            if (lyric.isEmpty()) {
                renderPlainLyrics(model, textView);
                return;
            }
            showCardText(textView, lyric, lineIndex);
        } catch (Exception error) {
            try {
                renderPlainLyrics(model, textView);
            } catch (Exception fallbackError) {
                Throwable cause = error instanceof InvocationTargetException
                    && ((InvocationTargetException) error).getCause() != null
                    ? ((InvocationTargetException) error).getCause()
                    : error;
                String signature = cause.getClass().getName() + ":" + cause.getMessage();
                if (!signature.equals(lastRenderFailureSignature)) {
                    lastRenderFailureSignature = signature;
                    Log.e(TAG, "renderCurrentLine failed; model="
                        + model.getClass().getName() + ", error=" + signature, cause);
                    Log.e(TAG, "Plain-lyrics fallback also failed", fallbackError);
                }
                hideText(textView);
            }
        }
    }

    private static void renderPlainLyrics(Object model, TextView textView) throws Exception {
        int count = ((Number) invoke(model, "getCount", new Class<?>[]{})).intValue();
        StringBuilder lines = new StringBuilder();
        int appended = 0;
        for (int i = 0; i < count && appended < 2; i++) {
            Object line = invoke(model, "t0", new Class<?>[]{int.class}, i);
            if (line == null) continue;
            String value = line.toString().trim();
            if (value.isEmpty()) continue;
            if (lines.length() > 0) lines.append('\n');
            lines.append(value);
            appended++;
        }
        if (lines.length() == 0) {
            hideText(textView);
            return;
        }
        showCardText(textView, lines.toString(), -1);
    }

    private static void showCardText(TextView textView, String lyric, int lineIndex) {
        if (!lyric.contentEquals(textView.getText())) {
            textView.setText(lyric);
            if (lineIndex != lastRenderedLineIndex) {
                Log.i(TAG, "Rendered lyric card; index=" + lineIndex
                    + ", chars=" + lyric.length());
                lastRenderedLineIndex = lineIndex;
            }
        }
        lastRenderFailureSignature = null;
        if (textView.getVisibility() != View.VISIBLE) {
            textView.setVisibility(View.VISIBLE);
        }
    }

    private static boolean isNativeLyricsVisible() {
        Object controller = activeFullPlayerController.get();
        if (controller == null) return false;
        try {
            Object lyricsController = readField(controller, "s");
            Object nativeView = readField(lyricsController, "g");
            if (!(nativeView instanceof View)) return false;
            View view = (View) nativeView;
            // The compact ConstraintLayout slot can still be 1x1 (or not yet measured)
            // when Samsung announces visibility. Do not use width/height as a visibility gate;
            // the fullscreen host supplies MATCH_PARENT dimensions after reparenting.
            return view.getVisibility() == View.VISIBLE
                && view.isShown()
                && view.getAlpha() > 0.02f;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Non-blocking observer injected at the beginning of Samsung's visibility method.
     * It never changes the method's return flow; all Samsung callbacks keep executing.
     */
    public static void onNativeLyricsVisibilityChanging(
        Object lyricsController, boolean visible
    ) {
        Object fullPlayer = activeFullPlayerController.get();
        if (fullPlayer == null) return;
        try {
            if (readField(fullPlayer, "s") != lyricsController) return;
        } catch (Exception error) {
            Log.w(TAG, "Could not verify native Lyrics controller identity", error);
            return;
        }

        if (visible) {
            if (!lyricsOpenedFromCard) return;
            nativeLyricsWasVisible = true;
            hideText(activeText);
            MAIN.removeCallbacks(TICKER);
            tickerScheduled = false;

            // Do not move, wrap, resize, or replace Samsung's LyricsView. Its RecyclerView,
            // adapter, seek listeners, timing model and Choreographer loop must remain in the
            // original Samsung scene so line highlighting and auto-scroll keep working.
            try {
                View nativeView = (View) readField(lyricsController, "g");
                enableNativeSyncedLyrics(nativeView);
            } catch (Exception error) {
                Log.e(TAG, "Could not enable native Samsung lyric synchronization", error);
            }
            Log.i(TAG, "Native Lyrics opened; preserving Samsung's original view hierarchy");
            return;
        }

        if (!lyricsOpenedFromCard) return;
        MAIN.post(() -> {
            ViewGroup root = fullPlayerRootRef.get();
            if (activeFullPlayerController.get() != fullPlayer || root == null
                || !lyricsOpenedFromCard) return;
            Log.i(TAG, "Samsung reported native Lyrics closed; restoring inline card only");
            restoreInlineCardAfterNativeLyrics(fullPlayer, root);
        });
    }

    private static final WeakHashMap<ViewGroup, NativeLyricsCloseObserver>
        NATIVE_LYRICS_CLOSE_OBSERVERS = new WeakHashMap<>();
    private static final WeakHashMap<ViewGroup, Integer>
        NATIVE_LYRICS_ORIGINAL_VISIBILITY = new WeakHashMap<>();

    private static final int NATIVE_LYRICS_HEADER_BACK_ID = 0x7f0b019c;
    private static final int PLAYER_BACKGROUND_FRAME_ID = 0x7f0b00c7;
    private static final int PLAYER_TRANSITION_VIEW_ID = 0x7f0b00c9;

    private static final WeakHashMap<ViewGroup, NativeLyricsPresentationState>
        NATIVE_LYRICS_PRESENTATIONS = new WeakHashMap<>();

    private static final class ViewVisibilityState {
        final View view;
        final int visibility;

        ViewVisibilityState(View view) {
            this.view = view;
            this.visibility = view.getVisibility();
        }

        void restore() {
            view.setVisibility(visibility);
        }
    }

    /**
     * Temporarily hosts Samsung's actual LyricsView in our full-screen FrameLayout.
     * The exact original ConstraintLayout LayoutParams object and child index are retained
     * so restoration puts the same View back into the same parent with the correct subtype.
     */
    private static final class NativeLyricsPresentationState {
        final ViewGroup root;
        final ViewGroup originalParent;
        final FrameLayout overlay;
        final View lyricsView;
        final ViewGroup.LayoutParams originalLayoutParams;
        final int originalIndex;
        final int originalVisibility;
        final View nativeHeader;
        final int originalHeaderVisibility;
        final float originalHeaderTranslationY;
        final float originalAlpha;
        final float originalElevation;
        final boolean overlayClickable;
        final boolean overlayFocusable;
        final int overlayImportantForAccessibility;
        final Drawable overlayBackground;
        final ArrayList<ViewVisibilityState> siblingVisibility = new ArrayList<>();
        final WeakReference<Object> controllerRef;

        NativeLyricsPresentationState(
            ViewGroup root,
            ViewGroup originalParent,
            FrameLayout overlay,
            View lyricsView,
            ViewGroup.LayoutParams originalLayoutParams,
            int originalIndex,
            int originalVisibility,
            View nativeHeader,
            Object controller
        ) {
            this.root = root;
            this.originalParent = originalParent;
            this.overlay = overlay;
            this.lyricsView = lyricsView;
            this.originalLayoutParams = originalLayoutParams;
            this.originalIndex = originalIndex;
            this.originalVisibility = originalVisibility;
            this.nativeHeader = nativeHeader;
            this.originalHeaderVisibility = nativeHeader == null
                ? View.GONE : nativeHeader.getVisibility();
            this.originalHeaderTranslationY = nativeHeader == null
                ? 0.0f : nativeHeader.getTranslationY();
            this.originalAlpha = lyricsView.getAlpha();
            this.originalElevation = lyricsView.getElevation();
            this.overlayClickable = overlay.isClickable();
            this.overlayFocusable = overlay.isFocusable();
            this.overlayImportantForAccessibility =
                overlay.getImportantForAccessibility();
            this.overlayBackground = overlay.getBackground();
            this.controllerRef = new WeakReference<>(controller);
        }
    }

    private static final class NativeLyricsCloseObserver
        implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private final WeakReference<ViewGroup> rootRef;
        private final WeakReference<Object> controllerRef;
        private ViewTreeObserver observer;

        NativeLyricsCloseObserver(Object controller, ViewGroup root) {
            controllerRef = new WeakReference<>(controller);
            rootRef = new WeakReference<>(root);
            root.addOnAttachStateChangeListener(this);
            observer = root.getViewTreeObserver();
            if (observer.isAlive()) observer.addOnPreDrawListener(this);
        }

        @Override
        public boolean onPreDraw() {
            ViewGroup root = rootRef.get();
            Object controller = controllerRef.get();
            if (root == null || controller == null
                || activeFullPlayerController.get() != controller) {
                release();
                return true;
            }
            if (!isNativeLyricsVisible()) {
                release();
                restoreInlineCardAfterNativeLyrics(controller, root);
            }
            return true;
        }

        @Override public void onViewAttachedToWindow(View view) {}

        @Override
        public void onViewDetachedFromWindow(View view) {
            release();
        }

        void release() {
            ViewGroup root = rootRef.get();
            if (root != null) root.removeOnAttachStateChangeListener(this);
            ViewTreeObserver current = observer;
            if (current != null && current.isAlive()) {
                current.removeOnPreDrawListener(this);
            }
            observer = null;
            if (root != null) {
                synchronized (NATIVE_LYRICS_CLOSE_OBSERVERS) {
                    if (NATIVE_LYRICS_CLOSE_OBSERVERS.get(root) == this) {
                        NATIVE_LYRICS_CLOSE_OBSERVERS.remove(root);
                    }
                }
            }
            rootRef.clear();
            controllerRef.clear();
        }
    }

    private static final class NativeLyricsBackCallbackState {
        final Object dispatcher;
        final Object callback;
        final Method unregisterMethod;

        NativeLyricsBackCallbackState(Object dispatcher, Object callback, Method unregisterMethod) {
            this.dispatcher = dispatcher;
            this.callback = callback;
            this.unregisterMethod = unregisterMethod;
        }

        void release() {
            try {
                unregisterMethod.invoke(dispatcher, callback);
            } catch (Exception error) {
                Log.w(TAG, "Could not unregister native Lyrics system Back callback", error);
            }
        }
    }

    /**
     * Consumes Android's system Back gesture while the native LyricsView is fullscreen.
     * Without this callback the Activity can navigate away while our full-size, clickable
     * overlay remains attached above the library screen and blocks all touch input.
     */
    private static void installNativeLyricsBackCallback(Object controller, ViewGroup root) {
        if (Build.VERSION.SDK_INT < 33 || controller == null || root == null) return;

        synchronized (NATIVE_LYRICS_BACK_CALLBACKS) {
            if (NATIVE_LYRICS_BACK_CALLBACKS.containsKey(root)) return;
        }

        try {
            Activity activity = findActivity(root.getContext());
            if (activity == null) {
                Log.w(TAG, "Cannot register Lyrics Back callback: Activity unavailable");
                return;
            }

            Class<?> callbackClass = Class.forName("android.window.OnBackInvokedCallback");
            Class<?> dispatcherClass = Class.forName("android.window.OnBackInvokedDispatcher");
            Object dispatcher = activity.getClass()
                .getMethod("getOnBackInvokedDispatcher")
                .invoke(activity);
            if (dispatcher == null) {
                Log.w(TAG, "Cannot register Lyrics Back callback: dispatcher unavailable");
                return;
            }

            Method register = dispatcherClass.getMethod(
                "registerOnBackInvokedCallback", int.class, callbackClass
            );
            Method unregister = dispatcherClass.getMethod(
                "unregisterOnBackInvokedCallback", callbackClass
            );

            Object callback = Proxy.newProxyInstance(
                callbackClass.getClassLoader(),
                new Class<?>[] { callbackClass },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("onBackInvoked".equals(name)) {
                        closeNativeLyrics(controller);
                        return null;
                    }
                    if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                    if ("equals".equals(name)) {
                        return args != null && args.length == 1 && proxy == args[0];
                    }
                    if ("toString".equals(name)) return "HappyManNativeLyricsBackCallback";
                    return null;
                }
            );

            // PRIORITY_OVERLAY = 1_000_000. The fullscreen Lyrics overlay must consume
            // Back before the Activity or the underlying player/library scene.
            register.invoke(dispatcher, 1_000_000, callback);
            synchronized (NATIVE_LYRICS_BACK_CALLBACKS) {
                NATIVE_LYRICS_BACK_CALLBACKS.put(
                    root, new NativeLyricsBackCallbackState(dispatcher, callback, unregister)
                );
            }
            Log.i(TAG, "Registered Android system Back callback for fullscreen Lyrics");
        } catch (Exception error) {
            Log.e(TAG, "Could not register Android system Back callback", error);
        }
    }

    private static void releaseNativeLyricsBackCallback(ViewGroup root) {
        if (root == null) return;
        NativeLyricsBackCallbackState state;
        synchronized (NATIVE_LYRICS_BACK_CALLBACKS) {
            state = NATIVE_LYRICS_BACK_CALLBACKS.remove(root);
        }
        if (state != null) state.release();
    }

    private static void installNativeLyricsCloseObserver(Object controller, ViewGroup root) {
        synchronized (NATIVE_LYRICS_CLOSE_OBSERVERS) {
            NativeLyricsCloseObserver existing = NATIVE_LYRICS_CLOSE_OBSERVERS.get(root);
            if (existing != null) return;
            NativeLyricsCloseObserver observer = new NativeLyricsCloseObserver(controller, root);
            NATIVE_LYRICS_CLOSE_OBSERVERS.put(root, observer);
        }
    }

    private static void restoreInlineCardAfterNativeLyrics(Object controller, ViewGroup root) {
        if (activeFullPlayerController.get() != controller
            || fullPlayerRootRef.get() != root) return;

        releaseNativeLyricsCloseObserver(root);
        releaseNativeLyricsSyncStartObserver(root);
        releaseNativeLyricsBackCallback(root);

        // Only our inline-card state is restored. Samsung has kept its own LyricsView,
        // parent, LayoutParams, header, RecyclerView and close/back handling untouched.
        lyricsOpenedFromCard = false;
        nativeLyricsWasVisible = false;
        MAIN.removeCallbacks(TICKER);
        tickerScheduled = false;

        if (fullPlayerSceneActive && root.isAttachedToWindow()) {
            attach(root);
        }
    }

    /**
     * Presents Samsung's actual LyricsView as a full-screen panel.
     *
     * The original LyricsView, controller, adapter, focus/highlight controllers and timing
     * model remain the same objects. Only the View is temporarily moved from its embedded
     * ConstraintLayout slot into the extension-owned full-screen FrameLayout. Its exact
     * ConstraintLayout.LayoutParams instance and original child index are saved and restored.
     *
     * No FrameLayout.LayoutParams is ever passed to the ConstraintLayout and no ConstraintSet
     * or guessed dimension is involved.
     */
    private static void presentNativeLyricsFullscreen(Object controller, ViewGroup root) {
        if (controller == null || root == null
            || activeFullPlayerController.get() != controller
            || fullPlayerRootRef.get() != root) {
            return;
        }

        synchronized (NATIVE_LYRICS_PRESENTATIONS) {
            if (NATIVE_LYRICS_PRESENTATIONS.containsKey(root)) return;
        }

        FrameLayout overlay = OVERLAYS.get(root);
        if (overlay == null || overlay.getParent() != root) {
            Log.w(TAG, "Native fullscreen Lyrics: extension overlay is unavailable");
            return;
        }

        View nativeLyricsView;
        try {
            Object lyricsController = readField(controller, "s");
            nativeLyricsView = (View) readField(lyricsController, "g");
        } catch (Exception error) {
            Log.e(TAG, "Native fullscreen Lyrics: could not resolve Samsung LyricsView", error);
            return;
        }

        if (nativeLyricsView == null || !(nativeLyricsView.getParent() instanceof ViewGroup)) {
            Log.w(TAG, "Native fullscreen Lyrics: original LyricsView is not attached");
            return;
        }

        ViewGroup originalParent = (ViewGroup) nativeLyricsView.getParent();
        ViewGroup.LayoutParams originalParams = nativeLyricsView.getLayoutParams();
        if (originalParams == null) {
            Log.w(TAG, "Native fullscreen Lyrics: original LayoutParams are null");
            return;
        }

        // Samsung uses its ConstraintLayout-specific LayoutParams in this position.
        String parentName = originalParent.getClass().getName();
        if (!parentName.contains("ConstraintLayout")) {
            Log.w(TAG, "Native fullscreen Lyrics: unexpected original parent " + parentName);
            return;
        }

        int originalIndex = originalParent.indexOfChild(nativeLyricsView);
        if (originalIndex < 0) {
            Log.w(TAG, "Native fullscreen Lyrics: original child index is invalid");
            return;
        }

        int preOpenVisibility = View.GONE;
        synchronized (NATIVE_LYRICS_ORIGINAL_VISIBILITY) {
            Integer savedVisibility = NATIVE_LYRICS_ORIGINAL_VISIBILITY.remove(root);
            if (savedVisibility != null) preOpenVisibility = savedVisibility;
        }
        View nativeHeader = nativeLyricsView.findViewById(0x7f0b0346);

        NativeLyricsPresentationState state = new NativeLyricsPresentationState(
            root,
            originalParent,
            overlay,
            nativeLyricsView,
            originalParams,
            originalIndex,
            preOpenVisibility,
            nativeHeader,
            controller
        );

        // Publish rollback state before the first hierarchy/visibility mutation.
        synchronized (NATIVE_LYRICS_PRESENTATIONS) {
            NATIVE_LYRICS_PRESENTATIONS.put(root, state);
        }

        try {
            // Keep Samsung's dynamic artwork/background layers; hide album, metadata,
            // seek bar, title bar and playback controls behind the native panel.
            for (int i = 0; i < originalParent.getChildCount(); i++) {
                View child = originalParent.getChildAt(i);
                if (child == nativeLyricsView
                    || child == overlay
                    || child.getId() == PLAYER_BACKGROUND_FRAME_ID
                    || child.getId() == PLAYER_TRANSITION_VIEW_ID
                    || isConstraintHelper(child)) {
                    continue;
                }
                state.siblingVisibility.add(new ViewVisibilityState(child));
                child.setVisibility(View.GONE);
            }

            // Remove from ConstraintLayout first, then attach to our FrameLayout with its
            // own LayoutParams subtype. The original params object remains saved in state.
            originalParent.removeView(nativeLyricsView);
            overlay.addView(nativeLyricsView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.FILL
            ));

            overlay.setClickable(true);
            overlay.setFocusable(true);
            overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            overlay.setBackgroundColor(Color.TRANSPARENT);

            nativeLyricsView.setAlpha(1.0f);
            nativeLyricsView.setElevation(dp(root.getContext(), 24));
            nativeLyricsView.setVisibility(View.VISIBLE);
            nativeLyricsView.bringToFront();
            enableNativeSyncedLyrics(nativeLyricsView);

            // The common Lyrics layout keeps this header GONE in the compact Now Playing
            // slot. Show the real Samsung header in fullscreen; its title/artist are populated
            // by the original LyricsController metadata callback.
            if (nativeHeader != null) nativeHeader.setVisibility(View.VISIBLE);

            // Route the native panel's close button through Samsung's LyricsController.
            View close = nativeLyricsView.findViewById(NATIVE_LYRICS_HEADER_BACK_ID);
            if (close != null) {
                close.setOnClickListener(v -> closeNativeLyrics(controller));
                close.setClickable(true);
            }

            // Shift Samsung's real header below the edge-to-edge status bar.
            if (nativeHeader != null) {
                nativeHeader.setTranslationY(
                    state.originalHeaderTranslationY + statusBarInsetTop(root)
                        + dp(root.getContext(), 8)
                );
            }

            overlay.requestLayout();
            root.requestLayout();

            installNativeLyricsBackCallback(controller, root);
            restartNativeLyricsPositionLoop(controller, root);

            Log.i(TAG, "Native Lyrics hosted fullscreen; originalParent="
                + originalParent.getClass().getName()
                + ", originalIndex=" + originalIndex
                + ", nativeView=" + nativeLyricsView.getClass().getName()
                + ", overlay=" + overlay.getWidth() + "x" + overlay.getHeight());
        } catch (Throwable error) {
            Log.e(TAG, "Could not host Samsung LyricsView fullscreen; rolling back", error);
            restoreNativeLyricsPresentation(root);
        }
    }

    private static boolean isConstraintHelper(View view) {
        String name = view.getClass().getName();
        return name.contains("Guideline") || name.contains("Barrier");
    }

    private static void restoreNativeLyricsPresentation(ViewGroup root) {
        if (root == null) return;

        releaseNativeLyricsBackCallback(root);
        releaseNativeLyricsSyncStartObserver(root);

        NativeLyricsPresentationState state;
        synchronized (NATIVE_LYRICS_PRESENTATIONS) {
            // Keep the rollback snapshot until reparenting has actually succeeded.
            state = NATIVE_LYRICS_PRESENTATIONS.get(root);
        }
        if (state == null) return;

        try {
            View nativeView = state.lyricsView;
            if (nativeView.getParent() instanceof ViewGroup currentParent) {
                currentParent.removeView(nativeView);
            }

            // Restore the exact LayoutParams instance Samsung originally assigned.
            ViewGroup.LayoutParams originalParams = state.originalLayoutParams;
            nativeView.setLayoutParams(originalParams);
            int index = Math.max(0, Math.min(
                state.originalIndex,
                state.originalParent.getChildCount()
            ));
            state.originalParent.addView(nativeView, index, originalParams);

            nativeView.setVisibility(state.originalVisibility);
            if (state.nativeHeader != null) {
                state.nativeHeader.setVisibility(state.originalHeaderVisibility);
                state.nativeHeader.setTranslationY(state.originalHeaderTranslationY);
            }
            nativeView.setAlpha(state.originalAlpha);
            nativeView.setElevation(state.originalElevation);
        } catch (Throwable error) {
            Log.e(TAG, "Could not restore native LyricsView to Samsung's original parent", error);
            // Fail open: never leave a visible, full-screen child consuming the player's
            // touches if Samsung rejects a reparent operation. Keep the saved state so a
            // later scene teardown can retry the exact restoration.
            try {
                state.lyricsView.setVisibility(View.GONE);
            } catch (RuntimeException ignored) {
            }
            for (ViewVisibilityState childState : state.siblingVisibility) {
                try {
                    childState.restore();
                } catch (RuntimeException ignored) {
                }
            }
            state.overlay.setClickable(state.overlayClickable);
            state.overlay.setFocusable(state.overlayFocusable);
            state.overlay.setImportantForAccessibility(state.overlayImportantForAccessibility);
            state.overlay.setBackground(state.overlayBackground);
            state.overlay.requestLayout();
            state.originalParent.requestLayout();
            return;
        }

        for (ViewVisibilityState childState : state.siblingVisibility) {
            try {
                childState.restore();
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not restore a Full Player child visibility", error);
            }
        }

        state.overlay.setClickable(state.overlayClickable);
        state.overlay.setFocusable(state.overlayFocusable);
        state.overlay.setImportantForAccessibility(state.overlayImportantForAccessibility);
        state.overlay.setBackground(state.overlayBackground);
        state.overlay.requestLayout();
        state.originalParent.requestLayout();

        synchronized (NATIVE_LYRICS_PRESENTATIONS) {
            if (NATIVE_LYRICS_PRESENTATIONS.get(root) == state) {
                NATIVE_LYRICS_PRESENTATIONS.remove(root);
            }
        }
        Log.i(TAG, "Restored Samsung LyricsView using its original LayoutParams subtype");
    }

    private static void closeNativeLyrics(Object fullPlayer) {
        if (fullPlayer == null || activeFullPlayerController.get() != fullPlayer) return;
        try {
            Object lyricsController = readField(fullPlayer, "s");
            Method visibilityMethod = lyricsController.getClass().getDeclaredMethod(
                "e", lyricsController.getClass(), boolean.class
            );
            visibilityMethod.setAccessible(true);
            visibilityMethod.invoke(null, lyricsController, false);
        } catch (Exception error) {
            Log.e(TAG, "Could not close Samsung native Lyrics", error);
        }

        // Do not rely solely on Samsung's visibility callback. Some exit routes bypass
        // the custom header click listener and invoke Android's system Back gesture.
        ViewGroup root = fullPlayerRootRef.get();
        if (root != null) {
            // The visibility observer normally schedules this restoration. Keep a second,
            // idempotent close path here for devices/routes that bypass that callback.
            MAIN.post(() -> {
                if (activeFullPlayerController.get() != fullPlayer
                    || fullPlayerRootRef.get() != root
                    || !lyricsOpenedFromCard
                    || !nativeLyricsWasVisible) return;
                Log.i(TAG, "Close fallback: restoring native Lyrics after Samsung close request");
                restoreInlineCardAfterNativeLyrics(fullPlayer, root);
            });
        }
    }

    /** Opens the original Samsung Lyrics V3 scene using the app's own transition callback. */
    private static void openNativeLyrics() {
        Object fullPlayer = activeFullPlayerController.get();
        if (fullPlayer == null) {
            Log.w(TAG, "Cannot open native Lyrics: Full Player controller unavailable");
            return;
        }

        try {
            Object lyricsController = readField(fullPlayer, "s");
            View nativeLyricsView = (View) readField(lyricsController, "g");
            if (nativeLyricsView == null) {
                Log.w(TAG, "Cannot open native Lyrics: LyricsView is null");
                return;
            }

            Method visibilityMethod = lyricsController.getClass().getDeclaredMethod(
                "e", lyricsController.getClass(), boolean.class
            );
            visibilityMethod.setAccessible(true);

            lyricsOpenedFromCard = true;
            nativeLyricsWasVisible = true;
            hideText(activeText);
            MAIN.removeCallbacks(TICKER);
            tickerScheduled = false;

            // Keep the exact Samsung LyricsView and its RecyclerView in their native parent.
            // This preserves Samsung's built-in row-click seeking and synced line animation.
            enableNativeSyncedLyrics(nativeLyricsView);

            // Use Samsung's own visibility transition; never reparent the LyricsView or
            // replace its header/back listeners with extension-owned ones.
            visibilityMethod.invoke(null, lyricsController, true);

            ViewGroup root = fullPlayerRootRef.get();
            if (root != null) {
                root.post(() -> {
                    if (lyricsOpenedFromCard
                        && activeFullPlayerController.get() == fullPlayer) {
                        enableNativeSyncedLyrics(nativeLyricsView);
                    }
                });
            }
        } catch (Exception error) {
            lyricsOpenedFromCard = false;
            nativeLyricsWasVisible = false;
            Log.e(TAG, "Native Samsung Lyrics transition failed", error);
            ViewGroup root = fullPlayerRootRef.get();
            if (root != null && root.isAttachedToWindow()) attach(root);
        }
    }

    private static void loadGlassSettings(Context context) {
        if (context == null) return;
        android.content.SharedPreferences prefs = context.getSharedPreferences(
            "happyman_patches",
            Context.MODE_PRIVATE
        );
        glassBlurRadiusDp = Math.max(0, Math.min(40,
            prefs.getInt("glass_blur_radius", 18)));
        glassOpacityPercent = Math.max(0, Math.min(90,
            prefs.getInt("glass_opacity", 32)));
    }

    private static final String SETTINGS_CATEGORY_KEY = "happy_man_category";
    private static final String SETTINGS_ENTRY_KEY = "happy_man_patches";
    private static final String SETTINGS_PREFS = "happyman_patches";

    /**
     * Samsung's bundled AndroidX Preference classes are obfuscated. For this exact
     * APK, PreferenceFragmentCompat stores its PreferenceScreen at q.b.g and the
     * native group APIs are PreferenceGroup.H(CharSequence) / G(Preference).
     */
    public static void installSettingsEntry(Object fragment, View anchor) {
        if (fragment == null || anchor == null) return;
        Context context = anchor.getContext();
        MAIN.postDelayed(() -> tryInstallSettingsEntry(fragment, context, 0), 300L);
    }

    private static void tryInstallSettingsEntry(Object fragment, Context context, int attempt) {
        try {
            Object stateHolder = readField(fragment, "b");
            Object screen = readField(stateHolder, "g");
            if (screen == null) {
                retrySettingsInstall(fragment, context, attempt);
                return;
            }

            Class<?> preferenceClass = Class.forName("androidx.preference.Preference");
            Object category = invoke(
                screen, "H", new Class<?>[]{CharSequence.class}, SETTINGS_CATEGORY_KEY
            );
            if (category == null) {
                Class<?> categoryClass = Class.forName("androidx.preference.PreferenceCategory");
                category = categoryClass.getConstructor(Context.class).newInstance(context);
                setField(category, "l", SETTINGS_CATEGORY_KEY);
                setField(category, "h", "Happy Man");
                setField(category, "g", Integer.MAX_VALUE - 100);
                invoke(screen, "G", new Class<?>[]{preferenceClass}, category);
            }

            Object entry = invoke(
                screen, "H", new Class<?>[]{CharSequence.class}, SETTINGS_ENTRY_KEY
            );
            if (entry == null) {
                entry = preferenceClass.getConstructor(Context.class).newInstance(context);
                setField(entry, "l", SETTINGS_ENTRY_KEY);
                setField(entry, "h", "Happy Man Patches");
                setField(entry, "i", "Liquid Glass, blur and transparency controls");
                setField(entry, "g", Integer.MAX_VALUE - 99);
                invoke(category, "G", new Class<?>[]{preferenceClass}, entry);
            }
            Log.i(TAG, "Happy Man settings installed using obfuscated Preference APIs");
        } catch (Throwable error) {
            Log.e(TAG, "Could not install Happy Man settings entry", error);
            retrySettingsInstall(fragment, context, attempt);
        }
    }

    private static void retrySettingsInstall(Object fragment, Context context, int attempt) {
        if (attempt < 10) {
            MAIN.postDelayed(
                () -> tryInstallSettingsEntry(fragment, context, attempt + 1),
                300L
            );
        } else {
            Log.w(TAG, "Happy Man settings entry was not installed after lifecycle retries");
        }
    }

    /** Only the Happy Man Patches row is consumed; every Samsung row remains untouched. */
    public static boolean onPreferenceClicked(Object fragment, Object preference) {
        if (fragment == null || preference == null) return false;
        try {
            Object key = readField(preference, "l");
            if (!SETTINGS_ENTRY_KEY.equals(key)) return false;
            Context context = (Context) readField(preference, "a");
            if (context == null) return false;
            showGlassSettingsDialog(context);
            return true;
        } catch (Throwable error) {
            Log.e(TAG, "Happy Man settings click failed; forwarding to Samsung", error);
            return false;
        }
    }

    private static void showGlassSettingsDialog(Context context) {
        android.content.SharedPreferences stored = context.getSharedPreferences(
            SETTINGS_PREFS, Context.MODE_PRIVATE
        );
        int savedBlur = stored.getInt("glass_blur_radius", 18);
        int savedOpacity = stored.getInt("glass_opacity", 32);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 20);
        content.setPadding(pad, dp(context, 12), pad, dp(context, 8));

        GlassPreviewView preview = new GlassPreviewView(context);
        preview.setSettings(savedBlur, savedOpacity);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 150)
        );
        previewParams.bottomMargin = dp(context, 16);
        content.addView(preview, previewParams);

        TextView blurLabel = new TextView(context);
        blurLabel.setText("Backdrop blur: " + savedBlur + " dp");
        content.addView(blurLabel);
        SeekBar blur = new SeekBar(context);
        blur.setMax(40);
        blur.setProgress(savedBlur);
        content.addView(blur, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        TextView opacityLabel = new TextView(context);
        opacityLabel.setText("Glass tint: " + savedOpacity + "%");
        content.addView(opacityLabel);
        SeekBar opacity = new SeekBar(context);
        opacity.setMax(90);
        opacity.setProgress(savedOpacity);
        content.addView(opacity, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        Runnable refreshPreview = () -> {
            blurLabel.setText("Backdrop blur: " + blur.getProgress() + " dp");
            opacityLabel.setText("Glass tint: " + opacity.getProgress() + "%");
            preview.setSettings(blur.getProgress(), opacity.getProgress());
        };
        SeekBar.OnSeekBarChangeListener sliderListener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                refreshPreview.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        };
        blur.setOnSeekBarChangeListener(sliderListener);
        opacity.setOnSeekBarChangeListener(sliderListener);
        refreshPreview.run();

        AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle("Happy Man Patches")
            .setView(content)
            .setNegativeButton("Cancel", (d, which) -> updateGlassSettings(savedBlur, savedOpacity))
            .setNeutralButton("Reset", null)
            .setPositiveButton("Save", (d, which) -> {
                int newBlur = blur.getProgress();
                int newOpacity = opacity.getProgress();
                stored.edit()
                    .putInt("glass_blur_radius", newBlur)
                    .putInt("glass_opacity", newOpacity)
                    .apply();
                updateGlassSettings(newBlur, newOpacity);
            })
            .create();
        dialog.setOnShowListener(ignored -> {
            android.widget.Button reset = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (reset != null) {
                reset.setOnClickListener(view -> {
                    blur.setProgress(18);
                    opacity.setProgress(32);
                });
            }
        });
        dialog.show();
    }

    /** Called by the Happy Man Patches settings page when the user confirms the sliders. */
    public static void updateGlassSettings(int blurRadiusDp, int opacityPercent) {
        glassBlurRadiusDp = Math.max(0, Math.min(40, blurRadiusDp));
        glassOpacityPercent = Math.max(0, Math.min(90, opacityPercent));

        synchronized (GLASS_BACKDROPS) {
            for (GlassBackdropDrawable drawable : GLASS_BACKDROPS.values()) {
                drawable.setBlurRadiusDp(glassBlurRadiusDp);
                drawable.setOpacityPercent(glassOpacityPercent);
            }
        }
        if (activeRoot != null) activeRoot.invalidate();
        View mini = activeMiniPlayerView.get();
        if (mini != null) applyMiniPlayerGlass(mini);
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
    /** Uses the same player-position repository path as Samsung's LyricsPosition helper. */
    /**
     * Mirrors Samsung's exact LyricsPosition.c() access chain:
     * service.v3.a.b (repository/player/x) -> x.a (player/k)
     * -> k.b (player/source/v) -> source.position().
     */
    private static long readPlayerPositionMs() throws Exception {
        Object repositoryAccessor = readStaticField(
            "com.samsung.android.app.musiclibrary.core.service.v3.a", "b"
        );
        Object playerRepository = readField(repositoryAccessor, "a");
        Object source = readField(playerRepository, "b");
        Object position = invoke(source, "position", new Class<?>[]{});
        long value = ((Number) position).longValue();
        latestPlayerPositionMs = value;
        return value;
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

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = findField(target.getClass(), fieldName);
        field.set(target, value);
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

    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper wrapper) {
            if (current instanceof Activity activity) {
                return activity;
            }
            Context base = wrapper.getBaseContext();
            if (base == current) break;
            current = base;
        }
        return current instanceof Activity ? (Activity) current : null;
    }

    private static int statusBarInsetTop(View view) {
        if (view == null) return 0;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                WindowInsets insets = view.getRootWindowInsets();
                if (insets != null) {
                    return insets.getInsets(WindowInsets.Type.statusBars()).top;
                }
            } catch (Exception ignored) {
                // Fall through to the platform dimension.
            }
        }

        try {
            int id = view.getResources().getIdentifier(
                "status_bar_height", "dimen", "android"
            );
            return id == 0 ? 0 : view.getResources().getDimensionPixelSize(id);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
