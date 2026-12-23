package app.template.extension;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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
 * The native toolbar is left in its original hierarchy. Original content branches
 * below the toolbar are hidden recursively only after native actions/seek are moved.
 * Native button listeners and the original SeekBar remain authoritative; no proxy
 * buttons or synthetic clicks are used.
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
    private static final Map<Object, Long> RESOLVER_GENERATIONS = new WeakHashMap<>();
    private static long nextResolverGeneration;
    private static PlayerState activeState;

    private FullPlayerReplacementExtension() {
    }

    private static final class NativeViewRecord {
        final View view;
        final ViewGroup parent;
        final int index;
        final ViewGroup.LayoutParams layoutParams;
        final int visibility;
        final float alpha;

        NativeViewRecord(View view) {
            this.view = view;
            ViewParent currentParent = view.getParent();
            parent = currentParent instanceof ViewGroup ? (ViewGroup) currentParent : null;
            index = parent == null ? -1 : parent.indexOfChild(view);
            layoutParams = view.getLayoutParams();
            visibility = view.getVisibility();
            alpha = view.getAlpha();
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

    /**
     * Captures original screen-relative bounds before native controls are moved.
     * This lets the replacement hide the complete old content branches without
     * hiding toolbar descendants that share the same parent container.
     */
    private static final class ContentNodeRecord {
        final View view;
        final int top;
        final int bottom;
        final ArrayList<ContentNodeRecord> children = new ArrayList<>();

        ContentNodeRecord(View view, int top, int bottom) {
            this.view = view;
            this.top = top;
            this.bottom = bottom;
        }
    }

    /**
     * Coherent set of Full Player views. Samsung duplicates title/artist IDs
     * between Mini Player and Full Player; the first findViewById() result can
     * therefore point at the collapsed Mini Player.
     */
    private static final class PlayerViews {
        final ViewGroup playerRoot;
        final ViewGroup commonRoot;
        final View albumPager;
        final TextView title;
        final TextView artist;
        final SeekBar seek;
        final View queue;
        final View favorite;
        final View addPlaylist;
        final View shuffle;
        final View previous;
        final View playPause;
        final View next;
        final View repeat;

        PlayerViews(ViewGroup playerRoot, ViewGroup commonRoot, View albumPager,
            TextView title, TextView artist, SeekBar seek, View queue, View favorite,
            View addPlaylist, View shuffle, View previous, View playPause, View next, View repeat) {
            this.playerRoot = playerRoot;
            this.commonRoot = commonRoot;
            this.albumPager = albumPager;
            this.title = title;
            this.artist = artist;
            this.seek = seek;
            this.queue = queue;
            this.favorite = favorite;
            this.addPlaylist = addPlaylist;
            this.shuffle = shuffle;
            this.previous = previous;
            this.playPause = playPause;
            this.next = next;
            this.repeat = repeat;
        }

        ArrayList<View> anchors() {
            ArrayList<View> result = new ArrayList<>();
            Collections.addAll(result, albumPager, title, artist, seek, queue, favorite,
                addPlaylist, shuffle, previous, playPause, next, repeat);
            return result;
        }
    }

    private static final class PlayerState {
        final WeakReference<Object> controller;
        final WeakReference<ViewGroup> sceneHost;
        final WeakReference<ViewGroup> root;
        final WeakReference<ViewGroup> contentRoot;
        WeakReference<View> nativeArtworkRoot = new WeakReference<>(null);
        WeakReference<TextView> nativeTitle = new WeakReference<>(null);
        WeakReference<TextView> nativeArtist = new WeakReference<>(null);
        final ArrayList<NativeViewRecord> movedViews = new ArrayList<>();
        final ArrayList<HiddenViewRecord> hiddenViews = new ArrayList<>();
        final ArrayList<Runnable> pending = new ArrayList<>();
        final ArrayList<WeakReference<TextView>> nativeTimeLabels = new ArrayList<>();

        FrameLayout surface;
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

    private static final int MAX_RESOLVE_ATTEMPTS = 140;
    private static final long RESOLVE_INTERVAL_MS = 120L;
    private static final int REQUIRED_STABLE_LAYOUTS = 2;

    private static long beginResolverGeneration(Object controller) {
        long generation = ++nextResolverGeneration;
        RESOLVER_GENERATIONS.put(controller, generation);
        return generation;
    }

    private static boolean isCurrentResolverGeneration(Object controller, long generation) {
        Long current = RESOLVER_GENERATIONS.get(controller);
        return current != null && current.longValue() == generation;
    }

    private static void invalidateResolverGeneration(Object controller) {
        if (controller != null) beginResolverGeneration(controller);
    }

    /**
     * Resolve the actual expanded Full Player subtree, not the first view carrying
     * controller_root/title/artist IDs. The album pager's measured area distinguishes
     * the expanded player from the Mini Player; sibling duplicate IDs are then
     * resolved by hierarchy distance to that album pager.
     */
    public static void onCreateExit(Object controller, ViewGroup sceneHost) {
        if (controller == null || sceneHost == null) return;
        final long generation = beginResolverGeneration(controller);
        Log.i(TAG, "Full Player createUi completed; resolving expanded Full Player anchors"
            + " controller=" + Integer.toHexString(System.identityHashCode(controller))
            + " sceneHost=" + Integer.toHexString(System.identityHashCode(sceneHost)));
        Runnable resolve = () -> resolveRoot(
            controller, sceneHost, generation, 0, -1, 0
        );
        if (Looper.myLooper() == Looper.getMainLooper()) resolve.run();
        else MAIN.post(resolve);
    }

    private static void resolveRoot(
        Object controller,
        ViewGroup sceneHost,
        long generation,
        int attempt,
        int previousHeight,
        int stableLayouts
    ) {
        if (!isCurrentResolverGeneration(controller, generation)) return;
        if (sceneHost == null || !sceneHost.isAttachedToWindow()) {
            retryResolve(controller, sceneHost, generation, attempt,
                previousHeight, stableLayouts, "scene host is not attached");
            return;
        }

        PlayerViews views = resolvePlayerViews(sceneHost);
        if (views == null) {
            retryResolve(controller, sceneHost, generation, attempt,
                previousHeight, stableLayouts, "expanded Full Player anchor set not resolved");
            return;
        }

        ViewGroup root = views.playerRoot;
        ViewGroup commonRoot = views.commonRoot;
        int sceneHeight = sceneHost.getHeight();
        int rootHeight = root.getHeight();
        int commonHeight = commonRoot.getHeight();
        int artworkHeight = views.albumPager.getHeight();
        int stableHeight = Math.max(rootHeight, commonHeight);
        // A sceneHost/commonRoot can span the whole screen even while it only
        // contains the Mini Player. Require a genuinely expanded album pager as
        // well; this prevents a full-height outer container from fooling the gate.
        boolean expanded = sceneHeight > 0
            && artworkHeight >= dp(sceneHost.getContext(), 160)
            && (stableHeight >= sceneHeight * 0.45f
                || artworkHeight >= sceneHeight * 0.24f);
        if (!root.isAttachedToWindow() || !expanded) {
            retryResolve(controller, sceneHost, generation, attempt,
                previousHeight, stableLayouts,
                "selected Full Player subtree is not expanded/measured"
                    + " scene=" + sceneHost.getWidth() + "x" + sceneHeight
                    + " playerRoot=" + root.getWidth() + "x" + rootHeight
                    + " commonRoot=" + commonRoot.getWidth() + "x" + commonHeight
                    + " albumPager=" + views.albumPager.getWidth() + "x" + artworkHeight);
            return;
        }

        if (views.previous.getWidth() <= 0 || views.playPause.getWidth() <= 0
            || views.next.getWidth() <= 0 || views.seek.getWidth() <= 0) {
            retryResolve(controller, sceneHost, generation, attempt,
                previousHeight, stableLayouts, "selected Full Player controls are not measured");
            return;
        }

        int stableCount = previousHeight > 0
            && Math.abs(stableHeight - previousHeight) <= dp(root.getContext(), 24)
            ? stableLayouts + 1 : 0;
        if (stableCount < REQUIRED_STABLE_LAYOUTS) {
            retryResolve(controller, sceneHost, generation, attempt,
                stableHeight, stableCount, "waiting for selected Full Player subtree to settle");
            return;
        }

        Log.i(TAG, "Expanded Full Player anchors resolved"
            + " scene=" + sceneHost.getWidth() + "x" + sceneHeight
            + " playerRoot=" + root.getClass().getName() + ":" + root.getWidth() + "x" + rootHeight
            + " commonRoot=" + commonRoot.getClass().getName() + ":" + commonRoot.getWidth() + "x" + commonHeight
            + " albumPager=" + views.albumPager.getWidth() + "x" + artworkHeight
            + " stableLayouts=" + stableCount);
        attach(controller, sceneHost, views);
    }

    private static PlayerViews resolvePlayerViews(ViewGroup sceneHost) {
        ArrayList<View> albumCandidates = new ArrayList<>();
        collectViewsWithId(sceneHost, ALBUM_PAGER_ID, albumCandidates);
        View albumPager = null;
        long largestArea = 0L;
        for (View candidate : albumCandidates) {
            if (!isEffectivelyVisible(candidate, sceneHost)
                || candidate.getWidth() <= 0 || candidate.getHeight() <= 0) continue;
            long area = (long) candidate.getWidth() * (long) candidate.getHeight();
            if (area > largestArea) {
                largestArea = area;
                albumPager = candidate;
            }
        }
        if (albumPager == null) return null;
        Log.d(TAG, "Album pager candidates=" + albumCandidates.size()
            + "; selected=" + albumPager.getWidth() + "x" + albumPager.getHeight());

        TextView title = asTextView(findNearestVisibleView(sceneHost, TITLE_ID, albumPager));
        TextView artist = asTextView(findNearestVisibleView(sceneHost, ARTIST_ID, albumPager));
        SeekBar seek = asSeekBar(findNearestVisibleView(sceneHost, SEEK_BAR_ID, albumPager));
        View queue = findNearestVisibleView(sceneHost, QUEUE_ID, albumPager);
        View favorite = findNearestVisibleView(sceneHost, FAVORITE_ID, albumPager);
        View addPlaylist = findNearestVisibleView(sceneHost, ADD_PLAYLIST_ID, albumPager);
        View shuffle = findNearestVisibleView(sceneHost, SHUFFLE_ID, albumPager);
        View previous = findNearestVisibleView(sceneHost, PREVIOUS_ID, albumPager);
        View playPause = findNearestVisibleView(sceneHost, PLAY_PAUSE_ID, albumPager);
        View next = findNearestVisibleView(sceneHost, NEXT_ID, albumPager);
        View repeat = findNearestVisibleView(sceneHost, REPEAT_ID, albumPager);

        if (title == null || artist == null || seek == null || queue == null
            || favorite == null || addPlaylist == null || shuffle == null
            || previous == null || playPause == null || next == null || repeat == null) {
            return null;
        }

        ArrayList<View> anchors = new ArrayList<>();
        Collections.addAll(anchors, albumPager, title, artist, seek, queue, favorite,
            addPlaylist, shuffle, previous, playPause, next, repeat);
        ViewGroup commonRoot = findLowestCommonContainer(sceneHost, anchors);
        if (commonRoot == null) return null;
        ViewGroup playerRoot = findControllerRootAncestor(sceneHost, albumPager, anchors);
        if (playerRoot == null) playerRoot = commonRoot;

        return new PlayerViews(playerRoot, commonRoot, albumPager, title, artist,
            seek, queue, favorite, addPlaylist, shuffle, previous, playPause, next, repeat);
    }

    private static View findNearestVisibleView(ViewGroup sceneHost, int id, View anchor) {
        ArrayList<View> candidates = new ArrayList<>();
        collectViewsWithId(sceneHost, id, candidates);
        View best = null;
        long bestScore = Long.MAX_VALUE;
        int[] anchorLocation = new int[2];
        anchor.getLocationInWindow(anchorLocation);
        int anchorCenterY = anchorLocation[1] + anchor.getHeight() / 2;
        for (View candidate : candidates) {
            if (candidate == anchor || !isEffectivelyVisible(candidate, sceneHost)
                || candidate.getWidth() <= 0 || candidate.getHeight() <= 0) continue;
            int[] location = new int[2];
            candidate.getLocationInWindow(location);
            int centerY = location[1] + candidate.getHeight() / 2;
            long score = (long) distanceBetween(anchor, candidate) * 100000L
                + Math.abs(centerY - anchorCenterY);
            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }

    private static void collectViewsWithId(View view, int id, ArrayList<View> output) {
        if (view == null) return;
        if (view.getId() == id) output.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectViewsWithId(group.getChildAt(i), id, output);
            }
        }
    }

    private static boolean isEffectivelyVisible(View view, ViewGroup root) {
        View current = view;
        while (current != null) {
            if (current.getVisibility() != View.VISIBLE) return false;
            if (current == root) return true;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static int distanceBetween(View first, View second) {
        ArrayList<View> ancestors = new ArrayList<>();
        View current = first;
        while (current != null) {
            ancestors.add(current);
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        int secondDepth = 0;
        current = second;
        while (current != null) {
            int firstDepth = ancestors.indexOf(current);
            if (firstDepth >= 0) return firstDepth + secondDepth;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
            secondDepth++;
        }
        return Integer.MAX_VALUE / 4;
    }

    private static ViewGroup findControllerRootAncestor(
        ViewGroup sceneHost, View anchor, ArrayList<View> anchors
    ) {
        View current = anchor;
        while (current != null) {
            if (current instanceof ViewGroup && current.getId() == CONTROLLER_ROOT_ID) {
                ViewGroup candidate = (ViewGroup) current;
                boolean containsAll = true;
                for (View view : anchors) {
                    if (view == null || !isDescendant(candidate, view)) {
                        containsAll = false;
                        break;
                    }
                }
                if (containsAll) return candidate;
            }
            if (current == sceneHost) break;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    private static TextView asTextView(View view) {
        return view instanceof TextView ? (TextView) view : null;
    }

    private static SeekBar asSeekBar(View view) {
        return view instanceof SeekBar ? (SeekBar) view : null;
    }

    private static void retryResolve(
        Object controller,
        ViewGroup sceneHost,
        long generation,
        int attempt,
        int previousHeight,
        int stableLayouts,
        String reason
    ) {
        if (attempt >= MAX_RESOLVE_ATTEMPTS) {
            Log.e(TAG, "Replacement attach aborted after " + attempt
                + " attempts: " + reason);
            return;
        }
        if (attempt == 0 || attempt % 20 == 19) {
            Log.d(TAG, "Waiting for Full Player attach: " + reason
                + " attempt=" + (attempt + 1));
        }
        MAIN.postDelayed(
            () -> resolveRoot(controller, sceneHost, generation, attempt + 1,
                previousHeight, stableLayouts),
            RESOLVE_INTERVAL_MS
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
        Object controller, ViewGroup sceneHost, PlayerViews views
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> attach(controller, sceneHost, views));
            return;
        }

        ViewGroup root = views.playerRoot;
        ViewGroup commonRoot = views.commonRoot;
        PlayerState existing = STATES.get(root);
        if (existing != null && existing.active) {
            if (existing.controller.get() == controller) return;
            clearState(existing);
        }
        if (activeState != null && activeState.root.get() != root) {
            clearState(activeState);
        }

        View albumPager = views.albumPager;
        TextView titleSource = views.title;
        TextView artistSource = views.artist;
        SeekBar seek = views.seek;
        ArrayList<View> anchors = views.anchors();

        ViewGroup contentRoot = findSafeContentContainer(sceneHost, commonRoot);
        if (contentRoot == null || contentRoot.getWidth() <= 0
            || contentRoot.getHeight() <= 0) {
            Log.e(TAG, "Replacement skipped: no measured overlay-capable parent"
                + "; commonRoot=" + commonRoot.getClass().getName()
                + "; playerRoot=" + root.getClass().getName()
                + "; sceneHost=" + sceneHost.getClass().getName()
                + "; rootSize=" + root.getWidth() + "x" + root.getHeight());
            return;
        }

        PlayerState state = new PlayerState(controller, sceneHost, root, contentRoot);
        state.nativeSeekBar = seek;
        state.nativeTitle = new WeakReference<>(titleSource);
        state.nativeArtist = new WeakReference<>(artistSource);
        state.nativeArtworkRoot = new WeakReference<>(albumPager);
        STATES.put(root, state);
        activeState = state;

        captureNativeViewPositions(state, root, views);

        LinkedHashSet<View> contentBranches = collectContentBranches(contentRoot, anchors);
        ArrayList<ContentNodeRecord> originalContentTree =
            snapshotContentBranches(contentRoot, contentBranches);
        state.topInsetPx = findToolbarBottom(contentRoot, contentBranches);

        Log.i(TAG, "Replacement target"
            + " playerRoot=" + root.getClass().getName()
            + " commonRoot=" + commonRoot.getClass().getName()
            + " surfaceParent=" + contentRoot.getClass().getName()
            + " surfaceParentSize=" + contentRoot.getWidth() + "x" + contentRoot.getHeight()
            + " originalBranches=" + originalContentTree.size()
            + " toolbarInset=" + state.topInsetPx);

        findNativeTimeLabels(commonRoot, seek, state.nativeTimeLabels);
        View albumTransition = findNearestVisibleView(sceneHost, ALBUM_TRANSITION_ID, albumPager);

        try {
            if (!buildReplacementSurface(state, root, contentRoot, views)) {
                clearState(state);
                return;
            }
        } catch (Throwable error) {
            Log.e(TAG, "Replacement surface could not be built; leaving native player intact", error);
            clearState(state);
            return;
        }

        hideNative(state, albumPager);
        hideNative(state, albumTransition);
        hideNative(state, titleSource);
        hideNative(state, artistSource);
        for (WeakReference<TextView> timeLabel : state.nativeTimeLabels) {
            hideNative(state, timeLabel.get());
        }

        int hiddenContentNodes = hideOriginalContentTree(
            state, originalContentTree, state.topInsetPx
        );
        if (hiddenContentNodes == 0) {
            Log.w(TAG, "No original Full Player content branches were hidden; "
                + "replacement surface still covers the selected content area");
        } else {
            Log.i(TAG, "Hidden original Full Player content nodes=" + hiddenContentNodes
                + "; preserved toolbar boundary=" + state.topInsetPx);
        }

        InlineLyricsExtension.setExternalLyricsTarget(root, state.lyricsText);
        refresh(state, true);
        layoutArtwork(state);
        startTicker(state);

        Log.i(TAG, "Full Player content replaced"
            + "; nativeActions=retained"
            + "; nativeSeekBar=retained"
            + "; toolbar=untouched"
            + "; topInsetPx=" + state.topInsetPx);
    }

    private static boolean buildReplacementSurface(
        PlayerState state, ViewGroup root, ViewGroup contentRoot, PlayerViews views
    ) {
        Context context = root.getContext();
        FrameLayout surface = new FrameLayout(context);
        // Samsung applies ConstraintSet to controller_root during the scene
        // transition. Every direct child of a ConstraintLayout must have an ID.
        // Generate one before insertion; NO_ID here crashes in transition end.
        surface.setId(View.generateViewId());
        surface.setClipChildren(false);
        surface.setClipToPadding(false);
        surface.setBackgroundColor(Color.rgb(12, 16, 22));
        surface.setClickable(true);
        surface.setOnClickListener(v -> { });
        surface.setFocusable(false);
        surface.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        state.surface = surface;

        ViewGroup.LayoutParams surfaceParams =
            createSurfaceLayoutParams(context, contentRoot, state.topInsetPx);
        if (surfaceParams == null) {
            Log.w(TAG, "Replacement skipped: could not create safe content-root layout params");
            return false;
        }
        contentRoot.addView(surface, surfaceParams);

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        surface.addView(scroll, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        // fillViewport makes the column at least as tall as the visible player
        // area. Centering vertically prevents the artwork/lyrics/transport stack
        // from bunching against the top when the full content fits on screen.
        column.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        column.setClipChildren(false);
        column.setPadding(dp(context, 18), dp(context, 8), dp(context, 18), dp(context, 12));
        scroll.addView(column, new ScrollView.LayoutParams(
            ScrollView.LayoutParams.MATCH_PARENT,
            ScrollView.LayoutParams.WRAP_CONTENT
        ));
        state.contentColumn = column;

        state.artworkCard = new FrameLayout(context);
        state.artworkCard.setClipToOutline(true);
        state.artworkCard.setOutlineProvider(roundOutline(dp(context, 24)));
        state.artworkCard.setBackground(glassBackground(
            Color.argb(26, 228, 239, 247), Color.argb(45, 255, 255, 255), dp(context, 24)
        ));
        ImageView art = new ImageView(context);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        art.setOutlineProvider(roundOutline(dp(context, 18)));
        FrameLayout.LayoutParams artImageParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        );
        artImageParams.setMargins(dp(context, 7), dp(context, 7), dp(context, 7), dp(context, 7));
        state.artworkCard.addView(art, artImageParams);
        state.artworkImage = art;
        column.addView(state.artworkCard, new LinearLayout.LayoutParams(
            dp(context, 260), dp(context, 260)
        ));

        state.title = new TextView(context);
        state.title.setGravity(Gravity.CENTER);
        state.title.setTextColor(Color.WHITE);
        state.title.setTextSize(20.0f);
        state.title.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL
        ));
        state.title.setMaxLines(1);
        state.title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 28)
        );
        titleParams.topMargin = dp(context, 12);
        column.addView(state.title, titleParams);

        state.artist = new TextView(context);
        state.artist.setGravity(Gravity.CENTER);
        state.artist.setTextColor(Color.argb(220, 226, 234, 241));
        state.artist.setTextSize(14.0f);
        state.artist.setMaxLines(1);
        state.artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams artistParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 22)
        );
        artistParams.topMargin = dp(context, 1);
        column.addView(state.artist, artistParams);

        state.lyricsCard = new FrameLayout(context);
        state.lyricsCard.setClipToOutline(true);
        state.lyricsCard.setOutlineProvider(roundOutline(dp(context, 28)));
        state.lyricsCard.setBackground(glassBackground(
            Color.argb(35, 86, 132, 151), Color.argb(52, 220, 237, 247), dp(context, 28)
        ));
        state.lyricsText = new TextView(context);
        state.lyricsText.setGravity(Gravity.CENTER);
        state.lyricsText.setTextColor(Color.WHITE);
        state.lyricsText.setTextSize(13.0f);
        state.lyricsText.setLineSpacing(dp(context, 2), 1.0f);
        state.lyricsText.setMaxLines(4);
        state.lyricsText.setPadding(dp(context, 16), dp(context, 7), dp(context, 16), dp(context, 7));
        state.lyricsText.setClickable(true);
        state.lyricsText.setOnClickListener(v ->
            InlineLyricsExtension.openFullLyricsFromCustomPlayer()
        );
        state.lyricsCard.addView(state.lyricsText, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        LinearLayout.LayoutParams lyricsParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 84)
        );
        lyricsParams.topMargin = dp(context, 11);
        column.addView(state.lyricsCard, lyricsParams);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 48)
        );
        actionParams.topMargin = dp(context, 10);
        column.addView(actions, actionParams);
        addNativeButton(state, actions, views.queue, 48);
        addNativeButton(state, actions, views.favorite, 48);
        addNativeButton(state, actions, views.addPlaylist, 48);

        LinearLayout seekColumn = new LinearLayout(context);
        seekColumn.setOrientation(LinearLayout.VERTICAL);
        seekColumn.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams seekColumnParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 46)
        );
        seekColumnParams.topMargin = dp(context, 8);
        column.addView(seekColumn, seekColumnParams);

        LinearLayout timeRow = new LinearLayout(context);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        seekColumn.addView(timeRow, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 16)
        ));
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

        FrameLayout transportBackground = new FrameLayout(context);
        transportBackground.setClipToOutline(true);
        transportBackground.setOutlineProvider(roundOutline(dp(context, 36)));
        transportBackground.setBackground(glassBackground(
            Color.argb(31, 220, 232, 241), Color.argb(48, 255, 255, 255), dp(context, 36)
        ));
        LinearLayout transport = new LinearLayout(context);
        transport.setOrientation(LinearLayout.HORIZONTAL);
        transport.setGravity(Gravity.CENTER);
        transport.setPadding(dp(context, 5), dp(context, 3), dp(context, 5), dp(context, 3));
        transportBackground.addView(transport, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        LinearLayout.LayoutParams transportParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 58)
        );
        transportParams.topMargin = dp(context, 10);
        column.addView(transportBackground, transportParams);

        addNativeButton(state, transport, views.shuffle, 42);
        addNativeButton(state, transport, views.previous, 48);
        addNativeButton(state, transport, views.playPause, 58);
        addNativeButton(state, transport, views.next, 48);
        addNativeButton(state, transport, views.repeat, 42);

        surface.addOnLayoutChangeListener((v, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> layoutArtwork(state));
        state.lyricsCard.setVisibility(View.GONE);
        return true;
    }

    private static void captureNativeViewPositions(
        PlayerState state, ViewGroup root, PlayerViews views
    ) {
        View[] selected = {
            views.queue, views.favorite, views.addPlaylist, views.shuffle,
            views.previous, views.playPause, views.next, views.repeat, views.seek
        };
        for (View view : selected) {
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
        LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(size, size);
        slotParams.leftMargin = dp(context, 3);
        slotParams.rightMargin = dp(context, 3);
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
        int reservedDp = 350;
        int availableArtDp = Math.max(168, heightDp - reservedDp);
        int artDp = Math.max(168, Math.min(284, Math.min(widthDp - 36, availableArtDp)));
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
            TextView titleSource = state.nativeTitle == null ? null : state.nativeTitle.get();
            TextView artistSource = state.nativeArtist == null ? null : state.nativeArtist.get();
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
            // Invalidate a pending createUi resolver so it cannot attach after the
            // native Full Player scene has already begun detaching.
            invalidateResolverGeneration(controller);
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
            // Also cancel any outstanding resolver when Samsung disposes the controller.
            invalidateResolverGeneration(controller);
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

        restoreMovedViews(state);
        restoreHiddenViews(state);
        restoreSeekBarAppearance(state);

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
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not restore a native player control", error);
            }
        }
        state.movedViews.clear();
    }

    private static void hideNative(PlayerState state, View view) {
        if (view == null) return;
        // Never set INVISIBLE on a native ancestor that already contains the
        // replacement surface; doing so would hide our new player together with
        // Samsung's album transition container.
        if (view instanceof ViewGroup && state.surface != null
            && isDescendant((ViewGroup) view, state.surface)) {
            Log.d(TAG, "Skipped hiding native ancestor of replacement surface: "
                + view.getClass().getName());
            return;
        }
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

    private static ArrayList<ContentNodeRecord> snapshotContentBranches(
        ViewGroup contentRoot, LinkedHashSet<View> branches
    ) {
        ArrayList<ContentNodeRecord> records = new ArrayList<>();
        int[] rootLocation = new int[2];
        contentRoot.getLocationInWindow(rootLocation);
        for (View branch : branches) {
            if (branch != null && branch.getParent() == contentRoot) {
                records.add(snapshotContentNode(branch, rootLocation[1]));
            }
        }
        return records;
    }

    private static ContentNodeRecord snapshotContentNode(View view, int rootWindowY) {
        int[] location = new int[2];
        view.getLocationInWindow(location);
        int top = location[1] - rootWindowY;
        ContentNodeRecord record = new ContentNodeRecord(
            view, top, top + Math.max(0, view.getHeight())
        );
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                record.children.add(snapshotContentNode(group.getChildAt(i), rootWindowY));
            }
        }
        return record;
    }

    private static int hideOriginalContentTree(
        PlayerState state, ArrayList<ContentNodeRecord> records, int toolbarBottom
    ) {
        int hidden = 0;
        for (ContentNodeRecord record : records) {
            hidden += hideOriginalContentNode(state, record, toolbarBottom);
        }
        return hidden;
    }

    private static int hideOriginalContentNode(
        PlayerState state, ContentNodeRecord record, int toolbarBottom
    ) {
        if (record == null || record.view == null || record.view == state.surface) return 0;

        // The snapshot includes the original native controls. They have now been
        // reparented into the replacement surface and must remain visible there.
        if (state.surface != null && isDescendant(state.surface, record.view)) return 0;

        // A node fully below the toolbar is old player content. Hide the highest
        // such node so its backgrounds, spacers, labels and residual containers
        // disappear together instead of leaving fragments of Samsung's layout.
        if (record.top >= toolbarBottom) {
            hideNative(state, record.view);
            return 1;
        }

        // A node above the toolbar boundary is part of the native toolbar region.
        if (record.bottom <= toolbarBottom) return 0;

        // A node that spans both regions must be split into its children; never
        // hide a parent that might also own collapse/EQ/More toolbar controls.
        int hidden = 0;
        for (ContentNodeRecord child : record.children) {
            hidden += hideOriginalContentNode(state, child, toolbarBottom);
        }
        return hidden;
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
        if (candidate == null || root == null) return null;

        // The lowest common ancestor of Samsung's album, metadata, SeekBar and
        // action views is not guaranteed to be an overlay-capable parent. It can
        // be a LinearLayout or another native content wrapper. Walk upward only
        // inside controller_root until a FrameLayout/ConstraintLayout is found.
        // Never climb into the outer scene host, because it may own the Mini
        // Player or the native toolbar outside this Full Player controller.
        ViewGroup current = candidate;
        while (current != null) {
            String name = current.getClass().getName();
            if (current instanceof FrameLayout || name.contains("ConstraintLayout")) {
                if (current == root || isDescendant(root, current)) {
                    return current;
                }
                return null;
            }
            if (current == root) break;
            ViewParent parent = current.getParent();
            current = parent instanceof ViewGroup ? (ViewGroup) parent : null;
        }

        Log.w(TAG, "No safe content container inside controller_root"
            + "; commonRoot=" + candidate.getClass().getName()
            + "; controllerRoot=" + root.getClass().getName());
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
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.WHITE);
        thumb.setStroke(dp(context, 1), Color.argb(120, 194, 216, 229));
        int size = dp(context, 14);
        thumb.setSize(size, size);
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
