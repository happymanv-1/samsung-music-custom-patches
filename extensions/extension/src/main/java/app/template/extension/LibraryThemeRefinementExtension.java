package app.template.extension;

import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Restrained Library styling for Samsung Music 16.2.46.0.
 *
 * The native list/grid rows, selection backgrounds, checkboxes, menu buttons,
 * click listeners, adapters and navigation remain owned by Samsung Music.
 * This extension adds only RecyclerView item spacing, rounded artwork clipping,
 * and a slightly stronger typeface for the active My Music tab label.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class LibraryThemeRefinementExtension {
    private static final String TAG = "LibraryTheme";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final int VIEW_PAGER_ID = 0x7f0b067a;
    private static final int TAB_LAYOUT_ID = 0x7f0b05dc;
    private static final int TAB_TEXT_ID = 0x7f0b05dd;
    private static final int ITEM_VIEW_ID = 0x7f0b0310;
    private static final int THUMBNAIL_ID = 0x7f0b060f;

    private static final int LIST_ARTWORK_RADIUS_DP = 8;
    private static final int GRID_ARTWORK_RADIUS_DP = 12;

    private static final WeakHashMap<ViewGroup, LibraryState> STATES = new WeakHashMap<>();
    private static final WeakHashMap<ViewGroup, RootAttachListener> ROOT_LISTENERS =
        new WeakHashMap<>();

    private LibraryThemeRefinementExtension() {
    }

    private static final class LibraryState {
        final WeakReference<ViewGroup> root;
        final Map<RecyclerView, RecyclerState> recyclers = new HashMap<>();
        final WeakHashMap<TextView, Typeface> originalTabTypefaces = new WeakHashMap<>();

        ViewGroup pager;
        ViewGroup tabLayout;
        Object pageChangeListener;
        Method removePageChangeListener;
        Runnable pendingRefresh;
        View.OnLayoutChangeListener rootLayoutListener;
        ViewTreeObserver.OnGlobalLayoutListener globalLayoutListener;
        View.OnLayoutChangeListener pagerLayoutListener;
        View.OnLayoutChangeListener tabLayoutListener;
        boolean active = true;

        LibraryState(ViewGroup root) {
            this.root = new WeakReference<>(root);
        }
    }

    private static final class RootAttachListener implements View.OnAttachStateChangeListener {
        private final WeakReference<ViewGroup> rootRef;

        RootAttachListener(ViewGroup root) {
            rootRef = new WeakReference<>(root);
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            ViewGroup root = rootRef.get();
            if (root != null) attach(root);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            ViewGroup root = rootRef.get();
            if (root != null) detach(root);
        }
    }

    private static final class ArtworkState {
        final WeakReference<ImageView> image;
        final ViewOutlineProvider originalOutlineProvider;
        final boolean originalClipToOutline;

        ArtworkState(ImageView image) {
            this.image = new WeakReference<>(image);
            originalOutlineProvider = image.getOutlineProvider();
            originalClipToOutline = image.getClipToOutline();
        }
    }

    private static final class RecyclerState {
        final WeakReference<RecyclerView> recycler;
        final WeakHashMap<View, ArtworkState> artwork = new WeakHashMap<>();
        final RecyclerView.OnChildAttachStateChangeListener childListener;
        final LibrarySpacingDecoration decoration;

        RecyclerState(RecyclerView recycler) {
            this.recycler = new WeakReference<>(recycler);
            decoration = new LibrarySpacingDecoration();

            childListener = new RecyclerView.OnChildAttachStateChangeListener() {
                @Override
                public void onChildViewAttachedToWindow(View view) {
                    RecyclerView parent = RecyclerState.this.recycler.get();
                    if (parent != null) styleItem(RecyclerState.this, parent, view);
                }

                @Override
                public void onChildViewDetachedFromWindow(View view) {
                    restoreItem(RecyclerState.this, view);
                }
            };
        }
    }

    /** Adds separation outside the native row bounds, so row content and touch targets stay intact. */
    private static final class LibrarySpacingDecoration extends RecyclerView.ItemDecoration {
        @Override
        public void getItemOffsets(
            Rect outRect, View view, RecyclerView parent, RecyclerView.State state
        ) {
            outRect.set(0, 0, 0, 0);
            if (view.getId() != ITEM_VIEW_ID) return;

            RecyclerView.LayoutManager manager = parent.getLayoutManager();
            if (manager == null || !manager.canScrollVertically()) return;

            String managerName = manager.getClass().getName();
            boolean grid = managerName.contains("GridLayoutManager")
                || managerName.contains("StaggeredGridLayoutManager");

            if (grid) {
                int horizontal = dp(parent, 4);
                int vertical = dp(parent, 5);
                outRect.set(horizontal, vertical, horizontal, vertical);
            } else {
                outRect.set(0, dp(parent, 1), 0, dp(parent, 3));
            }
        }
    }

    /** Entry point injected into Main/E.x0(View, Bundle, boolean) after the view is created. */
    public static void attach(View rootView) {
        if (rootView == null || !(rootView instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) rootView;

        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> attach(root));
            return;
        }

        ensureRootAttachListener(root);
        if (!root.isAttachedToWindow()) return;

        LibraryState existing = STATES.get(root);
        if (existing != null && existing.active) {
            scheduleRefresh(existing, 100L);
            return;
        }

        LibraryState state = new LibraryState(root);
        STATES.put(root, state);

        state.rootLayoutListener = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> scheduleRefresh(state, 120L);
        root.addOnLayoutChangeListener(state.rootLayoutListener);
        state.globalLayoutListener = () -> scheduleRefresh(state, 120L);
        root.getViewTreeObserver().addOnGlobalLayoutListener(state.globalLayoutListener);

        scheduleRefresh(state, 80L);
        // Follow-up passes let ViewPager create its first pages before we scan them.
        MAIN.postDelayed(() -> scheduleRefresh(state, 280L), 320L);
        MAIN.postDelayed(() -> scheduleRefresh(state, 420L), 720L);
        Log.i(TAG, "My Music library styling attached");
    }

    private static void ensureRootAttachListener(ViewGroup root) {
        if (ROOT_LISTENERS.containsKey(root)) return;
        RootAttachListener listener = new RootAttachListener(root);
        ROOT_LISTENERS.put(root, listener);
        root.addOnAttachStateChangeListener(listener);
    }

    private static void scheduleRefresh(LibraryState state, long delayMs) {
        if (state == null || !state.active) return;
        if (state.pendingRefresh != null) MAIN.removeCallbacks(state.pendingRefresh);

        state.pendingRefresh = () -> {
            state.pendingRefresh = null;
            refreshAttachedContent(state);
        };
        MAIN.postDelayed(state.pendingRefresh, delayMs);
    }

    private static void refreshAttachedContent(LibraryState state) {
        if (state == null || !state.active) return;
        ViewGroup root = state.root.get();
        if (root == null || !root.isAttachedToWindow()) return;

        View pagerView = root.findViewById(VIEW_PAGER_ID);
        View tabView = root.findViewById(TAB_LAYOUT_ID);

        if (pagerView instanceof ViewGroup) bindPager(state, (ViewGroup) pagerView);
        if (tabView instanceof ViewGroup) bindTabLayout(state, (ViewGroup) tabView);

        ViewGroup searchRoot = pagerView instanceof ViewGroup
            ? (ViewGroup) pagerView
            : root;
        HashSet<RecyclerView> visibleOrRetained = new HashSet<>();
        findLibraryRecyclerViews(searchRoot, state, visibleOrRetained);

        ArrayList<RecyclerView> stale = new ArrayList<>();
        for (RecyclerView recycler : state.recyclers.keySet()) {
            if (recycler == null || (!visibleOrRetained.contains(recycler)
                && !recycler.isAttachedToWindow())) {
                stale.add(recycler);
            }
        }
        for (RecyclerView recycler : stale) {
            RecyclerState old = state.recyclers.remove(recycler);
            releaseRecycler(old);
        }

        styleTabTypography(state);
    }

    private static void bindPager(LibraryState state, ViewGroup pager) {
        if (state.pager == pager) return;
        unbindPager(state);
        state.pager = pager;

        state.pagerLayoutListener = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> scheduleRefresh(state, 100L);
        pager.addOnLayoutChangeListener(state.pagerLayoutListener);

        try {
            Class<?> listenerType = Class.forName(
                "androidx.viewpager.widget.ViewPager$OnPageChangeListener"
            );
            Object listener = Proxy.newProxyInstance(
                listenerType.getClassLoader(),
                new Class<?>[] { listenerType },
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        if ("equals".equals(method.getName())) {
                            return proxy == (args == null ? null : args[0]);
                        }
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(proxy);
                        }
                        if ("toString".equals(method.getName())) {
                            return "LibraryThemePageChangeListener";
                        }
                    }
                    if ("onPageSelected".equals(method.getName())) {
                        scheduleRefresh(state, 160L);
                    }
                    return null;
                }
            );
            Method add = pager.getClass().getMethod("addOnPageChangeListener", listenerType);
            state.removePageChangeListener =
                pager.getClass().getMethod("removeOnPageChangeListener", listenerType);
            add.invoke(pager, listener);
            state.pageChangeListener = listener;
        } catch (Exception error) {
            Log.w(TAG, "Could not observe My Music page changes; layout refresh remains active", error);
        }
    }

    private static void unbindPager(LibraryState state) {
        ViewGroup pager = state.pager;
        if (pager != null && state.pagerLayoutListener != null) {
            pager.removeOnLayoutChangeListener(state.pagerLayoutListener);
        }
        if (pager != null && state.pageChangeListener != null
            && state.removePageChangeListener != null) {
            try {
                state.removePageChangeListener.invoke(pager, state.pageChangeListener);
            } catch (Exception error) {
                Log.w(TAG, "Could not remove the My Music page observer", error);
            }
        }
        state.pager = null;
        state.pageChangeListener = null;
        state.removePageChangeListener = null;
        state.pagerLayoutListener = null;
    }

    private static void bindTabLayout(LibraryState state, ViewGroup tabLayout) {
        if (state.tabLayout == tabLayout) return;
        if (state.tabLayout != null && state.tabLayoutListener != null) {
            state.tabLayout.removeOnLayoutChangeListener(state.tabLayoutListener);
        }
        state.tabLayout = tabLayout;
        state.tabLayoutListener = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> styleTabTypography(state);
        tabLayout.addOnLayoutChangeListener(state.tabLayoutListener);
        styleTabTypography(state);
    }

    private static void styleTabTypography(LibraryState state) {
        ViewGroup tabs = state.tabLayout;
        if (tabs == null) return;

        ArrayList<TextView> labels = new ArrayList<>();
        collectTabLabels(tabs, labels);
        for (TextView label : labels) {
            Typeface original = state.originalTabTypefaces.get(label);
            if (original == null) {
                original = label.getTypeface();
                state.originalTabTypefaces.put(label, original);
            }

            boolean selected = isInsideSelectedTab(label, tabs);
            if (selected) {
                label.setTypeface(original != null
                    ? Typeface.create(original, Typeface.BOLD)
                    : Typeface.create("sans-serif-medium", Typeface.NORMAL));
            } else {
                label.setTypeface(original);
            }
        }
    }

    private static void collectTabLabels(View view, ArrayList<TextView> output) {
        if (view.getId() == TAB_TEXT_ID && view instanceof TextView) {
            output.add((TextView) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTabLabels(group.getChildAt(i), output);
            }
        }
    }

    private static boolean isInsideSelectedTab(View view, ViewGroup tabLayout) {
        View current = view;
        while (current != null && current != tabLayout) {
            if (current.isSelected()) return true;
            if (!(current.getParent() instanceof View)) break;
            current = (View) current.getParent();
        }
        return false;
    }

    private static void findLibraryRecyclerViews(
        View view, LibraryState state, HashSet<RecyclerView> found
    ) {
        if (view instanceof RecyclerView
            && view.getClass().getName().contains("OneUiRecyclerView")) {
            RecyclerView recycler = (RecyclerView) view;
            found.add(recycler);
            registerRecycler(state, recycler);
            return;
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                findLibraryRecyclerViews(group.getChildAt(i), state, found);
            }
        }
    }

    private static void registerRecycler(LibraryState state, RecyclerView recycler) {
        if (state.recyclers.containsKey(recycler)) return;

        RecyclerState recyclerState = new RecyclerState(recycler);
        state.recyclers.put(recycler, recyclerState);

        try {
            recycler.addItemDecoration(recyclerState.decoration);
            recycler.addOnChildAttachStateChangeListener(recyclerState.childListener);
            for (int i = 0; i < recycler.getChildCount(); i++) {
                styleItem(recyclerState, recycler, recycler.getChildAt(i));
            }
            Log.i(TAG, "Styled native library RecyclerView: "
                + recycler.getClass().getName());
        } catch (RuntimeException error) {
            state.recyclers.remove(recycler);
            releaseRecycler(recyclerState);
            Log.w(TAG, "Could not attach library row styling", error);
        }
    }

    private static void styleItem(RecyclerState state, RecyclerView recycler, View item) {
        if (item == null || item.getId() != ITEM_VIEW_ID) return;

        View thumbnail = item.findViewById(THUMBNAIL_ID);
        if (!(thumbnail instanceof ImageView)) return;

        ImageView image = (ImageView) thumbnail;
        ArtworkState saved = state.artwork.get(item);
        if (saved == null || saved.image.get() != image) {
            if (saved != null) restoreArtwork(saved);
            saved = new ArtworkState(image);
            state.artwork.put(item, saved);
        }

        boolean grid = isGrid(recycler);
        float radius = dp(image, grid ? GRID_ARTWORK_RADIUS_DP : LIST_ARTWORK_RADIUS_DP);
        image.setOutlineProvider(new RoundedArtworkOutline(radius));
        image.setClipToOutline(true);
        image.invalidateOutline();
    }

    private static boolean isGrid(RecyclerView recycler) {
        RecyclerView.LayoutManager manager = recycler.getLayoutManager();
        if (manager == null) return false;
        String name = manager.getClass().getName();
        return name.contains("GridLayoutManager")
            || name.contains("StaggeredGridLayoutManager");
    }

    private static final class RoundedArtworkOutline extends ViewOutlineProvider {
        private final float radius;

        RoundedArtworkOutline(float radius) {
            this.radius = radius;
        }

        @Override
        public void getOutline(View view, Outline outline) {
            if (view.getWidth() <= 0 || view.getHeight() <= 0) {
                outline.setEmpty();
                return;
            }
            float safeRadius = Math.min(radius,
                Math.min(view.getWidth(), view.getHeight()) / 2.0f);
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), safeRadius);
        }
    }

    private static void restoreItem(RecyclerState state, View item) {
        ArtworkState saved = state.artwork.remove(item);
        if (saved != null) restoreArtwork(saved);
    }

    private static void restoreArtwork(ArtworkState saved) {
        if (saved == null) return;
        ImageView image = saved.image.get();
        if (image == null) return;
        image.setOutlineProvider(saved.originalOutlineProvider);
        image.setClipToOutline(saved.originalClipToOutline);
        image.invalidateOutline();
    }

    private static void releaseRecycler(RecyclerState state) {
        if (state == null) return;
        RecyclerView recycler = state.recycler.get();
        if (recycler != null) {
            try {
                recycler.removeOnChildAttachStateChangeListener(state.childListener);
                recycler.removeItemDecoration(state.decoration);
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not remove library RecyclerView styling", error);
            }
        }
        for (Map.Entry<View, ArtworkState> entry
            : new ArrayList<>(state.artwork.entrySet())) {
            restoreArtwork(entry.getValue());
        }
        state.artwork.clear();
    }

    /** Restores every extension-owned change when the My Music page leaves the screen. */
    public static void detach(View rootView) {
        if (rootView == null || !(rootView instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) rootView;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> detach(root));
            return;
        }

        LibraryState state = STATES.remove(root);
        if (state == null || !state.active) return;
        state.active = false;

        if (state.pendingRefresh != null) MAIN.removeCallbacks(state.pendingRefresh);
        if (state.rootLayoutListener != null) {
            root.removeOnLayoutChangeListener(state.rootLayoutListener);
        }
        if (state.globalLayoutListener != null) {
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(state.globalLayoutListener);
            }
        }
        unbindPager(state);

        if (state.tabLayout != null && state.tabLayoutListener != null) {
            state.tabLayout.removeOnLayoutChangeListener(state.tabLayoutListener);
        }
        for (Map.Entry<TextView, Typeface> entry
            : new ArrayList<>(state.originalTabTypefaces.entrySet())) {
            TextView label = entry.getKey();
            if (label != null) label.setTypeface(entry.getValue());
        }
        state.originalTabTypefaces.clear();

        for (RecyclerState recyclerState : new ArrayList<>(state.recyclers.values())) {
            releaseRecycler(recyclerState);
        }
        state.recyclers.clear();
        Log.i(TAG, "My Music library styling restored");
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
