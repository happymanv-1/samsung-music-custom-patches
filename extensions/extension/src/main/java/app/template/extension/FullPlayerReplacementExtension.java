package app.template.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.ColorFilter;
import android.graphics.Rect;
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
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
 * The native toolbar is left in its original hierarchy. Only the old artwork/metadata
 * views are hidden after real controller-owned actions and the SeekBar are moved.
 * Duplicate queue access is forwarded to the existing native Queue view.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class FullPlayerReplacementExtension {
    private static final String TAG = "FullPlayerReplacement";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int CONTROLLER_ROOT_ID = 0x7f0b01b7;
    private static final int BACKGROUND_CONTAINER_ID = 0x7f0b00c7;
    private static final int NAVIGATION_BAR_BG_ID = 0x7f0b03fa;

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
        final ArrayList<ImageTintRecord> imageTints = new ArrayList<>();

        NativeViewRecord(View view) {
            this.view = view;
            ViewParent currentParent = view.getParent();
            parent = currentParent instanceof ViewGroup ? (ViewGroup) currentParent : null;
            index = parent == null ? -1 : parent.indexOfChild(view);
            layoutParams = view.getLayoutParams();
            visibility = view.getVisibility();
            alpha = view.getAlpha();
            collectImageTintRecords(view, imageTints);
        }
    }

    private static final class ImageTintRecord {
        final ImageView view;
        final ColorFilter colorFilter;

        ImageTintRecord(ImageView view) {
            this.view = view;
            this.colorFilter = view.getColorFilter();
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

        FrameLayout surface;
        ImageView backdropImage;
        View backdropScrim;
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
        int artworkAccentColor = Color.rgb(38, 133, 154);
        View queueNativeButton;
        View addPlaylistNativeButton;
        int topInsetPx;
        View.OnLayoutChangeListener rootLayoutListener;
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
        state.queueNativeButton = root.findViewById(QUEUE_ID);
        state.addPlaylistNativeButton = root.findViewById(ADD_PLAYLIST_ID);
        // Artwork must come from the Full Player album pager/transition host,
        // never from an unrelated account/avatar image elsewhere in the scene.
        state.nativeArtworkRoot = new WeakReference<>(albumPager);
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
        // Let the art-derived surface show through behind the transparent gesture bar.
        hideNative(state, root.findViewById(NAVIGATION_BAR_BG_ID));
        hideNative(state, titleSource);
        hideNative(state, artistSource);
        for (WeakReference<TextView> timeLabel : state.nativeTimeLabels) {
            hideNative(state, timeLabel.get());
        }

        state.rootLayoutListener = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> updateExpandedVisibility(state);
        root.addOnLayoutChangeListener(state.rootLayoutListener);
        updateExpandedVisibility(state);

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
        // Samsung applies ConstraintSet to controller_root during scene transitions.
        surface.setId(View.generateViewId());
        surface.setClipChildren(false);
        surface.setClipToPadding(false);
        surface.setBackgroundColor(Color.TRANSPARENT);
        surface.setClickable(false);
        surface.setFocusable(false);
        state.surface = surface;

        // Full-screen blurred cover and tinted scrim render behind the unchanged OEM toolbar.
        ImageView backdrop = new ImageView(context);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setClickable(false);
        backdrop.setFocusable(false);
        backdrop.setAlpha(0.76f);
        applyBlurEffectCompat(backdrop, dp(context, 54));
        state.backdropImage = backdrop;
        surface.addView(backdrop, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));

        View scrim = new View(context);
        scrim.setClickable(false);
        scrim.setFocusable(false);
        scrim.setBackground(makeBackdropScrim(state.artworkAccentColor));
        state.backdropScrim = scrim;
        surface.addView(scrim, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackgroundColor(Color.TRANSPARENT);
        surface.addView(scroll, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        column.setPadding(
            dp(context, 18),
            state.topInsetPx + dp(context, 10),
            dp(context, 18),
            dp(context, 22)
        );
        scroll.addView(column, new ScrollView.LayoutParams(
            ScrollView.LayoutParams.MATCH_PARENT,
            ScrollView.LayoutParams.MATCH_PARENT
        ));
        state.contentColumn = column;

        // Centered square. FIT_CENTER preserves the full frame of landscape and portrait covers.
        FrameLayout artworkCard = new FrameLayout(context);
        artworkCard.setClipChildren(true);
        artworkCard.setClipToOutline(true);
        artworkCard.setOutlineProvider(roundOutline(dp(context, 30)));
        artworkCard.setElevation(dp(context, 15));
        artworkCard.setBackground(makeArtworkCardBackground(state.artworkAccentColor));
        state.artworkCard = artworkCard;

        ImageView art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.FIT_CENTER);
        art.setAdjustViewBounds(false);
        art.setClipToOutline(true);
        art.setOutlineProvider(roundOutline(dp(context, 24)));
        art.setBackgroundColor(Color.TRANSPARENT);
        artworkCard.addView(art, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        state.artworkImage = art;
        column.addView(artworkCard, new LinearLayout.LayoutParams(
            dp(context, 292), dp(context, 292)
        ));

        // Bidi-aware centered title and artist.
        TextView title = new TextView(context);
        title.setGravity(Gravity.CENTER);
        title.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        title.setTextColor(Color.WHITE);
        title.setTextSize(20.0f);
        title.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL
        ));
        title.setSingleLine(true);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 30)
        );
        titleParams.topMargin = dp(context, 14);
        column.addView(title, titleParams);
        state.title = title;

        TextView artist = new TextView(context);
        artist.setGravity(Gravity.CENTER);
        artist.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        artist.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        artist.setTextColor(Color.argb(194, 242, 245, 250));
        artist.setTextSize(14.5f);
        artist.setSingleLine(true);
        artist.setMaxLines(1);
        artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams artistParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 23)
        );
        artistParams.topMargin = dp(context, 2);
        artistParams.bottomMargin = dp(context, 22);
        column.addView(artist, artistParams);
        state.artist = artist;

        // Frosted capsule with floating badge and three synchronized lines.
        FrameLayout lyricsCard = new FrameLayout(context);
        lyricsCard.setClipChildren(false);
        lyricsCard.setClipToPadding(false);
        lyricsCard.setBackground(glassBackground(
            Color.argb(62, 92, 136, 155),
            Color.argb(82, 238, 247, 255),
            dp(context, 46)
        ));
        state.lyricsCard = lyricsCard;

        TextView lyricsText = new AnimatedLyricsTextView(context);
        lyricsText.setGravity(Gravity.CENTER);
        lyricsText.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        lyricsText.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        lyricsText.setTextColor(Color.WHITE);
        lyricsText.setTextSize(14.2f);
        lyricsText.setLineSpacing(dp(context, 3), 1.0f);
        lyricsText.setMaxLines(3);
        lyricsText.setMinLines(3);
        lyricsText.setPadding(dp(context, 18), dp(context, 11),
            dp(context, 18), dp(context, 8));
        lyricsText.setClickable(true);
        lyricsText.setFocusable(true);
        lyricsText.setContentDescription("Open full synchronized lyrics");
        lyricsText.setOnClickListener(v ->
            InlineLyricsExtension.openFullLyricsFromCustomPlayer()
        );
        lyricsText.setVerticalFadingEdgeEnabled(true);
        lyricsText.setFadingEdgeLength(dp(context, 12));
        lyricsCard.addView(lyricsText, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        state.lyricsText = lyricsText;

        TextView badge = new TextView(context);
        badge.setText("LYRICS  •  متزامن");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(10.5f);
        badge.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL
        ));
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(context, 11), dp(context, 2), dp(context, 11), dp(context, 2));
        badge.setBackground(glassBackground(
            Color.argb(190, 43, 58, 74),
            Color.argb(92, 245, 250, 255),
            dp(context, 18)
        ));
        badge.setElevation(dp(context, 5));
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 23),
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        badgeParams.topMargin = -dp(context, 11);
        lyricsCard.addView(badge, badgeParams);
        LinearLayout.LayoutParams lyricsParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 86)
        );
        lyricsParams.bottomMargin = dp(context, 18);
        column.addView(lyricsCard, lyricsParams);

        // Four quick actions. Samsung Music exposes only three distinct native quick-action views
        // in this build, so the final plus forwards to the genuine Add-to-Playlist view.
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setClipChildren(false);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 50)
        );
        actionParams.bottomMargin = dp(context, 12);
        column.addView(actions, actionParams);

        View queueButton = root.findViewById(QUEUE_ID);
        View favoriteButton = root.findViewById(FAVORITE_ID);
        View addPlaylistButton = root.findViewById(ADD_PLAYLIST_ID);
        addNativeButton(state, actions, queueButton, 48, Color.WHITE, false);
        addNativeButton(state, actions, favoriteButton, 48, Color.rgb(245, 104, 119), false);
        addNativeButton(state, actions, addPlaylistButton, 48, Color.WHITE, false);
        addNativeButton(state, actions, root.findViewById(REPEAT_ID), 48,
            Color.WHITE, false);

        // Original seek listener and progress value are retained; only the drawable and placement change.
        LinearLayout seekColumn = new LinearLayout(context);
        seekColumn.setOrientation(LinearLayout.VERTICAL);
        seekColumn.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams seekColumnParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 52)
        );
        seekColumnParams.bottomMargin = dp(context, 14);
        column.addView(seekColumn, seekColumnParams);

        captureAndMoveSeekBar(state, seekColumn);
        if (state.nativeSeekBar == null || state.nativeSeekBar.getParent() != seekColumn) {
            Log.w(TAG, "Replacement skipped: native SeekBar could not be moved");
            return false;
        }

        LinearLayout timeRow = new LinearLayout(context);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        seekColumn.addView(timeRow, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 18)
        ));
        state.elapsedText = makeTimeLabel(context, Gravity.START);
        state.durationText = makeTimeLabel(context, Gravity.END);
        timeRow.addView(state.elapsedText, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, 1.0f));
        timeRow.addView(state.durationText, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, 1.0f));

        // Frostered dock uses Samsung's real transport controls; final Queue glyph forwards to list_button.
        FrameLayout dock = new FrameLayout(context);
        dock.setClipToOutline(true);
        dock.setOutlineProvider(roundOutline(dp(context, 38)));
        dock.setBackground(glassBackground(
            Color.argb(70, 196, 216, 233),
            Color.argb(110, 241, 248, 255),
            dp(context, 38)
        ));
        dock.setElevation(dp(context, 5));
        LinearLayout transport = new LinearLayout(context);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(dp(context, 7), dp(context, 3), dp(context, 7), dp(context, 3));
        dock.addView(transport, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        LinearLayout.LayoutParams dockParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 62)
        );
        dockParams.topMargin = dp(context, 2);
        column.addView(dock, dockParams);

        addNativeButton(state, transport, root.findViewById(SHUFFLE_ID), 46,
            Color.WHITE, false);
        addNativeButton(state, transport, root.findViewById(PREVIOUS_ID), 46,
            Color.WHITE, false);
        addNativeButton(state, transport, root.findViewById(PLAY_PAUSE_ID), 58,
            Color.rgb(24, 35, 50), true);
        addNativeButton(state, transport, root.findViewById(NEXT_ID), 46,
            Color.WHITE, false);
        addForwardingAction(transport, queueButton, ActionGlyphView.GLYPH_QUEUE,
            "Queue", 46);

        state.lyricsCard.setVisibility(View.GONE);
        return true;
    }

    private static void addForwardingAction(
        LinearLayout row, View target, int glyph, String description, int sizeDp
    ) {
        if (target == null) {
            throw new IllegalStateException("Native action target unavailable for " + description);
        }
        Context context = row.getContext();
        FrameLayout slot = new FrameLayout(context);
        slot.setClickable(true);
        slot.setFocusable(true);
        slot.setContentDescription(description);
        LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(
            0, dp(context, sizeDp), 1.0f
        );
        row.addView(slot, slotParams);
        ActionGlyphView icon = new ActionGlyphView(context, glyph, Color.WHITE);
        slot.addView(icon, new FrameLayout.LayoutParams(
            dp(context, 27), dp(context, 27), Gravity.CENTER
        ));
        slot.setOnClickListener(v -> {
            if (target.isEnabled() && target.getVisibility() == View.VISIBLE) {
                target.performClick();
            }
        });
    }

    private static final class AnimatedLyricsTextView extends TextView {
        AnimatedLyricsTextView(Context context) {
            super(context);
        }

        @Override
        public void setText(CharSequence text, BufferType type) {
            boolean changed = getText() != null
                && !android.text.TextUtils.equals(getText(), text)
                && getWidth() > 0 && isShown();
            if (changed) {
                animate().cancel();
                setTranslationY(dp(getContext(), 5));
                setAlpha(0.54f);
            }
            super.setText(text, type);
            if (changed) {
                animate()
                    .translationY(0.0f)
                    .alpha(1.0f)
                    .setDuration(190L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
            }
        }
    }

    private static final class ActionGlyphView extends View {
        static final int GLYPH_PLUS = 1;
        static final int GLYPH_QUEUE = 2;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int glyph;
        private final int color;

        ActionGlyphView(Context context, int glyph, int color) {
            super(context);
            this.glyph = glyph;
            this.color = color;
            setClickable(false);
            setFocusable(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2.0f;
            float cy = getHeight() / 2.0f;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.0f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (glyph == GLYPH_PLUS) {
                float half = 8.0f * density;
                canvas.drawLine(cx - half, cy, cx + half, cy, paint);
                canvas.drawLine(cx, cy - half, cx, cy + half, paint);
                return;
            }
            float left = 2.5f * density;
            float right = getWidth() - 3.0f * density;
            canvas.drawLine(left, cy - 7.0f * density, right - 5.0f * density,
                cy - 7.0f * density, paint);
            canvas.drawLine(left, cy - 0.5f * density, right - 7.0f * density,
                cy - 0.5f * density, paint);
            canvas.drawLine(left, cy + 6.0f * density, right - 10.0f * density,
                cy + 6.0f * density, paint);
            paint.setStyle(Paint.Style.FILL);
            float noteX = right - 2.0f * density;
            float noteY = cy + 5.0f * density;
            canvas.drawCircle(noteX - 2.0f * density, noteY, 2.3f * density, paint);
            canvas.drawLine(noteX, noteY, noteX, cy - 8.0f * density, paint);
            canvas.drawLine(noteX, cy - 8.0f * density,
                noteX + 4.0f * density, cy - 6.0f * density, paint);
        }
    }

    private static void collectImageTintRecords(View view, ArrayList<ImageTintRecord> out) {
        if (view instanceof ImageView) out.add(new ImageTintRecord((ImageView) view));
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectImageTintRecords(group.getChildAt(i), out);
            }
        }
    }

    private static void tintNativeTree(View view, int color) {
        if (view instanceof ImageView) {
            ((ImageView) view).setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                tintNativeTree(group.getChildAt(i), color);
            }
        }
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
        addNativeButton(state, row, nativeView, requestedSizeDp, Color.WHITE, false);
    }

    private static void addNativeButton(
        PlayerState state, LinearLayout row, View nativeView, int requestedSizeDp,
        int tintColor, boolean primary
    ) {
        if (nativeView == null || !(nativeView.getParent() instanceof ViewGroup)) {
            throw new IllegalStateException("Required Samsung native button is unavailable");
        }
        NativeViewRecord record = findRecord(state, nativeView);
        if (record == null) {
            record = new NativeViewRecord(nativeView);
            state.movedViews.add(record);
        }

        nativeView.animate().cancel();
        nativeView.clearAnimation();
        ((ViewGroup) nativeView.getParent()).removeView(nativeView);

        Context context = row.getContext();
        FrameLayout slot = new FrameLayout(context);
        slot.setClipChildren(false);
        if (primary) {
            GradientDrawable disc = new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(Color.WHITE);
            disc.setStroke(dp(context, 1), Color.argb(120, 255, 255, 255));
            slot.setBackground(disc);
            slot.setElevation(dp(context, 8));
        }
        LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(
            0, dp(context, requestedSizeDp), 1.0f
        );
        row.addView(slot, slotParams);

        FrameLayout.LayoutParams nativeParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        );
        slot.addView(nativeView, nativeParams);
        tintNativeTree(nativeView, tintColor);
        nativeView.setVisibility(View.VISIBLE);
        nativeView.setAlpha(1.0f);
        nativeView.setTranslationX(0.0f);
        nativeView.setTranslationY(0.0f);
        nativeView.setScaleX(1.0f);
        nativeView.setScaleY(1.0f);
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
            LinearLayout.LayoutParams.MATCH_PARENT, dp(host.getContext(), 30)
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
        int availableByWidth = Math.round(widthDp * 0.78f);
        int availableByHeight = Math.max(184, heightDp - 540);
        int artDp = Math.max(184, Math.min(300,
            Math.min(availableByWidth, availableByHeight)));
        ViewGroup.LayoutParams params = state.artworkCard.getLayoutParams();
        if (params != null && (params.width != dp(context, artDp)
            || params.height != dp(context, artDp))) {
            params.width = dp(context, artDp);
            params.height = dp(context, artDp);
            state.artworkCard.setLayoutParams(params);
        }
    }

    /**
     * The same controller_root id is reused during Full Player collapse. Hide the
     * entire replacement surface while it is Mini Player-sized so neither its
     * lyrics capsule nor any custom controls can remain over the Mini Player.
     */
    private static void updateExpandedVisibility(PlayerState state) {
        if (state == null || !state.active || state.surface == null) return;
        ViewGroup root = state.root.get();
        if (root == null) return;
        int screenHeight = root.getResources().getDisplayMetrics().heightPixels;
        boolean expanded = root.isAttachedToWindow()
            && root.getPaddingTop() == 0
            && screenHeight > 0
            && root.getHeight() > screenHeight * 0.60f;
        int wanted = expanded ? View.VISIBLE : View.INVISIBLE;
        if (state.surface.getVisibility() != wanted) {
            state.surface.setVisibility(wanted);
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
                    applyArtworkPalette(state, bitmap);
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
        if (root != null) {
            if (state.rootLayoutListener != null) {
                root.removeOnLayoutChangeListener(state.rootLayoutListener);
                state.rootLayoutListener = null;
            }
            InlineLyricsExtension.clearExternalLyricsTarget(root);
        }

        if (state.surface != null && state.surface.getParent() instanceof ViewGroup) {
            ((ViewGroup) state.surface.getParent()).removeView(state.surface);
        }

        restoreMovedViews(state);
        restoreHiddenViews(state);
        restoreSeekBarAppearance(state);

        if (state.artworkImage != null) state.artworkImage.setImageDrawable(null);
        if (state.backdropImage != null) state.backdropImage.setImageDrawable(null);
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
                for (ImageTintRecord tint : record.imageTints) {
                    if (tint.view != null) tint.view.setColorFilter(tint.colorFilter);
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
        if (source == null || source.getDrawable() == null) return null;
        Drawable original = source.getDrawable();
        int intrinsicWidth = original.getIntrinsicWidth();
        int intrinsicHeight = original.getIntrinsicHeight();
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            intrinsicWidth = Math.max(1, source.getWidth());
            intrinsicHeight = Math.max(1, source.getHeight());
        }
        float scale = Math.min(1.0f, 960.0f / Math.max(intrinsicWidth, intrinsicHeight));
        int targetWidth = Math.max(1, Math.round(intrinsicWidth * scale));
        int targetHeight = Math.max(1, Math.round(intrinsicHeight * scale));
        Bitmap bitmap = null;
        Drawable drawable = original;
        Rect previousBounds = new Rect(original.getBounds());
        try {
            Drawable.ConstantState constantState = original.getConstantState();
            if (constantState != null) {
                drawable = constantState.newDrawable(source.getResources()).mutate();
            }
            bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, targetWidth, targetHeight);
            drawable.draw(canvas);
            return bitmap;
        } catch (RuntimeException error) {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            Log.w(TAG, "Album-art drawable snapshot failed; using measured ImageView", error);
            int width = Math.max(1, source.getWidth());
            int height = Math.max(1, source.getHeight());
            try {
                bitmap = Bitmap.createBitmap(Math.min(width, 960), Math.min(height, 960),
                    Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);
                drawable = source.getDrawable();
                Rect oldBounds = new Rect(drawable.getBounds());
                drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                drawable.draw(canvas);
                drawable.setBounds(oldBounds);
                return bitmap;
            } catch (RuntimeException fallbackError) {
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                Log.w(TAG, "Album-art fallback snapshot failed", fallbackError);
                return null;
            }
        } finally {
            if (drawable == original) original.setBounds(previousBounds);
        }
    }

    /**
     * Android 12+ blur is resolved reflectively so the extension remains compatible
     * with the repository's Android API 26 verification signature.
     */
    private static void applyBlurEffectCompat(View view, float radiusPx) {
        if (Build.VERSION.SDK_INT < 31 || view == null) return;
        try {
            Class<?> effectClass = Class.forName("android.graphics.RenderEffect");
            Class<?> tileModeClass = Class.forName("android.graphics.Shader$TileMode");
            Object clamp = tileModeClass.getField("CLAMP").get(null);
            Method create = effectClass.getMethod(
                "createBlurEffect", float.class, float.class, tileModeClass
            );
            Object effect = create.invoke(null, radiusPx, radiusPx, clamp);
            Method setEffect = View.class.getMethod("setRenderEffect", effectClass);
            setEffect.invoke(view, effect);
        } catch (Throwable error) {
            Log.w(TAG, "Hardware blur unavailable; retaining palette gradient background", error);
        }
    }

    private static int mixColor(int color, int target, float amount) {
        float inverse = 1.0f - amount;
        return Color.rgb(
            Math.round(Color.red(color) * inverse + Color.red(target) * amount),
            Math.round(Color.green(color) * inverse + Color.green(target) * amount),
            Math.round(Color.blue(color) * inverse + Color.blue(target) * amount)
        );
    }

    private static int extractAccentColor(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return Color.rgb(38, 133, 154);
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        float bestScore = -1.0f;
        int best = Color.rgb(38, 133, 154);
        float[] hsv = new float[3];
        int stepX = Math.max(1, width / 28);
        int stepY = Math.max(1, height / 28);
        for (int y = stepY / 2; y < height; y += stepY) {
            for (int x = stepX / 2; x < width; x += stepX) {
                int color = bitmap.getPixel(x, y);
                Color.colorToHSV(color, hsv);
                if (hsv[2] < 0.18f || hsv[2] > 0.92f) continue;
                float score = hsv[1] * (1.0f - Math.abs(hsv[2] - 0.56f));
                if (score > bestScore) {
                    bestScore = score;
                    best = color;
                }
            }
        }
        return mixColor(best, Color.rgb(62, 111, 130), 0.12f);
    }

    private static Drawable makeBackdropScrim(int accent) {
        int cool = mixColor(accent, Color.rgb(13, 42, 59), 0.42f);
        int warm = mixColor(accent, Color.rgb(121, 82, 72), 0.48f);
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {
            Color.argb(232, 8, 15, 29),
            Color.argb(156, Color.red(cool), Color.green(cool), Color.blue(cool)),
            Color.argb(138, Color.red(warm), Color.green(warm), Color.blue(warm)),
            Color.argb(226, 7, 18, 33)
        });
    }

    private static Drawable makeArtworkCardBackground(int accent) {
        int top = mixColor(accent, Color.rgb(224, 232, 236), 0.58f);
        int bottom = mixColor(accent, Color.rgb(90, 112, 124), 0.40f);
        GradientDrawable background = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {
                Color.argb(220, Color.red(top), Color.green(top), Color.blue(top)),
                Color.argb(190, Color.red(bottom), Color.green(bottom), Color.blue(bottom))
            }
        );
        background.setCornerRadius(30.0f);
        background.setStroke(1, Color.argb(58, 255, 255, 255));
        return background;
    }

    private static void applyArtworkPalette(PlayerState state, Bitmap bitmap) {
        if (state == null || bitmap == null || bitmap.isRecycled()) return;
        int accent = extractAccentColor(bitmap);
        state.artworkAccentColor = accent;
        if (state.backdropScrim != null) {
            state.backdropScrim.setBackground(makeBackdropScrim(accent));
        }
        if (state.artworkCard != null) {
            state.artworkCard.setBackground(makeArtworkCardBackground(accent));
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
        thumb.setCornerRadius(dp(context, 10));
        thumb.setColor(Color.argb(232, 237, 244, 250));
        thumb.setStroke(dp(context, 1), Color.argb(178, 255, 255, 255));
        thumb.setSize(dp(context, 34), dp(context, 14));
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
