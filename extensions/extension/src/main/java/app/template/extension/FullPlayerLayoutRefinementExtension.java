package app.template.extension;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * A reversible Full Player control-layout refinement for Samsung Music 16.2.46.0.
 *
 * The native control views remain in Samsung's ConstraintLayout chain. Only their
 * dimensions, horizontal margins and backgrounds are refined. No control is moved
 * to another parent, and no Samsung listener, playback callback or seek path changes.
 *
 * The independent lyrics card is anchored above the native seek bar by
 * InlineLyricsExtension. Before changing the control row, this class verifies that
 * every playback control begins below the seek bar with a clear vertical gap.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class FullPlayerLayoutRefinementExtension {
    private static final String TAG = "FullPlayerLayout";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final int TITLE_ID = 0x7f0b062d;
    private static final int ALBUM_PAGER_ID = 0x7f0b02b3;
    private static final int SEEK_BAR_ID = 0x7f0b04f2;
    private static final int SHUFFLE_ID = 0x7f0b055b;
    private static final int PREVIOUS_ID = 0x7f0b0470;
    private static final int PLAY_PAUSE_ID = 0x7f0b045e;
    private static final int NEXT_ID = 0x7f0b0409;
    private static final int REPEAT_ID = 0x7f0b04b0;

    private static final int FALLBACK_ACCENT = Color.rgb(112, 128, 154);
    private static final WeakHashMap<ViewGroup, PlayerState> STATES = new WeakHashMap<>();
    private static PlayerState activeState;

    private FullPlayerLayoutRefinementExtension() {
    }

    private static final class ControlState {
        final WeakReference<View> view;
        final Drawable originalBackground;
        final int originalWidth;
        final int originalHeight;
        final int originalLeftMargin;
        final int originalRightMargin;
        final int originalTopMargin;
        final int originalBottomMargin;
        final boolean hasMargins;
        final Field chainStyleField;
        final int originalChainStyle;
        final boolean hasChainStyle;
        boolean layoutChanged;

        ControlState(View control) {
            view = new WeakReference<>(control);
            originalBackground = control.getBackground();

            ViewGroup.LayoutParams params = control.getLayoutParams();
            originalWidth = params != null ? params.width : ViewGroup.LayoutParams.WRAP_CONTENT;
            originalHeight = params != null ? params.height : ViewGroup.LayoutParams.WRAP_CONTENT;

            if (params instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                originalLeftMargin = margins.leftMargin;
                originalRightMargin = margins.rightMargin;
                originalTopMargin = margins.topMargin;
                originalBottomMargin = margins.bottomMargin;
                hasMargins = true;
            } else {
                originalLeftMargin = 0;
                originalRightMargin = 0;
                originalTopMargin = 0;
                originalBottomMargin = 0;
                hasMargins = false;
            }

            Field foundField = null;
            int foundValue = 0;
            boolean found = false;
            if (params != null) {
                try {
                    foundField = params.getClass().getField("horizontalChainStyle");
                    foundValue = foundField.getInt(params);
                    found = true;
                } catch (Exception ignored) {
                    foundField = null;
                }
            }
            chainStyleField = foundField;
            originalChainStyle = foundValue;
            hasChainStyle = found;
        }
    }

    private static final class PlayerState {
        final WeakReference<ViewGroup> root;
        final WeakReference<Object> controller;
        final ArrayList<ControlState> controls = new ArrayList<>();
        final ArrayList<Runnable> pending = new ArrayList<>();
        WeakReference<TextView> title = new WeakReference<>(null);
        Typeface originalTitleTypeface;
        boolean titleTypefaceCaptured;

        ViewGroup transportParent;
        Drawable originalTransportBackground;
        float originalTransportElevation;
        boolean transportBackgroundCaptured;

        int accent = FALLBACK_ACCENT;
        boolean active = true;

        PlayerState(ViewGroup root, Object controller) {
            this.root = new WeakReference<>(root);
            this.controller = new WeakReference<>(controller);
        }
    }

    /** Called at the beginning of Samsung's Full Player scene setup. */
    public static void attachAfter(Object controller, ViewGroup root) {
        if (controller == null || root == null) return;
        MAIN.post(() -> attachOnMain(controller, root));
    }

    private static void attachOnMain(Object controller, ViewGroup root) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;

        PlayerState state = STATES.get(root);
        if (state != null && state.controller.get() != controller) {
            clearState(state);
            state = null;
        }

        if (activeState != null && activeState != state) {
            ViewGroup oldRoot = activeState.root.get();
            if (oldRoot != root) clearState(activeState);
        }

        if (state == null) {
            state = new PlayerState(root, controller);
            STATES.put(root, state);
        }
        activeState = state;

        applyRefinement(state);
        scheduleRefresh(state, 220L);
        scheduleRefresh(state, 620L);
        scheduleRefresh(state, 1100L);
    }

    /** Called before Samsung processes metadata for a new track. */
    public static void onTrackChanged(Object controller) {
        MAIN.post(() -> {
            PlayerState state = activeState;
            if (state == null || !state.active || state.controller.get() != controller) return;
            scheduleRefresh(state, 260L);
            scheduleRefresh(state, 720L);
            scheduleRefresh(state, 1250L);
        });
    }

    private static void scheduleRefresh(PlayerState state, long delayMs) {
        Runnable task = new Runnable() {
            @Override
            public void run() {
                state.pending.remove(this);
                if (!state.active || activeState != state) return;
                applyRefinement(state);
            }
        };
        state.pending.add(task);
        MAIN.postDelayed(task, delayMs);
    }

    private static void applyRefinement(PlayerState state) {
        ViewGroup root = state.root.get();
        if (root == null || !state.active) return;

        styleTitle(state, root);
        refreshArtworkAccent(state, root);
        applyControlRow(state, root);
    }

    private static void styleTitle(PlayerState state, ViewGroup root) {
        View titleView = root.findViewById(TITLE_ID);
        if (!(titleView instanceof TextView)) return;

        TextView title = (TextView) titleView;
        if (!state.titleTypefaceCaptured || state.title.get() != title) {
            state.title = new WeakReference<>(title);
            state.originalTitleTypeface = title.getTypeface();
            state.titleTypefaceCaptured = true;
        }

        // A medium native sans face gives the song title a clearer hierarchy;
        // size, text colour, marquee behaviour and accessibility remain Samsung-owned.
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private static void applyControlRow(PlayerState state, ViewGroup root) {
        View seekBar = root.findViewById(SEEK_BAR_ID);
        View[] buttons = new View[] {
            root.findViewById(SHUFFLE_ID),
            root.findViewById(PREVIOUS_ID),
            root.findViewById(PLAY_PAUSE_ID),
            root.findViewById(NEXT_ID),
            root.findViewById(REPEAT_ID)
        };

        if (seekBar == null || seekBar.getHeight() <= 0) return;
        for (View button : buttons) {
            if (button == null || button.getParent() == null || button.getHeight() <= 0) return;
        }

        // The lyrics rectangle ends 12dp above the seek bar. Keep all playback
        // controls below the seek bar, leaving at least 8dp after its lower edge.
        int[] seekLocation = new int[2];
        seekBar.getLocationInWindow(seekLocation);
        int safeControlTop = seekLocation[1] + seekBar.getHeight() + dp(root, 8);
        for (View button : buttons) {
            if (button.getVisibility() == View.VISIBLE) {
                int[] location = new int[2];
                button.getLocationInWindow(location);
                if (location[1] < safeControlTop) {
                    Log.i(TAG, "Keeping Samsung control geometry: a native control is too close to the lyric/seek area");
                    return;
                }
            }
        }

        ViewGroup parent = (ViewGroup) buttons[0].getParent();
        if (parent == null) return;
        for (View button : buttons) {
            if (button.getParent() != parent) return;
            ViewGroup.LayoutParams params = button.getLayoutParams();
            if (params == null
                || !(params instanceof ViewGroup.MarginLayoutParams)
                || !params.getClass().getName().contains("ConstraintLayout$LayoutParams")) {
                // Styling still proceeds below, but never guess a foreign layout's
                // geometry or replace Samsung's parent-specific LayoutParams.
                parent = null;
                break;
            }
        }

        ViewGroup currentTransportParent =
            buttons[0].getParent() instanceof ViewGroup
                ? (ViewGroup) buttons[0].getParent()
                : null;
        if (currentTransportParent != null) {
            styleTransportSurface(state, currentTransportParent, root, buttons);
        }

        if (parent != null) {
            int[] widthsDp = new int[] {48, 52, 56, 52, 48};
            int totalDp = 0;
            for (int width : widthsDp) totalDp += width;
            totalDp += 30; // 3dp on both sides of each of the five touch targets.
            if (parent.getWidth() >= dp(root, totalDp + 8)) {
                for (int i = 0; i < buttons.length; i++) {
                    ControlState saved = rememberControl(state, buttons[i]);
                    ViewGroup.MarginLayoutParams params =
                        (ViewGroup.MarginLayoutParams) buttons[i].getLayoutParams();

                    params.width = dp(root, widthsDp[i]);
                    params.height = dp(root, widthsDp[i]);
                    params.setMargins(
                        dp(root, 3),
                        saved.originalTopMargin,
                        dp(root, 3),
                        saved.originalBottomMargin
                    );
                    buttons[i].setLayoutParams(params);
                    saved.layoutChanged = true;
                }

                // Switch the existing native chain from spread-inside to spread so
                // the smaller touch targets are distributed evenly across the row.
                ControlState shuffleState = rememberControl(state, buttons[0]);
                if (shuffleState.chainStyleField != null) {
                    try {
                        shuffleState.chainStyleField.setInt(buttons[0].getLayoutParams(), 0);
                    } catch (Exception error) {
                        Log.w(TAG, "Could not adjust native control-chain spacing", error);
                    }
                }
                parent.requestLayout();
            } else {
                Log.i(TAG, "Keeping native control widths on a narrow player layout");
            }
        }

        // Soft circular surfaces make the three primary transport controls easier
        // to scan without adding cards or changing their touch/click behaviour.
        styleTransportButton(state, buttons[1], false);
        styleTransportButton(state, buttons[2], true);
        styleTransportButton(state, buttons[3], false);
    }

    /**
     * A single restrained glass capsule unifies the native transport controls.
     * The controls remain in Samsung's original parent with their own listeners,
     * icons, accessibility and hit regions.
     */
    /**
     * Draw the glass capsule only behind the five measured transport buttons.
     * The merge layout also owns queue/favourite actions and the seek bar, so an
     * inset background is essential: those controls remain outside the capsule.
     */
    private static void styleTransportSurface(
        PlayerState state, ViewGroup parent, View root, View[] buttons
    ) {
        if (state.transportParent != parent) {
            if (state.transportParent != null && state.transportBackgroundCaptured) {
                state.transportParent.setBackground(state.originalTransportBackground);
                state.transportParent.setElevation(state.originalTransportElevation);
            }
            state.transportParent = parent;
            state.originalTransportBackground = parent.getBackground();
            state.originalTransportElevation = parent.getElevation();
            state.transportBackgroundCaptured = true;
        }

        int[] parentPosition = new int[2];
        parent.getLocationInWindow(parentPosition);
        int rowTop = Integer.MAX_VALUE;
        int rowBottom = Integer.MIN_VALUE;
        for (View button : buttons) {
            if (button == null || button.getVisibility() != View.VISIBLE) continue;
            int[] buttonPosition = new int[2];
            button.getLocationInWindow(buttonPosition);
            int top = buttonPosition[1] - parentPosition[1];
            rowTop = Math.min(rowTop, top);
            rowBottom = Math.max(rowBottom, top + button.getHeight());
        }
        if (rowTop == Integer.MAX_VALUE || rowBottom <= rowTop || parent.getHeight() <= 0) return;

        int verticalInset = dp(parent, 5);
        int topInset = Math.max(0, rowTop - verticalInset);
        int bottomInset = Math.max(
            0, parent.getHeight() - rowBottom - verticalInset
        );
        int horizontalInset = dp(parent, 12);

        GradientDrawable capsule = new GradientDrawable();
        capsule.setShape(GradientDrawable.RECTANGLE);
        capsule.setColor(Color.argb(42, 238, 244, 255));
        capsule.setCornerRadius(dp(root, 48));
        capsule.setStroke(dp(root, 1), Color.argb(56, 255, 255, 255));

        InsetDrawable rowOnlyCapsule = new InsetDrawable(
            capsule,
            horizontalInset,
            topInset,
            horizontalInset,
            bottomInset
        );
        parent.setBackground(rowOnlyCapsule);
        parent.setElevation(dp(root, 2));
    }

    private static ControlState rememberControl(PlayerState state, View view) {
        for (ControlState saved : state.controls) {
            if (saved.view.get() == view) return saved;
        }
        ControlState created = new ControlState(view);
        state.controls.add(created);
        return created;
    }

    private static void styleTransportButton(PlayerState state, View button, boolean primary) {
        if (button == null) return;
        ControlState saved = rememberControl(state, button);

        // Previous / next stay visually lightweight. Their native foreground
        // ripple and full touch target remain intact; no large filled circles.
        if (!primary) {
            button.setBackground(saved.originalBackground);
            return;
        }

        // Only the main play button gets a small, quiet glass surface.
        GradientDrawable surface = new GradientDrawable();
        surface.setShape(GradientDrawable.OVAL);
        int fill = Color.argb(
            42,
            Color.red(state.accent),
            Color.green(state.accent),
            Color.blue(state.accent)
        );
        int outline = Color.argb(
            46,
            Color.red(state.accent),
            Color.green(state.accent),
            Color.blue(state.accent)
        );
        surface.setColor(fill);
        surface.setStroke(dp(button, 1), outline);
        button.setBackground(surface);
    }

    private static void refreshArtworkAccent(PlayerState state, ViewGroup root) {
        View pager = root.findViewById(ALBUM_PAGER_ID);
        ImageView artwork = pager == null ? null : findLargestArtwork(pager, new long[] {0L});
        int sampled = artwork == null || artwork.getDrawable() == null
            ? FALLBACK_ACCENT
            : sampleArtworkColor(artwork.getDrawable());

        state.accent = muteAccent(sampled);
    }

    private static ImageView findLargestArtwork(View view, long[] largestArea) {
        ImageView best = null;
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            long area = (long) image.getWidth() * (long) image.getHeight();
            if (image.getVisibility() == View.VISIBLE
                && image.getDrawable() != null
                && image.getWidth() >= dp(image, 32)
                && image.getHeight() >= dp(image, 32)
                && area > largestArea[0]) {
                largestArea[0] = area;
                best = image;
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView candidate = findLargestArtwork(group.getChildAt(i), largestArea);
                if (candidate != null) best = candidate;
            }
        }
        return best;
    }

    private static int sampleArtworkColor(Drawable drawable) {
        Bitmap bitmap = null;
        android.graphics.Rect oldBounds = new android.graphics.Rect(drawable.getBounds());
        try {
            bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, 20, 20);
            drawable.draw(canvas);

            int[] pixels = new int[400];
            bitmap.getPixels(pixels, 0, 20, 0, 0, 20, 20);
            long red = 0L;
            long green = 0L;
            long blue = 0L;
            long count = 0L;
            for (int pixel : pixels) {
                if (Color.alpha(pixel) < 64) continue;
                red += Color.red(pixel);
                green += Color.green(pixel);
                blue += Color.blue(pixel);
                count++;
            }
            if (count == 0L) return FALLBACK_ACCENT;
            return Color.rgb((int) (red / count), (int) (green / count), (int) (blue / count));
        } catch (RuntimeException error) {
            Log.w(TAG, "Artwork tint sampling failed; using neutral accent", error);
            return FALLBACK_ACCENT;
        } finally {
            drawable.setBounds(oldBounds);
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    private static int muteAccent(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.max(0.22f, Math.min(0.52f, hsv[1] * 0.70f));
        hsv[2] = Math.max(0.40f, Math.min(0.68f, hsv[2] * 0.82f));
        return Color.HSVToColor(hsv);
    }

    /** Called at the beginning of Samsung's native Full Player scene teardown. */
    public static void detach(Object controller, ViewGroup root) {
        if (controller == null || root == null) return;
        MAIN.post(() -> {
            PlayerState state = STATES.get(root);
            if (state != null && state.controller.get() == controller) clearState(state);
        });
    }

    /** Final cleanup fallback when Samsung disposes the Full Player controller. */
    public static void release(Object controller) {
        if (controller == null) return;
        MAIN.post(() -> {
            ArrayList<PlayerState> matches = new ArrayList<>();
            for (Map.Entry<ViewGroup, PlayerState> entry : STATES.entrySet()) {
                PlayerState state = entry.getValue();
                if (state != null && state.controller.get() == controller) matches.add(state);
            }
            for (PlayerState state : matches) clearState(state);
        });
    }

    private static void clearState(PlayerState state) {
        if (state == null || !state.active) return;
        state.active = false;
        for (Runnable pending : new ArrayList<>(state.pending)) MAIN.removeCallbacks(pending);
        state.pending.clear();

        TextView title = state.title.get();
        if (title != null && state.titleTypefaceCaptured) {
            title.setTypeface(state.originalTitleTypeface);
        }

        for (ControlState saved : state.controls) {
            View button = saved.view.get();
            if (button == null) continue;
            button.setBackground(saved.originalBackground);

            ViewGroup.LayoutParams rawParams = button.getLayoutParams();
            if (saved.layoutChanged
                && rawParams instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) rawParams;
                params.width = saved.originalWidth;
                params.height = saved.originalHeight;
                if (saved.hasMargins) {
                    params.setMargins(
                        saved.originalLeftMargin,
                        saved.originalTopMargin,
                        saved.originalRightMargin,
                        saved.originalBottomMargin
                    );
                }
                button.setLayoutParams(params);
            }

            if (saved.chainStyleField != null && saved.hasChainStyle) {
                try {
                    saved.chainStyleField.setInt(button.getLayoutParams(), saved.originalChainStyle);
                } catch (Exception ignored) {
                }
            }
        }

        if (state.transportParent != null && state.transportBackgroundCaptured) {
            state.transportParent.setBackground(state.originalTransportBackground);
            state.transportParent.setElevation(state.originalTransportElevation);
        }

        ViewGroup root = state.root.get();
        if (root != null) STATES.remove(root);
        if (activeState == state) activeState = null;
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
