package app.template.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * Replaces the native Full Player content area while preserving Samsung's real
 * controller-owned action views, SeekBar, media session and lyrics lifecycle.
 *
 * The native toolbar is left in its original hierarchy. The old content branches
 * are made INVISIBLE only after the actual native action/seek views are moved to
 * the replacement layout. No proxy buttons or forwarded click events are used.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class FullPlayerReplacementExtension {
    private static final String TAG = "FullPlayerReplacement";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int CONTROLLER_ROOT_ID = 0x7f0b01b7;

    private static final int ALBUM_PAGER_ID = 0x7f0b02b3;
    private static final int ALBUM_TRANSITION_ID = 0x7f0b007e;
    private static final int TITLE_ID = 0x7f0b062d;
    private static final int ARTIST_ID = 0x7f0b00ad;
    private static final int SEEK_BAR_ID = 0x7f0b04f2;
    private static final int QUEUE_ID = 0x7f0b032a;
    private static final int FAVORITE_ID = 0x7f0b0270;
    private static final int ADD_PLAYLIST_ID = 0x7f0b006a;
    private static final int SHUFFLE_ID = 0x7f0b055b;
    private static final int PREVIOUS_ID = 0x7f0b0470;
    private static final int PLAY_PAUSE_ID = 0x7f0b045e;
    private static final int NEXT_ID = 0x7f0b0409;
    private static final int REPEAT_ID = 0x7f0b04b0;

    private static final Pattern TIME_LABEL = Pattern.compile(
        "^\\s*(?:\\d{1,2}:)?\\d{1,2}:\\d{2}\\s*$"
    );
    private static final Map<ViewGroup, PlayerState> STATES = new WeakHashMap<>();
    private static PlayerState activeState;
    private static long attachGeneration;

    private FullPlayerReplacementExtension() {
    }

    private static final class NativeViewRecord {
        final View view;
        final ViewGroup parent;
        final int index;
        final ViewGroup.LayoutParams layoutParams;
        final int visibility;
        final float alpha;
        final android.graphics.ColorFilter originalColorFilter;

        NativeViewRecord(View view) {
            this.view = view;
            ViewParent currentParent = view.getParent();
            parent = currentParent instanceof ViewGroup ? (ViewGroup) currentParent : null;
            index = parent == null ? -1 : parent.indexOfChild(view);
            layoutParams = view.getLayoutParams();
            visibility = view.getVisibility();
            alpha = view.getAlpha();
            originalColorFilter = view instanceof ImageView
                ? ((ImageView) view).getColorFilter() : null;
        }
    }

    private static final class ImageTintRecord {
        final ImageView view;
        final android.graphics.ColorFilter original;
        ImageTintRecord(ImageView view) {
            this.view = view;
            this.original = view.getColorFilter();
        }
    }

    private static final class HiddenViewRecord {
        final View view;
        final int visibility;
        final int accessibility;

        HiddenViewRecord(View view) {
            this.view = view;
            visibility = view.getVisibility();
            accessibility = view.getImportantForAccessibility();
        }
    }

    private static final class PlayerState {
        final WeakReference<Object> controller;
        final WeakReference<ViewGroup> sceneHost;
        final WeakReference<ViewGroup> root;
        final WeakReference<ViewGroup> contentRoot;
        WeakReference<View> nativeArtworkRoot = new WeakReference<>(null);
        final ArrayList<NativeViewRecord> movedViews = new ArrayList<>();
        final ArrayList<HiddenViewRecord> hiddenViews = new ArrayList<>();
        final ArrayList<Runnable> pending = new ArrayList<>();
        final ArrayList<WeakReference<TextView>> nativeTimeLabels = new ArrayList<>();
        final ArrayList<ImageTintRecord> tintedImages = new ArrayList<>();

        FrameLayout surface;
        ImageView backdropImage;
        Drawable originalRootBackground;
        LinearLayout contentColumn;
        FrameLayout artworkCard;
        ImageView artworkImage;
        TextView title;
        TextView artist;
        FrameLayout lyricsCard;
        TextView lyricsText;
        TextView elapsedText;
        TextView durationText;
        SeekBar nativeSeekBar;
        Drawable originalProgressDrawable;
        Drawable originalThumb;
        int originalSeekPaddingLeft;
        int originalSeekPaddingTop;
        int originalSeekPaddingRight;
        int originalSeekPaddingBottom;
        Drawable lastArtworkDrawable;
        Bitmap lastArtworkBitmap;
        int topInsetPx;
        Runnable ticker;
        boolean active = true;
        boolean refreshing;
        boolean restoring;

        PlayerState(
            Object controller,
            ViewGroup sceneHost,
            ViewGroup root,
            ViewGroup contentRoot
        ) {
            this.controller = new WeakReference<>(controller);
            this.sceneHost = new WeakReference<>(sceneHost);
            this.root = new WeakReference<>(root);
            this.contentRoot = new WeakReference<>(contentRoot);
        }
    }

    /** Hooked at the beginning of Samsung's Full Player scene setup. */
    public static void attachAfter(Object controller, ViewGroup sceneHost) {
        if (controller == null || sceneHost == null) return;
        final long generation = ++attachGeneration;
        Runnable resolve = () -> resolveRoot(controller, sceneHost, generation, 0);
        if (!sceneHost.post(resolve)) MAIN.post(resolve);
    }

    private static void resolveRoot(
        Object controller, ViewGroup sceneHost, long generation, int attempt
    ) {
        if (generation != attachGeneration || !sceneHost.isAttachedToWindow()) return;

        View candidate = sceneHost.getId() == CONTROLLER_ROOT_ID
            ? sceneHost : sceneHost.findViewById(CONTROLLER_ROOT_ID);
        if (!(candidate instanceof ViewGroup)) {
            retryResolve(controller, sceneHost, generation, attempt,
                "controller_root not found in the outer scene host");
            return;
        }

        ViewGroup root = (ViewGroup) candidate;
        int sceneHeight = sceneHost.getHeight();
        boolean expanded = sceneHeight > 0
            && root.getHeight() >= sceneHeight * 0.60f
            && root.getPaddingTop() == 0;
        if (!expanded || !root.isAttachedToWindow() || !hasRequiredViews(root)) {
            retryResolve(controller, sceneHost, generation, attempt,
                "controller_root or native controls are not ready");
            return;
        }

        View previous = root.findViewById(PREVIOUS_ID);
        View playPause = root.findViewById(PLAY_PAUSE_ID);
        View next = root.findViewById(NEXT_ID);
        View actionAnchor = root.findViewById(QUEUE_ID);
        if (previous == null || playPause == null || next == null
            || actionAnchor == null || !actionAnchor.isLaidOut()
            || actionAnchor.getHeight() <= 0 || actionAnchor.getTop() <= 0
            || previous.getVisibility() != View.VISIBLE
            || playPause.getVisibility() != View.VISIBLE
            || next.getVisibility() != View.VISIBLE) {
            retryResolve(controller, sceneHost, generation, attempt,
                "native transport controls have not reached VISIBLE yet");
            return;
        }

        attach(controller, sceneHost, root);
    }

    private static void retryResolve(
        Object controller, ViewGroup sceneHost, long generation,
        int attempt, String reason
    ) {
        if (attempt >= 28) {
            Log.w(TAG, "Replacement skipped: " + reason);
            return;
        }
        MAIN.postDelayed(
            () -> resolveRoot(controller, sceneHost, generation, attempt + 1),
            120L
        );
    }

    private static boolean hasRequiredViews(ViewGroup root) {
        return root.findViewById(ALBUM_PAGER_ID) != null
            && root.findViewById(TITLE_ID) instanceof TextView
            && root.findViewById(ARTIST_ID) instanceof TextView
            && root.findViewById(SEEK_BAR_ID) instanceof SeekBar
            && root.findViewById(QUEUE_ID) != null
            && root.findViewById(FAVORITE_ID) != null
            && root.findViewById(ADD_PLAYLIST_ID) != null
            && root.findViewById(SHUFFLE_ID) != null
            && root.findViewById(PREVIOUS_ID) != null
            && root.findViewById(PLAY_PAUSE_ID) != null
            && root.findViewById(NEXT_ID) != null
            && root.findViewById(REPEAT_ID) != null;
    }

    private static void attach(
        Object controller, ViewGroup sceneHost, ViewGroup root
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> attach(controller, sceneHost, root));
            return;
        }

        PlayerState existing = STATES.get(root);
        if (existing != null && existing.active) {
            if (existing.controller.get() == controller) return;
            clearState(existing);
        }
        if (activeState != null && activeState.root.get() != root) {
            clearState(activeState);
        }

        View albumPager = root.findViewById(ALBUM_PAGER_ID);
        View titleSource = root.findViewById(TITLE_ID);
        View artistSource = root.findViewById(ARTIST_ID);
        SeekBar seek = (SeekBar) root.findViewById(SEEK_BAR_ID);

        ArrayList<View> anchors = new ArrayList<>();
        Collections.addAll(anchors,
            albumPager,
            titleSource,
            artistSource,
            seek,
            root.findViewById(QUEUE_ID),
            root.findViewById(FAVORITE_ID),
            root.findViewById(ADD_PLAYLIST_ID),
            root.findViewById(SHUFFLE_ID),
            root.findViewById(PREVIOUS_ID),
            root.findViewById(PLAY_PAUSE_ID),
            root.findViewById(NEXT_ID),
            root.findViewById(REPEAT_ID)
        );

        ViewGroup commonRoot = findLowestCommonContainer(root, anchors);
        ViewGroup contentRoot = findSafeContentContainer(root, commonRoot);
        if (contentRoot == null || contentRoot.getWidth() <= 0
            || contentRoot.getHeight() <= 0) {
            Log.w(TAG, "Replacement skipped: no measured FrameLayout/ConstraintLayout content container");
            return;
        }

        PlayerState state = new PlayerState(controller, sceneHost, root, contentRoot);
        state.nativeSeekBar = seek;
        // Artwork must come from the Full Player album pager/transition host,
        // never from an unrelated account/avatar image elsewhere in the scene.
        state.nativeArtworkRoot = new WeakReference<>(albumPager);
        state.originalRootBackground = root.getBackground();
        STATES.put(root, state);
        activeState = state;

        // Record every native action/seek parent and original index BEFORE moving
        // any child. Capturing them one-by-one during reparenting would observe
        // shifted indices when multiple controls share the same native parent.
        captureNativeViewPositions(state, root);

        LinkedHashSet<View> contentBranches = collectContentBranches(contentRoot, anchors);
        state.topInsetPx = findToolbarBottom(contentRoot, contentBranches);

        findNativeTimeLabels(root, seek, state.nativeTimeLabels);

        try {
            if (!buildReplacementSurface(state, root, contentRoot)) {
                clearState(state);
                return;
            }
        } catch (Throwable error) {
            Log.e(TAG, "Replacement surface could not be built; leaving native player intact", error);
            clearState(state);
            return;
        }

        // Hide only the legacy visual anchors. Do not hide their common parent:
        // that parent can also own the native collapse/EQ/More toolbar.
        hideNative(state, albumPager);
        hideNative(state, root.findViewById(ALBUM_TRANSITION_ID));
        hideNative(state, titleSource);
        hideNative(state, artistSource);
        for (WeakReference<TextView> timeLabel : state.nativeTimeLabels) {
            hideNative(state, timeLabel.get());
        }

        InlineLyricsExtension.setExternalLyricsTarget(root, state.lyricsText);
        refresh(state, true);
        layoutArtwork(state);
        startTicker(state);

        Log.i(TAG, "Full Player content replaced inside controller_root"
            + "; contentRoot=" + contentRoot.getClass().getName()
            + "; nativeActions=retained"
            + "; nativeSeekBar=retained"
            + "; toolbar=untouched"
            + "; topInsetPx=" + state.topInsetPx);
    }

    private static boolean buildReplacementSurface(
        PlayerState state, ViewGroup root, ViewGroup contentRoot
    ) {
        Context context = root.getContext();
        FrameLayout surface = new FrameLayout(context);
        surface.setId(View.generateViewId());
        surface.setClipChildren(false);
        surface.setClipToPadding(false);
        surface.setBackgroundColor(Color.TRANSPARENT);
        surface.setClickable(false);
        surface.setFocusable(false);
        state.surface = surface;

        ViewGroup.LayoutParams surfaceParams =
            createSurfaceLayoutParams(context, contentRoot, state.topInsetPx);
        if (surfaceParams == null) return false;
        // Put the blurred album-art backdrop behind the complete controller_root,
        // not merely behind the replacement content below the native toolbar.
        ImageView backdrop = new ImageView(context);
        backdrop.setId(View.generateViewId());
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(0.62f);
        if (Build.VERSION.SDK_INT >= 31) {
            backdrop.setRenderEffect(RenderEffect.createBlurEffect(
                dp(context, 42), dp(context, 42), Shader.TileMode.CLAMP));
        }
        ViewGroup.LayoutParams backdropParams = createSurfaceLayoutParams(context, root, 0);
        if (backdropParams != null) {
            root.addView(backdrop, 0, backdropParams);
            state.backdropImage = backdrop;
        }
        contentRoot.addView(surface, surfaceParams);

        View scrim = new View(context);
        scrim.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {Color.argb(82, 5, 10, 23), Color.argb(30, 7, 37, 48),
                Color.argb(118, 5, 12, 25)}));
        surface.addView(scrim, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        surface.addView(scroll, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);
        column.setPadding(dp(context, 18), dp(context, 5), dp(context, 18), dp(context, 8));
        scroll.addView(column, new ScrollView.LayoutParams(
            ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        state.contentColumn = column;

        // Artwork: square glass frame, with FIT_CENTER preserving landscape covers.
        state.artworkCard = new FrameLayout(context);
        state.artworkCard.setClipToOutline(true);
        state.artworkCard.setOutlineProvider(roundOutline(dp(context, 30)));
        state.artworkCard.setBackground(glassBackground(
            Color.argb(78, 198, 211, 221), Color.argb(65, 255, 255, 255), dp(context, 30)));
        state.artworkCard.setClickable(false);
        state.artworkCard.setFocusable(false);
        ImageView art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.FIT_CENTER);
        art.setAdjustViewBounds(true);
        art.setBackgroundColor(Color.TRANSPARENT);
        art.setClipToOutline(true);
        art.setOutlineProvider(roundOutline(dp(context, 22)));
        FrameLayout.LayoutParams artParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        artParams.setMargins(dp(context, 7), dp(context, 7), dp(context, 7), dp(context, 7));
        state.artworkCard.addView(art, artParams);
        state.artworkImage = art;
        column.addView(state.artworkCard, new LinearLayout.LayoutParams(
            dp(context, 280), dp(context, 280)));

        state.title = new TextView(context);
        state.title.setGravity(Gravity.CENTER);
        state.title.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        state.title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        state.title.setTextColor(Color.WHITE);
        state.title.setTextSize(19.5f);
        state.title.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL));
        state.title.setMaxLines(1);
        state.title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 30));
        titleParams.topMargin = dp(context, 12);
        column.addView(state.title, titleParams);

        state.artist = new TextView(context);
        state.artist.setGravity(Gravity.CENTER);
        state.artist.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        state.artist.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        state.artist.setTextColor(Color.argb(194, 238, 242, 247));
        state.artist.setTextSize(14.5f);
        state.artist.setMaxLines(1);
        state.artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams artistParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 22));
        artistParams.topMargin = dp(context, 1);
        column.addView(state.artist, artistParams);

        // Three-line synchronized Lyrics V3 capsule. The badge floats over its rim.
        state.lyricsCard = new FrameLayout(context);
        state.lyricsCard.setClipToOutline(true);
        state.lyricsCard.setOutlineProvider(roundOutline(dp(context, 38)));
        state.lyricsCard.setBackground(glassBackground(
            Color.argb(54, 117, 153, 170), Color.argb(92, 238, 246, 251), dp(context, 38)));
        state.lyricsText = new TextView(context);
        state.lyricsText.setGravity(Gravity.CENTER);
        state.lyricsText.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        state.lyricsText.setTextColor(Color.WHITE);
        state.lyricsText.setTextSize(14.0f);
        state.lyricsText.setLineSpacing(dp(context, 3), 1.0f);
        state.lyricsText.setMaxLines(3);
        state.lyricsText.setPadding(dp(context, 14), dp(context, 13),
            dp(context, 14), dp(context, 5));
        state.lyricsText.setClickable(false);
        state.lyricsText.setFocusable(false);
        state.lyricsCard.addView(state.lyricsText, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        TextView lyricsBadge = new TextView(context);
        lyricsBadge.setText("LYRICS  •  متزامن");
        lyricsBadge.setTextColor(Color.WHITE);
        lyricsBadge.setTextSize(10.5f);
        lyricsBadge.setGravity(Gravity.CENTER);
        lyricsBadge.setPadding(dp(context, 12), dp(context, 3),
            dp(context, 12), dp(context, 3));
        lyricsBadge.setBackground(glassBackground(
            Color.argb(190, 43, 62, 75), Color.argb(105, 235, 244, 250), dp(context, 16)));
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, dp(context, 24), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        badgeParams.topMargin = dp(context, -1);
        state.lyricsCard.addView(lyricsBadge, badgeParams);
        LinearLayout.LayoutParams lyricsParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 94));
        lyricsParams.topMargin = dp(context, 17);
        column.addView(state.lyricsCard, lyricsParams);

        // Four quick actions: queue, favorite, add, and repeat (all native controls).
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 46));
        actionParams.topMargin = dp(context, 12);
        column.addView(actions, actionParams);
        addNativeButton(state, actions, root.findViewById(QUEUE_ID), 44);
        addNativeButton(state, actions, root.findViewById(FAVORITE_ID), 44);
        addNativeButton(state, actions, root.findViewById(ADD_PLAYLIST_ID), 44);
        addNativeButton(state, actions, root.findViewById(REPEAT_ID), 44);

        // Seekbar and time labels.
        LinearLayout seekColumn = new LinearLayout(context);
        seekColumn.setOrientation(LinearLayout.VERTICAL);
        seekColumn.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 49));
        seekParams.topMargin = dp(context, 4);
        column.addView(seekColumn, seekParams);
        LinearLayout timeRow = new LinearLayout(context);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        seekColumn.addView(timeRow, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 16)));
        state.elapsedText = makeTimeLabel(context, Gravity.START);
        state.durationText = makeTimeLabel(context, Gravity.END);
        timeRow.addView(state.elapsedText, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, 1.0f));
        timeRow.addView(state.durationText, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, 1.0f));
        captureAndMoveSeekBar(state, seekColumn);
        if (state.nativeSeekBar == null || state.nativeSeekBar.getParent() != seekColumn) {
            Log.w(TAG, "Replacement skipped: native SeekBar could not be moved");
            return false;
        }

        // Five-button frosted dock. Queue is mirrored here by calling the original
        // Samsung queue view's performClick(), preserving the real action/listener.
        FrameLayout dock = new FrameLayout(context);
        dock.setClipToOutline(true);
        dock.setOutlineProvider(roundOutline(dp(context, 34)));
        dock.setBackground(glassBackground(
            Color.argb(48, 212, 229, 241), Color.argb(94, 255, 255, 255), dp(context, 34)));
        LinearLayout transport = new LinearLayout(context);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(dp(context, 5), dp(context, 3), dp(context, 5), dp(context, 3));
        dock.addView(transport, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams dockParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 58));
        dockParams.topMargin = dp(context, 7);
        column.addView(dock, dockParams);
        addNativeButton(state, transport, root.findViewById(SHUFFLE_ID), 48);
        addNativeButton(state, transport, root.findViewById(PREVIOUS_ID), 48);
        addNativeButton(state, transport, root.findViewById(PLAY_PAUSE_ID), 54);
        addNativeButton(state, transport, root.findViewById(NEXT_ID), 48);
        addQueueMirror(transport, root.findViewById(QUEUE_ID), context);

        surface.addOnLayoutChangeListener((v, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> layoutArtwork(state));
        state.lyricsCard.setVisibility(View.GONE);
        return true;
    }

    private static void addQueueMirror(LinearLayout row, View nativeQueue, Context context) {
        if (nativeQueue == null) throw new IllegalStateException("Native queue action missing");
        FrameLayout mirror = new FrameLayout(context);
        mirror.setContentDescription("Queue");
        ImageView sourceIcon = findFirstImageView(nativeQueue);
        if (sourceIcon != null && sourceIcon.getDrawable() != null
            && sourceIcon.getDrawable().getConstantState() != null) {
            ImageView icon = new ImageView(context);
            icon.setImageDrawable(sourceIcon.getDrawable().getConstantState().newDrawable()
                .mutate());
            icon.setColorFilter(Color.WHITE);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mirror.addView(icon, new FrameLayout.LayoutParams(
                dp(context, 25), dp(context, 25), Gravity.CENTER));
        } else {
            TextView fallback = new TextView(context);
            fallback.setText("≡♫");
            fallback.setTextColor(Color.WHITE);
            fallback.setTextSize(21.0f);
            fallback.setGravity(Gravity.CENTER);
            mirror.addView(fallback, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        mirror.setOnClickListener(v -> nativeQueue.performClick());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
            dp(context, 48), 1.0f);
        params.leftMargin = dp(context, 2);
        params.rightMargin = dp(context, 2);
        row.addView(mirror, params);
    }

    private static ImageView findFirstImageView(View view) {
        if (view instanceof ImageView) return (ImageView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView result = findFirstImageView(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void captureNativeViewPositions(PlayerState state, ViewGroup root) {
        int[] ids = {
            QUEUE_ID,
            FAVORITE_ID,
            ADD_PLAYLIST_ID,
            SHUFFLE_ID,
            PREVIOUS_ID,
            PLAY_PAUSE_ID,
            NEXT_ID,
            REPEAT_ID,
            SEEK_BAR_ID
        };
        for (int id : ids) {
            View view = root.findViewById(id);
            if (view != null && findRecord(state, view) == null
                && view.getParent() instanceof ViewGroup) {
                state.movedViews.add(new NativeViewRecord(view));
            }
        }
    }

    private static void addNativeButton(
        PlayerState state, LinearLayout row, View nativeView, int requestedSizeDp
    ) {
        if (nativeView == null || !(nativeView.getParent() instanceof ViewGroup)) {
            throw new IllegalStateException("Required Samsung native button is unavailable");
        }
        NativeViewRecord record = findRecord(state, nativeView);
        if (record == null) {
            record = new NativeViewRecord(nativeView);
            state.movedViews.add(record);
        }

        // Samsung may still be fading/animating these controls when the hook
        // runs. Cancel the outgoing view animation before detaching, otherwise
        // the moved control can retain alpha=0 while its click target still works.
        nativeView.animate().cancel();
        nativeView.clearAnimation();
        ViewGroup parent = (ViewGroup) nativeView.getParent();
        parent.removeView(nativeView);

        Context context = row.getContext();
        int measuredWidth = Math.max(nativeView.getMeasuredWidth(), nativeView.getWidth());
        int measuredHeight = Math.max(nativeView.getMeasuredHeight(), nativeView.getHeight());
        int size = Math.max(dp(context, requestedSizeDp),
            Math.max(measuredWidth, measuredHeight));
        FrameLayout slot = new FrameLayout(context);
        slot.setClipChildren(false);
        if (nativeView.getId() == PLAY_PAUSE_ID) {
            GradientDrawable playCircle = new GradientDrawable();
            playCircle.setShape(GradientDrawable.OVAL);
            playCircle.setColor(Color.WHITE);
            playCircle.setStroke(dp(context, 1), Color.argb(135, 255, 255, 255));
            slot.setBackground(playCircle);
            tintNativeImages(nativeView, state, Color.rgb(25, 39, 52));
        }
        LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(0, size, 1.0f);
        slotParams.leftMargin = dp(context, 2);
        slotParams.rightMargin = dp(context, 2);
        row.addView(slot, slotParams);

        FrameLayout.LayoutParams nativeParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        );
        slot.addView(nativeView, nativeParams);
        // These are the visible controls in the replacement player. Preserve
        // click listeners/state, but do not preserve a transient INVISIBLE/GONE
        // or alpha=0 scene-transition state captured at reparent time.
        nativeView.setVisibility(View.VISIBLE);
        nativeView.setAlpha(1.0f);
        nativeView.setTranslationX(0.0f);
        nativeView.setTranslationY(0.0f);
        nativeView.setScaleX(1.0f);
        nativeView.setScaleY(1.0f);
    }

    private static void tintNativeImages(View view, PlayerState state, int color) {
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            state.tintedImages.add(new ImageTintRecord(image));
            image.setColorFilter(color);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                tintNativeImages(group.getChildAt(i), state, color);
            }
        }
    }

    private static void restoreImageTints(PlayerState state) {
        for (ImageTintRecord record : state.tintedImages) {
            if (record.view != null) record.view.setColorFilter(record.original);
        }
        state.tintedImages.clear();
    }

    private static NativeViewRecord findRecord(PlayerState state, View view) {
        for (NativeViewRecord record : state.movedViews) {
            if (record.view == view) return record;
        }
        return null;
    }

    private static void captureAndMoveSeekBar(PlayerState state, LinearLayout host) {
        SeekBar seek = state.nativeSeekBar;
        if (seek == null || !(seek.getParent() instanceof ViewGroup)) return;

        NativeViewRecord record = findRecord(state, seek);
        if (record == null) {
            record = new NativeViewRecord(seek);
            state.movedViews.add(record);
        }
        state.originalProgressDrawable = seek.getProgressDrawable();
        state.originalThumb = seek.getThumb();
        state.originalSeekPaddingLeft = seek.getPaddingLeft();
        state.originalSeekPaddingTop = seek.getPaddingTop();
        state.originalSeekPaddingRight = seek.getPaddingRight();
        state.originalSeekPaddingBottom = seek.getPaddingBottom();

        ((ViewGroup) seek.getParent()).removeView(seek);
        seek.setProgressDrawable(createRoundedProgress(host.getContext()));
        seek.setThumb(createThumb(host.getContext()));
        seek.setPadding(dp(host.getContext(), 7), 0, dp(host.getContext(), 7), 0);
        host.addView(seek, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(host.getContext(), 28)
        ));
    }

    private static void layoutArtwork(PlayerState state) {
        if (state == null || !state.active || state.surface == null
            || state.artworkCard == null) return;
        int width = state.surface.getWidth();
        int height = state.surface.getHeight();
        if (width <= 0 || height <= 0) return;

        Context context = state.surface.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int widthDp = Math.round(width / density);
        int heightDp = Math.round(height / density);
        int reservedDp = 390;
        int availableArtDp = Math.max(176, heightDp - reservedDp);
        int artDp = Math.max(176, Math.min(286, Math.min(widthDp - 36, availableArtDp)));
        ViewGroup.LayoutParams params = state.artworkCard.getLayoutParams();
        if (params != null && (params.width != dp(context, artDp)
            || params.height != dp(context, artDp))) {
            params.width = dp(context, artDp);
            params.height = dp(context, artDp);
            state.artworkCard.setLayoutParams(params);
        }
    }

    private static void refresh(PlayerState state, boolean forceArtwork) {
        if (state == null || !state.active || state.refreshing) return;
        state.refreshing = true;
        try {
            ViewGroup root = state.root.get();
            if (root == null) return;
            TextView titleSource = (TextView) root.findViewById(TITLE_ID);
            TextView artistSource = (TextView) root.findViewById(ARTIST_ID);
            if (titleSource != null) state.title.setText(titleSource.getText());
            if (artistSource != null) state.artist.setText(artistSource.getText());

            ImageView source = findAlbumArtwork(state);
            Drawable drawable = source == null ? null : source.getDrawable();
            if (source != null && drawable != null
                && (forceArtwork || drawable != state.lastArtworkDrawable
                    || state.artworkImage.getDrawable() == null)) {
                Bitmap bitmap = snapshotArtwork(source);
                if (bitmap != null) {
                    Bitmap previous = state.lastArtworkBitmap;
                    state.lastArtworkBitmap = bitmap;
                    state.lastArtworkDrawable = drawable;
                    state.artworkImage.setImageBitmap(bitmap);
                    if (state.backdropImage != null) state.backdropImage.setImageBitmap(bitmap);
                    applyTrackBackdrop(state, bitmap);
                    if (previous != null && previous != bitmap && !previous.isRecycled()) {
                        previous.recycle();
                    }
                }
            }

            updateTimeLabels(state);
            if (state.lyricsText != null && state.lyricsCard != null) {
                state.lyricsCard.setVisibility(
                    state.lyricsText.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE
                );
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Replacement refresh failed", error);
        } finally {
            state.refreshing = false;
        }
    }

    private static void applyTrackBackdrop(PlayerState state, Bitmap bitmap) {
        if (state == null || bitmap == null || bitmap.isRecycled()) return;
        long red = 0, green = 0, blue = 0, count = 0;
        int stepX = Math.max(1, bitmap.getWidth() / 24);
        int stepY = Math.max(1, bitmap.getHeight() / 24);
        for (int y = stepY / 2; y < bitmap.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < bitmap.getWidth(); x += stepX) {
                int color = bitmap.getPixel(x, y);
                red += Color.red(color); green += Color.green(color); blue += Color.blue(color);
                count++;
            }
        }
        if (count == 0) return;
        int r = (int) (red / count), g = (int) (green / count), b = (int) (blue / count);
        int ambient = Color.rgb((r * 2 + 34) / 3, (g * 2 + 104) / 3, (b * 2 + 126) / 3);
        GradientDrawable gradient = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {Color.rgb(9, 13, 27), ambient, Color.rgb(7, 29, 39)});
        ViewGroup root = state.root.get();
        if (root != null) root.setBackground(gradient);
    }

    private static void updateTimeLabels(PlayerState state) {
        if (state.nativeTimeLabels.size() >= 2) {
            ArrayList<TextView> ordered = new ArrayList<>();
            for (WeakReference<TextView> ref : state.nativeTimeLabels) {
                TextView view = ref.get();
                if (view != null) ordered.add(view);
            }
            Collections.sort(ordered, Comparator.comparingInt(View::getLeft));
            if (ordered.size() >= 2) {
                state.elapsedText.setText(ordered.get(0).getText());
                state.durationText.setText(ordered.get(ordered.size() - 1).getText());
                return;
            }
        }
        SeekBar seek = state.nativeSeekBar;
        if (seek != null) {
            state.elapsedText.setText(formatTime(seek.getProgress()));
            state.durationText.setText(formatTime(seek.getMax()));
        }
    }

    private static void startTicker(PlayerState state) {
        if (state.ticker != null) MAIN.removeCallbacks(state.ticker);
        state.ticker = new Runnable() {
            @Override
            public void run() {
                if (!state.active || activeState != state) return;
                refresh(state, false);
                MAIN.postDelayed(this, 280L);
            }
        };
        MAIN.post(state.ticker);
    }

    public static void onTrackChanged(Object controller) {
        MAIN.post(() -> {
            PlayerState state = activeState;
            if (state == null || !state.active || state.controller.get() != controller) return;
            state.lastArtworkDrawable = null;
            scheduleRefresh(state, 160L);
            scheduleRefresh(state, 420L);
            scheduleRefresh(state, 850L);
        });
    }

    public static void onPlaybackStateChanged(Object controller, Object playbackState) {
        MAIN.post(() -> {
            PlayerState state = activeState;
            if (state == null || !state.active || state.controller.get() != controller) return;
            refresh(state, false);
        });
    }

    private static void scheduleRefresh(PlayerState state, long delay) {
        Runnable pending = new Runnable() {
            @Override
            public void run() {
                state.pending.remove(this);
                if (state.active && activeState == state) refresh(state, true);
            }
        };
        state.pending.add(pending);
        MAIN.postDelayed(pending, delay);
    }

    /** Hooked at Full Player scene detach. The argument may be the outer scene host. */
    public static void detach(Object controller, ViewGroup sceneHost) {
        if (controller == null) return;
        runOnMain(() -> {
            ArrayList<PlayerState> matches = new ArrayList<>();
            for (Map.Entry<ViewGroup, PlayerState> entry : STATES.entrySet()) {
                PlayerState state = entry.getValue();
                if (state != null && state.controller.get() == controller) {
                    ViewGroup owner = state.sceneHost.get();
                    if (sceneHost == null || owner == sceneHost
                        || state.root.get() == sceneHost) matches.add(state);
                }
            }
            for (PlayerState state : matches) clearState(state);
        });
    }

    public static void release(Object controller) {
        if (controller == null) return;
        runOnMain(() -> {
            ArrayList<PlayerState> matches = new ArrayList<>();
            for (PlayerState state : STATES.values()) {
                if (state != null && state.controller.get() == controller) matches.add(state);
            }
            for (PlayerState state : matches) clearState(state);
        });
    }

    private static void clearState(PlayerState state) {
        if (state == null || !state.active || state.restoring) return;
        state.restoring = true;
        state.active = false;
        for (Runnable pending : new ArrayList<>(state.pending)) MAIN.removeCallbacks(pending);
        state.pending.clear();
        if (state.ticker != null) MAIN.removeCallbacks(state.ticker);

        ViewGroup root = state.root.get();
        if (root != null) InlineLyricsExtension.clearExternalLyricsTarget(root);

        if (state.surface != null && state.surface.getParent() instanceof ViewGroup) {
            ((ViewGroup) state.surface.getParent()).removeView(state.surface);
        }
        if (state.backdropImage != null
            && state.backdropImage.getParent() instanceof ViewGroup) {
            ((ViewGroup) state.backdropImage.getParent()).removeView(state.backdropImage);
        }

        restoreMovedViews(state);
        restoreHiddenViews(state);
        restoreSeekBarAppearance(state);
        restoreImageTints(state);
        if (root != null) root.setBackground(state.originalRootBackground);

        if (state.lastArtworkBitmap != null && !state.lastArtworkBitmap.isRecycled()) {
            state.lastArtworkBitmap.recycle();
            state.lastArtworkBitmap = null;
        }
        if (root != null) STATES.remove(root);
        if (activeState == state) activeState = null;
        Log.i(TAG, "Replacement detached; original native hierarchy and controls restored");
    }

    private static void restoreMovedViews(PlayerState state) {
        ArrayList<NativeViewRecord> records = new ArrayList<>(state.movedViews);
        Collections.sort(records, (a, b) -> {
            if (a.parent == b.parent) return Integer.compare(a.index, b.index);
            return Integer.compare(System.identityHashCode(a.parent),
                System.identityHashCode(b.parent));
        });

        for (NativeViewRecord record : records) {
            if (record.parent == null || record.view == null) continue;
            ViewParent current = record.view.getParent();
            if (current instanceof ViewGroup) ((ViewGroup) current).removeView(record.view);
            int index = Math.max(0, Math.min(record.index, record.parent.getChildCount()));
            ViewGroup.LayoutParams params = record.layoutParams;
            try {
                if (params == null) record.parent.addView(record.view, index);
                else record.parent.addView(record.view, index, params);
                record.view.setVisibility(record.visibility);
                record.view.setAlpha(record.alpha);
                if (record.view instanceof ImageView) {
                    ((ImageView) record.view).setColorFilter(record.originalColorFilter);
                }
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not restore a native player control", error);
            }
        }
        state.movedViews.clear();
    }

    private static void hideNative(PlayerState state, View view) {
        if (view == null) return;
        for (HiddenViewRecord record : state.hiddenViews) {
            if (record.view == view) return;
        }
        state.hiddenViews.add(new HiddenViewRecord(view));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setVisibility(View.INVISIBLE);
    }

    private static void restoreHiddenViews(PlayerState state) {
        for (HiddenViewRecord record : state.hiddenViews) {
            if (record.view == null || record.view.getParent() == null) continue;
            record.view.setImportantForAccessibility(record.accessibility);
            record.view.setVisibility(record.visibility);
        }
        state.hiddenViews.clear();
    }

    private static void restoreSeekBarAppearance(PlayerState state) {
        SeekBar seek = state.nativeSeekBar;
        if (seek == null) return;
        if (state.originalProgressDrawable != null) seek.setProgressDrawable(state.originalProgressDrawable);
        if (state.originalThumb != null) seek.setThumb(state.originalThumb);
        seek.setPadding(state.originalSeekPaddingLeft, state.originalSeekPaddingTop,
            state.originalSeekPaddingRight, state.originalSeekPaddingBottom);
    }

    private static LinkedHashSet<View> collectContentBranches(
        ViewGroup contentRoot, ArrayList<View> anchors
    ) {
        LinkedHashSet<View> branches = new LinkedHashSet<>();
        for (View anchor : anchors) {
            if (anchor == null || anchor == contentRoot) continue;
            View current = anchor;
            while (current.getParent() instanceof ViewGroup
                && current.getParent() != contentRoot) {
                current = (View) current.getParent();
            }
            if (current.getParent() == contentRoot) branches.add(current);
        }
        return branches;
    }

    private static ViewGroup findLowestCommonContainer(
        ViewGroup root, ArrayList<View> anchors
    ) {
        if (anchors.isEmpty()) return root;
        View first = anchors.get(0);
        if (first == null) return root;
        ViewParent parent = first.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup candidate = (ViewGroup) parent;
            boolean containsAll = true;
            for (View view : anchors) {
                if (view == null || !isDescendant(candidate, view)) {
                    containsAll = false;
                    break;
                }
            }
            if (containsAll) return candidate;
            if (candidate == root) break;
            parent = candidate.getParent();
        }
        return root;
    }

    private static ViewGroup findSafeContentContainer(
        ViewGroup root, ViewGroup candidate
    ) {
        if (candidate == null) return null;
        String name = candidate.getClass().getName();
        if (candidate instanceof FrameLayout || name.contains("ConstraintLayout")) {
            return candidate;
        }
        // Do not fall back to the outer scene host: hiding that branch could also
        // hide the native toolbar. A non-overlay-capable content parent is a safe
        // no-op rather than a risky hierarchy rewrite.
        return null;
    }

    private static boolean isDescendant(ViewGroup ancestor, View view) {
        View current = view;
        while (current != null) {
            if (current == ancestor) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static int findToolbarBottom(
        ViewGroup contentRoot, LinkedHashSet<View> contentBranches
    ) {
        int bottom = 0;
        int toolbarLimit = dp(contentRoot.getContext(), 112);
        int maxToolbarHeight = dp(contentRoot.getContext(), 104);
        for (int i = 0; i < contentRoot.getChildCount(); i++) {
            View child = contentRoot.getChildAt(i);
            if (contentBranches.contains(child) || child.getVisibility() != View.VISIBLE) continue;
            if (child.getTop() <= toolbarLimit && child.getHeight() <= maxToolbarHeight
                && child.getBottom() <= dp(contentRoot.getContext(), 152)) {
                bottom = Math.max(bottom, child.getBottom());
            }
        }
        if (bottom == 0) {
            bottom = contentRoot.getId() == CONTROLLER_ROOT_ID
                ? dp(contentRoot.getContext(), 68)
                : dp(contentRoot.getContext(), 8);
        }
        return bottom + dp(contentRoot.getContext(), 6);
    }

    private static void findNativeTimeLabels(
        View root, SeekBar seek, ArrayList<WeakReference<TextView>> output
    ) {
        ArrayList<TextView> candidates = new ArrayList<>();
        int[] seekLocation = new int[2];
        seek.getLocationInWindow(seekLocation);
        int seekCenterY = seekLocation[1] + seek.getHeight() / 2;
        collectTimeLabels(root, seekCenterY, dp(root.getContext(), 100), candidates);
        Collections.sort(candidates, Comparator.comparingInt(view -> {
            int[] location = new int[2];
            view.getLocationInWindow(location);
            return location[0];
        }));
        if (candidates.size() >= 2) {
            output.add(new WeakReference<>(candidates.get(0)));
            output.add(new WeakReference<>(candidates.get(candidates.size() - 1)));
        }
    }

    private static void collectTimeLabels(
        View view, int seekCenterY, int maxDistance, ArrayList<TextView> output
    ) {
        if (view instanceof TextView && view.getVisibility() == View.VISIBLE) {
            TextView text = (TextView) view;
            CharSequence value = text.getText();
            if (value != null && TIME_LABEL.matcher(value).matches()
                && text.getWidth() > 0 && text.getHeight() > 0) {
                int[] location = new int[2];
                text.getLocationInWindow(location);
                int centerY = location[1] + text.getHeight() / 2;
                if (Math.abs(centerY - seekCenterY) <= maxDistance) output.add(text);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTimeLabels(group.getChildAt(i), seekCenterY, maxDistance, output);
            }
        }
    }

    private static ImageView findAlbumArtwork(PlayerState state) {
        View artworkHost = state.nativeArtworkRoot == null
            ? null : state.nativeArtworkRoot.get();
        ImageView source = findLargestArtwork(artworkHost);
        if (source != null) return source;

        // Some Samsung builds place the animated cover in a sibling transition
        // host rather than inside the pager. Restrict fallback to that known
        // album-art host; never scan the whole player tree (which can pick avatars).
        ViewGroup root = state.root.get();
        if (root != null) {
            source = findLargestArtwork(root.findViewById(ALBUM_TRANSITION_ID));
        }
        if (source == null) {
            Log.w(TAG, "No album-art ImageView found inside the Full Player album hosts");
        }
        return source;
    }

    private static ImageView findLargestArtwork(View view) {
        ImageView[] best = new ImageView[] {null};
        long[] area = new long[] {0L};
        findLargestArtwork(view, best, area);
        return best[0];
    }

    private static void findLargestArtwork(View view, ImageView[] best, long[] area) {
        if (view == null) return;
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            long candidateArea = (long) image.getWidth() * (long) image.getHeight();
            if (image.getVisibility() == View.VISIBLE && image.getDrawable() != null
                && image.getWidth() > 0 && image.getHeight() > 0
                && candidateArea > area[0]) {
                best[0] = image;
                area[0] = candidateArea;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                findLargestArtwork(group.getChildAt(i), best, area);
            }
        }
    }

    private static Bitmap snapshotArtwork(ImageView source) {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) return null;
        float scale = Math.min(1.0f, 640.0f / Math.max(width, height));
        int targetWidth = Math.max(1, Math.round(width * scale));
        int targetHeight = Math.max(1, Math.round(height * scale));
        Bitmap bitmap = null;
        try {
            bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            source.draw(canvas);
            return bitmap;
        } catch (RuntimeException error) {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            Log.w(TAG, "Album-art snapshot failed", error);
            return null;
        }
    }

    private static TextView makeTimeLabel(Context context, int gravity) {
        TextView label = new TextView(context);
        label.setGravity(gravity | Gravity.CENTER_VERTICAL);
        label.setTextColor(Color.argb(205, 221, 229, 237));
        label.setTextSize(10.5f);
        label.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL
        ));
        return label;
    }

    private static Drawable glassBackground(int fill, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {fill, Color.argb(Color.alpha(fill) + 10, Color.red(fill),
                Color.green(fill), Color.blue(fill))}
        );
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(radius);
        drawable.setStroke(Math.max(1, radius / 24), stroke);
        return drawable;
    }

    private static Drawable createRoundedProgress(Context context) {
        int height = Math.max(1, dp(context, 4));
        GradientDrawable track = new GradientDrawable();
        track.setColor(Color.argb(66, 255, 255, 255));
        track.setCornerRadius(height / 2f);
        GradientDrawable progress = new GradientDrawable();
        progress.setColor(Color.argb(242, 245, 249, 253));
        progress.setCornerRadius(height / 2f);
        LayerDrawable layers = new LayerDrawable(new Drawable[] {
            track,
            new ClipDrawable(progress, Gravity.START, ClipDrawable.HORIZONTAL)
        });
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        for (int i = 0; i < 2; i++) {
            layers.setLayerWidth(i, -1);
            layers.setLayerHeight(i, height);
            layers.setLayerGravity(i, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        }
        return layers;
    }

    private static Drawable createThumb(Context context) {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.RECTANGLE);
        thumb.setCornerRadius(dp(context, 12));
        thumb.setColor(Color.argb(224, 242, 247, 252));
        thumb.setStroke(dp(context, 1), Color.argb(170, 255, 255, 255));
        thumb.setSize(dp(context, 28), dp(context, 15));
        return thumb;
    }

    private static ViewOutlineProvider roundOutline(final float radius) {
        return new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (view.getWidth() <= 0 || view.getHeight() <= 0) {
                    outline.setEmpty();
                    return;
                }
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        };
    }

    private static ViewGroup.LayoutParams cloneLayoutParams(ViewGroup.LayoutParams params) {
        if (params == null) return null;
        try {
            Constructor<?> constructor = params.getClass().getConstructor(params.getClass());
            return (ViewGroup.LayoutParams) constructor.newInstance(params);
        } catch (Exception ignored) {
            try {
                return new ViewGroup.MarginLayoutParams(params);
            } catch (RuntimeException error) {
                return new ViewGroup.LayoutParams(params);
            }
        }
    }

    private static ViewGroup.LayoutParams createSurfaceLayoutParams(
        Context context, ViewGroup parent, int topInsetPx
    ) {
        String parentName = parent.getClass().getName();
        if (parentName.contains("ConstraintLayout")) {
            try {
                // ConstraintLayout does not position MATCH_PARENT children like
                // FrameLayout. Use MATCH_CONSTRAINT plus four parent anchors.
                // Reflection avoids a compile-time dependency on Samsung's
                // bundled ConstraintLayout version inside the extension module.
                ClassLoader loader = parent.getClass().getClassLoader();
                Class<?> paramsClass = Class.forName(
                    "androidx.constraintlayout.widget.ConstraintLayout$LayoutParams",
                    true, loader
                );
                Constructor<?> constructor = paramsClass.getConstructor(int.class, int.class);
                ViewGroup.LayoutParams params =
                    (ViewGroup.LayoutParams) constructor.newInstance(0, 0);
                setConstraint(params, "leftToLeft", 0);
                setConstraint(params, "rightToRight", 0);
                setConstraint(params, "topToTop", 0);
                setConstraint(params, "bottomToBottom", 0);
                if (params instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins =
                        (ViewGroup.MarginLayoutParams) params;
                    margins.topMargin = topInsetPx;
                    margins.bottomMargin = dp(context, 6);
                }
                return params;
            } catch (Throwable error) {
                Log.e(TAG, "Could not create anchored ConstraintLayout params", error);
                return null;
            }
        }

        if (parent instanceof FrameLayout) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.TOP | Gravity.START
            );
            params.topMargin = topInsetPx;
            params.bottomMargin = dp(context, 6);
            return params;
        }

        // findSafeContentContainer() limits this path to supported parents.
        return null;
    }

    private static void setConstraint(Object params, String fieldName, int value)
        throws ReflectiveOperationException {
        Field field = params.getClass().getField(fieldName);
        field.setInt(params, value);
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static String formatTime(int milliseconds) {
        int totalSeconds = Math.max(0, milliseconds) / 1000;
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return minutes + ":" + (seconds < 10 ? "0" : "") + seconds;
    }

    private static void runOnMain(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) runnable.run();
        else MAIN.post(runnable);
    }
}
