package app.template.extension;

import android.graphics.Typeface;
import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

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
 * This extension intentionally depends only on Android framework view classes.
 * Samsung's RecyclerView implementation is discovered as a ViewGroup by class
 * name; no androidx.recyclerview class is referenced or loaded by this extension.
 *
 * The native adapters, list/grid managers, selection, click listeners, menu
 * actions, and accessibility remain owned by Samsung Music.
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
        final Map<ViewGroup, RecyclerState> lists = new HashMap<>();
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

    /**
     * Holds reversible spacing/artwork state for one native row. The listener
     * is attached to the row itself, not the RecyclerView, so no AndroidX
     * listener interface needs to be loaded.
     */
    private static final class ItemState implements View.OnAttachStateChangeListener {
        final WeakReference<View> item;
        final WeakReference<ViewGroup> list;
        ArtworkState artwork;

        boolean marginsCaptured;
        boolean originalRelativeMargins;
        int originalLeftMargin;
        int originalTopMargin;
        int originalRightMargin;
        int originalBottomMargin;
        int originalStartMargin;
        int originalEndMargin;

        ItemState(ViewGroup list, View item) {
            this.list = new WeakReference<>(list);
            this.item = new WeakReference<>(item);
            captureOriginalMargins(item);
            item.addOnAttachStateChangeListener(this);
        }

        private void captureOriginalMargins(View view) {
            ViewGroup.LayoutParams raw = view.getLayoutParams();
            if (!(raw instanceof ViewGroup.MarginLayoutParams)) return;

            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) raw;
            originalLeftMargin = params.leftMargin;
            originalTopMargin = params.topMargin;
            originalRightMargin = params.rightMargin;
            originalBottomMargin = params.bottomMargin;
            originalRelativeMargins = params.isMarginRelative();
            if (originalRelativeMargins) {
                originalStartMargin = params.getMarginStart();
                originalEndMargin = params.getMarginEnd();
            }
            marginsCaptured = true;
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            applyItemStyle(this);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            restoreItemStyle(this);
        }
    }

    private static final class RecyclerState {
        final WeakReference<ViewGroup> list;
        final WeakHashMap<View, ItemState> items = new WeakHashMap<>();
        final ViewTreeObserver observer;
        final ViewTreeObserver.OnGlobalLayoutListener layoutListener;

        RecyclerState(ViewGroup list) {
            this.list = new WeakReference<>(list);
            observer = list.getViewTreeObserver();
            layoutListener = () -> scanListChildren(this);
            if (observer.isAlive()) observer.addOnGlobalLayoutListener(layoutListener);
        }
    }

    /** Entry point injected into Main/E.x0(View, Bundle, boolean). */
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
        // Let ViewPager create its first pages before scanning native lists.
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
        HashSet<ViewGroup> foundLists = new HashSet<>();
        findLibraryLists(searchRoot, state, foundLists);

        ArrayList<ViewGroup> stale = new ArrayList<>();
        for (ViewGroup list : state.lists.keySet()) {
            if (list == null || !foundLists.contains(list)) stale.add(list);
        }
        for (ViewGroup list : stale) {
            RecyclerState old = state.lists.remove(list);
            releaseList(old);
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

    /**
     * Samsung's OneUiRecyclerView is treated only as a framework ViewGroup.
     * This avoids linking RecyclerView.ItemDecoration or any AndroidX nested type.
     */
    private static void findLibraryLists(
        View view, LibraryState state, HashSet<ViewGroup> found
    ) {
        if (view instanceof ViewGroup
            && view.getClass().getName().contains("OneUiRecyclerView")) {
            ViewGroup list = (ViewGroup) view;
            found.add(list);
            registerList(state, list);
            return;
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                findLibraryLists(group.getChildAt(i), state, found);
            }
        }
    }

    private static void registerList(LibraryState state, ViewGroup list) {
        if (state.lists.containsKey(list)) {
            scanListChildren(state.lists.get(list));
            return;
        }

        RecyclerState listState = new RecyclerState(list);
        state.lists.put(list, listState);
        scanListChildren(listState);
        Log.i(TAG, "Observed native My Music list through ViewGroup: "
            + list.getClass().getName());
    }

    private static void scanListChildren(RecyclerState state) {
        if (state == null) return;
        ViewGroup list = state.list.get();
        if (list == null) return;

        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child != null && child.getId() == ITEM_VIEW_ID) {
                styleItem(state, list, child);
            }
        }

        // RecyclerView can detach a recycled row while retaining the Java object.
        // Remove stale row observers only after the row no longer belongs to this list.
        for (View item : new ArrayList<>(state.items.keySet())) {
            if (item == null || item.getParent() != list) {
                releaseItem(state, item);
            }
        }
    }

    private static void styleItem(RecyclerState state, ViewGroup list, View item) {
        if (state == null || list == null || item == null || item.getId() != ITEM_VIEW_ID) return;

        ItemState itemState = state.items.get(item);
        if (itemState == null) {
            itemState = new ItemState(list, item);
            state.items.put(item, itemState);
        }

        applyItemStyle(itemState);
    }

    private static void applyItemStyle(ItemState state) {
        if (state == null) return;
        View item = state.item.get();
        ViewGroup list = state.list.get();
        if (item == null || list == null || item.getParent() != list) return;

        applyItemSpacing(state, item, isGrid(list));

        View thumbnail = item.findViewById(THUMBNAIL_ID);
        if (!(thumbnail instanceof ImageView)) return;

        ImageView image = (ImageView) thumbnail;
        ArtworkState saved = state.artwork;
        if (saved == null || saved.image.get() != image) {
            if (saved != null) restoreArtwork(saved);
            saved = new ArtworkState(image);
            state.artwork = saved;
        }

        float radius = dp(image, isGrid(list)
            ? GRID_ARTWORK_RADIUS_DP
            : LIST_ARTWORK_RADIUS_DP);
        image.setOutlineProvider(new RoundedArtworkOutline(radius));
        image.setClipToOutline(true);
        image.invalidateOutline();
    }

    private static void applyItemSpacing(ItemState state, View item, boolean grid) {
        ViewGroup.LayoutParams raw = item.getLayoutParams();
        if (!(raw instanceof ViewGroup.MarginLayoutParams)) return;

        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) raw;
        if (!state.marginsCaptured) state.captureOriginalMargins(item);
        if (!state.marginsCaptured) return;

        int horizontal = grid ? dp(item, 4) : 0;
        int top = dp(item, grid ? 5 : 1);
        int bottom = dp(item, grid ? 5 : 3);

        boolean changed;
        if (state.originalRelativeMargins) {
            int start = state.originalStartMargin + horizontal;
            int end = state.originalEndMargin + horizontal;
            changed = params.getMarginStart() != start
                || params.getMarginEnd() != end
                || params.topMargin != state.originalTopMargin + top
                || params.bottomMargin != state.originalBottomMargin + bottom;
            if (changed) {
                params.setMarginStart(start);
                params.setMarginEnd(end);
                params.topMargin = state.originalTopMargin + top;
                params.bottomMargin = state.originalBottomMargin + bottom;
            }
        } else {
            int left = state.originalLeftMargin + horizontal;
            int right = state.originalRightMargin + horizontal;
            changed = params.leftMargin != left
                || params.rightMargin != right
                || params.topMargin != state.originalTopMargin + top
                || params.bottomMargin != state.originalBottomMargin + bottom;
            if (changed) {
                params.setMargins(left,
                    state.originalTopMargin + top,
                    right,
                    state.originalBottomMargin + bottom);
            }
        }
        if (changed) item.setLayoutParams(params);
    }

    private static boolean isGrid(ViewGroup list) {
        try {
            Method method = list.getClass().getMethod("getLayoutManager");
            Object manager = method.invoke(list);
            if (manager == null) return false;
            String name = manager.getClass().getName();
            return name.contains("GridLayoutManager")
                || name.contains("StaggeredGridLayoutManager");
        } catch (Exception ignored) {
            // Unknown managers keep the conservative List spacing.
            return false;
        }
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

    private static void restoreItemStyle(ItemState state) {
        if (state == null) return;
        View item = state.item.get();
        if (item != null && state.marginsCaptured) {
            ViewGroup.LayoutParams raw = item.getLayoutParams();
            if (raw instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params =
                    (ViewGroup.MarginLayoutParams) raw;
                if (state.originalRelativeMargins) {
                    params.setMarginStart(state.originalStartMargin);
                    params.setMarginEnd(state.originalEndMargin);
                    params.topMargin = state.originalTopMargin;
                    params.bottomMargin = state.originalBottomMargin;
                } else {
                    params.setMargins(
                        state.originalLeftMargin,
                        state.originalTopMargin,
                        state.originalRightMargin,
                        state.originalBottomMargin
                    );
                }
                item.setLayoutParams(params);
            }
        }

        restoreArtwork(state.artwork);
        state.artwork = null;
    }

    private static void releaseItem(RecyclerState listState, View item) {
        if (listState == null || item == null) return;
        ItemState state = listState.items.remove(item);
        if (state == null) return;
        item.removeOnAttachStateChangeListener(state);
        restoreItemStyle(state);
    }

    private static void restoreArtwork(ArtworkState saved) {
        if (saved == null) return;
        ImageView image = saved.image.get();
        if (image == null) return;
        image.setOutlineProvider(saved.originalOutlineProvider);
        image.setClipToOutline(saved.originalClipToOutline);
        image.invalidateOutline();
    }

    private static void releaseList(RecyclerState state) {
        if (state == null) return;
        if (state.observer != null && state.observer.isAlive()) {
            state.observer.removeOnGlobalLayoutListener(state.layoutListener);
        }

        for (View item : new ArrayList<>(state.items.keySet())) {
            releaseItem(state, item);
        }
        state.items.clear();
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

        for (RecyclerState listState : new ArrayList<>(state.lists.values())) {
            releaseList(listState);
        }
        state.lists.clear();
        Log.i(TAG, "My Music library styling restored");
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
