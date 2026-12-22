package app.template.extension;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

/**
 * An independent Full Player surface for Samsung Music 16.2.46.0.
 *
 * The Samsung player controller, playback engine, media session, queue, native
 * button listeners, and native SeekBar are deliberately retained. This class
 * only places a new visual surface above the native content and forwards user
 * actions to the existing native views. Every hidden view's alpha is restored
 * on scene teardown.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class CustomFullPlayerExtension {
    private static final String TAG = "CustomFullPlayer";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long REFRESH_INTERVAL_MS = 220L;

    // IDs verified against Samsung Music 16.2.46.0 binary layouts.
    private static final int ALBUM_PAGER_ID = 0x7f0b02b3;
    private static final int ALBUM_TRANSITION_ID = 0x7f0b007e;
    private static final int TITLE_ID = 0x7f0b062d;
    private static final int ARTIST_ID = 0x7f0b00ad;
    private static final int SEEK_BAR_ID = 0x7f0b04f2;
    private static final int LIST_ID = 0x7f0b032a;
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
    private static final WeakHashMap<ViewGroup, PlayerState> STATES = new WeakHashMap<>();
    private static PlayerState activeState;

    private CustomFullPlayerExtension() {
    }

    private static final class HiddenView {
        final WeakReference<View> view;
        final float alpha;
        final int accessibilityImportance;

        HiddenView(View target) {
            view = new WeakReference<>(target);
            alpha = target.getAlpha();
            accessibilityImportance = target.getImportantForAccessibility();
        }
    }

    private static final class ButtonBinding {
        final WeakReference<View> nativeView;
        final FrameLayout slot;
        final ImageView icon;
        final boolean prominent;
        Drawable lastNativeDrawable;

        ButtonBinding(View nativeView, FrameLayout slot, ImageView icon, boolean prominent) {
            this.nativeView = new WeakReference<>(nativeView);
            this.slot = slot;
            this.icon = icon;
            this.prominent = prominent;
        }
    }

    private static final class TimeLabel {
        final WeakReference<TextView> nativeView;
        final float x;
        final float y;

        TimeLabel(TextView view, float x, float y) {
            nativeView = new WeakReference<>(view);
            this.x = x;
            this.y = y;
        }
    }

    private static final class PlayerState {
        final WeakReference<Object> controller;
        final WeakReference<ViewGroup> root;
        final ArrayList<HiddenView> hiddenViews = new ArrayList<>();
        final ArrayList<ButtonBinding> actionButtons = new ArrayList<>();
        final ArrayList<ButtonBinding> transportButtons = new ArrayList<>();
        final ArrayList<TimeLabel> timeLabels = new ArrayList<>();
        final ArrayList<Runnable> pending = new ArrayList<>();

        ViewGroup host;
        FrameLayout overlay;
        FrameLayout artworkCard;
        ImageView artworkImage;
        TextView title;
        TextView artist;
        FrameLayout lyricsCard;
        TextView lyricsText;
        LinearLayout actionRow;
        LinearLayout seekColumn;
        TextView elapsedText;
        TextView durationText;
        SeekBar seekBar;
        FrameLayout transportCapsule;
        SeekBar nativeSeekBar;
        ImageView nativeArtwork;
        TextView nativeTitle;
        TextView nativeArtist;
        View nativeList;
        View nativeFavorite;
        View nativeAddPlaylist;
        View nativeShuffle;
        View nativePrevious;
        View nativePlayPause;
        View nativeNext;
        View nativeRepeat;
        Bitmap lastArtworkBitmap;
        Drawable lastArtworkDrawable;
        View.OnLayoutChangeListener layoutListener;
        ViewTreeObserver.OnGlobalLayoutListener globalLayoutListener;
        ViewTreeObserver registeredTreeObserver;
        Runnable ticker;
        boolean active = true;
        boolean layoutReady;
        boolean refreshing;
        int lastProgressMax = -1;

        PlayerState(Object controller, ViewGroup root, ViewGroup host) {
            this.controller = new WeakReference<>(controller);
            this.root = new WeakReference<>(root);
            this.host = host;
        }
    }

    /** Called at the beginning of Samsung's Full Player scene setup. */
    public static void attachAfter(Object controller, ViewGroup root) {
        if (controller == null || root == null) return;
        MAIN.postDelayed(() -> attach(controller, root, 0), 180L);
    }

    private static void attach(Object controller, ViewGroup root, int attempt) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> attach(controller, root, attempt));
            return;
        }
        if (controller == null || root == null) return;

        PlayerState existing = STATES.get(root);
        if (existing != null && existing.controller.get() != controller) {
            clearState(existing);
            existing = null;
        }
        if (activeState != null && activeState != existing) {
            if (activeState.root.get() != root) clearState(activeState);
        }

        if (!root.isAttachedToWindow() || root.getWidth() <= 0 || root.getHeight() <= 0) {
            retryAttach(controller, root, attempt, "Full Player root is not measured");
            return;
        }

        ViewGroup host = findOverlayHost(root);
        if (host == null || host.getWidth() <= 0 || host.getHeight() <= 0) {
            retryAttach(controller, root, attempt, "No measured FrameLayout overlay host");
            return;
        }

        View albumPager = root.findViewById(ALBUM_PAGER_ID);
        View title = root.findViewById(TITLE_ID);
        View artist = root.findViewById(ARTIST_ID);
        View seek = root.findViewById(SEEK_BAR_ID);
        View play = root.findViewById(PLAY_PAUSE_ID);
        View previous = root.findViewById(PREVIOUS_ID);
        View next = root.findViewById(NEXT_ID);

        if (albumPager == null || !(title instanceof TextView)
            || !(artist instanceof TextView) || !(seek instanceof SeekBar)
            || play == null || previous == null || next == null) {
            retryAttach(controller, root, attempt, "Required native player anchors are not ready");
            return;
        }

        PlayerState state = existing;
        if (state == null) {
            state = new PlayerState(controller, root, host);
            STATES.put(root, state);
        } else if (state.host != host) {
            removeOverlay(state);
            state.host = host;
        }
        activeState = state;

        state.nativeArtwork = findLargestArtwork(albumPager, new long[] {0L});
        if (state.nativeArtwork == null) {
            state.nativeArtwork = findLargestArtwork(root, new long[] {0L});
        }
        state.nativeTitle = (TextView) title;
        state.nativeArtist = (TextView) artist;
        state.nativeSeekBar = (SeekBar) seek;
        state.nativeList = root.findViewById(LIST_ID);
        state.nativeFavorite = root.findViewById(FAVORITE_ID);
        state.nativeAddPlaylist = root.findViewById(ADD_PLAYLIST_ID);
        state.nativeShuffle = root.findViewById(SHUFFLE_ID);
        state.nativePrevious = previous;
        state.nativePlayPause = play;
        state.nativeNext = next;
        state.nativeRepeat = root.findViewById(REPEAT_ID);

        if (state.overlay == null || state.overlay.getParent() != host) {
            createSurface(state, root, host);
        }
        captureAndHideNativeContent(state, root);
        registerLayoutListeners(state, root);
        InlineLyricsExtension.setExternalLyricsTarget(root, state.lyricsText);
        refresh(state, true);
        layoutSurface(state);
        startTicker(state);

        Log.i(TAG, "Custom Full Player attached; native controller and media session retained");
    }

    private static void retryAttach(
        Object controller, ViewGroup root, int attempt, String reason
    ) {
        if (attempt >= 10) {
            Log.w(TAG, "Custom Full Player not attached: " + reason);
            return;
        }
        final int next = attempt + 1;
        MAIN.postDelayed(() -> {
            if (root.isAttachedToWindow()) attach(controller, root, next);
        }, 140L);
    }

    private static void createSurface(
        PlayerState state, ViewGroup root, ViewGroup host
    ) {
        removeOverlay(state);

        FrameLayout overlay = new FrameLayout(root.getContext());
        overlay.setClipChildren(false);
        overlay.setClipToPadding(false);
        overlay.setClickable(false);
        overlay.setFocusable(false);
        state.overlay = overlay;

        state.artworkCard = new FrameLayout(root.getContext());
        state.artworkCard.setClipToOutline(true);
        state.artworkCard.setOutlineProvider(roundOutline(dp(root, 28)));
        state.artworkCard.setClickable(true); // Do not leak taps to Samsung's hidden album pager.
        state.artworkCard.setBackground(new GlassBackdropDrawable(
            state.artworkCard, host, overlay, Color.rgb(115, 139, 151),
            22, 38, dp(root, 28)
        ));
        state.artworkImage = new ImageView(root.getContext());
        state.artworkImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        state.artworkImage.setAdjustViewBounds(true);
        state.artworkImage.setClipToOutline(true);
        state.artworkImage.setOutlineProvider(roundOutline(dp(root, 14)));
        FrameLayout.LayoutParams artImageParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        );
        artImageParams.leftMargin = dp(root, 12);
        artImageParams.rightMargin = dp(root, 12);
        artImageParams.topMargin = dp(root, 12);
        artImageParams.bottomMargin = dp(root, 12);
        state.artworkCard.addView(state.artworkImage, artImageParams);
        overlay.addView(state.artworkCard);

        state.title = new TextView(root.getContext());
        state.title.setGravity(Gravity.CENTER);
        state.title.setTextColor(Color.WHITE);
        state.title.setTextSize(20.0f);
        state.title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        state.title.setMaxLines(1);
        state.title.setEllipsize(TextUtils.TruncateAt.END);
        overlay.addView(state.title);

        state.artist = new TextView(root.getContext());
        state.artist.setGravity(Gravity.CENTER);
        state.artist.setTextColor(Color.argb(214, 235, 241, 247));
        state.artist.setTextSize(14.0f);
        state.artist.setMaxLines(1);
        state.artist.setEllipsize(TextUtils.TruncateAt.END);
        overlay.addView(state.artist);

        state.lyricsCard = new FrameLayout(root.getContext());
        state.lyricsCard.setClipToOutline(true);
        state.lyricsCard.setOutlineProvider(roundOutline(dp(root, 38)));
        state.lyricsCard.setBackground(new GlassBackdropDrawable(
            state.lyricsCard, host, overlay, Color.rgb(28, 111, 130),
            20, 34, dp(root, 38)
        ));
        state.lyricsText = new TextView(root.getContext());
        state.lyricsText.setGravity(Gravity.CENTER);
        state.lyricsText.setTextColor(Color.WHITE);
        state.lyricsText.setTextSize(13.0f);
        state.lyricsText.setLineSpacing(dp(root, 2), 1.0f);
        state.lyricsText.setMaxLines(4);
        state.lyricsText.setPadding(dp(root, 18), dp(root, 8), dp(root, 18), dp(root, 8));
        state.lyricsText.setClickable(true);
        state.lyricsText.setOnClickListener(v ->
            InlineLyricsExtension.openFullLyricsFromCustomPlayer()
        );
        state.lyricsCard.addView(state.lyricsText, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        overlay.addView(state.lyricsCard);

        state.actionRow = new LinearLayout(root.getContext());
        state.actionRow.setOrientation(LinearLayout.HORIZONTAL);
        state.actionRow.setGravity(Gravity.CENTER);
        addProxyButton(state, state.actionRow, state.nativeList, false, 44);
        addProxyButton(state, state.actionRow, state.nativeFavorite, false, 44);
        addProxyButton(state, state.actionRow, state.nativeAddPlaylist, false, 44);
        overlay.addView(state.actionRow);

        state.seekColumn = new LinearLayout(root.getContext());
        state.seekColumn.setOrientation(LinearLayout.VERTICAL);
        state.seekColumn.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout timeRow = new LinearLayout(root.getContext());
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        state.elapsedText = createTimeText(root, Gravity.START);
        state.durationText = createTimeText(root, Gravity.END);
        timeRow.addView(state.elapsedText, new LinearLayout.LayoutParams(
            0, dp(root, 18), 1.0f
        ));
        timeRow.addView(state.durationText, new LinearLayout.LayoutParams(
            0, dp(root, 18), 1.0f
        ));
        state.seekColumn.addView(timeRow, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(root, 18)
        ));

        state.seekBar = new SeekBar(root.getContext());
        state.seekBar.setMax(Math.max(1, state.nativeSeekBar.getMax()));
        state.seekBar.setProgressDrawable(createRoundedProgress(root));
        state.seekBar.setThumb(createCircularThumb(root));
        state.seekBar.setThumbTintList(null);
        state.seekBar.setPadding(dp(root, 8), 0, dp(root, 8), 0);
        state.seekBar.setSplitTrack(false);
        state.seekBar.setFocusable(true);
        state.seekBar.setClickable(true);
        state.seekBar.setOnTouchListener((view, event) ->
            relaySeekTouch(state, view, event)
        );
        state.seekColumn.addView(state.seekBar, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(root, 30)
        ));
        overlay.addView(state.seekColumn);

        state.transportCapsule = new FrameLayout(root.getContext());
        state.transportCapsule.setClipToOutline(true);
        state.transportCapsule.setOutlineProvider(roundOutline(dp(root, 48)));
        state.transportCapsule.setBackground(new GlassBackdropDrawable(
            state.transportCapsule, host, overlay, Color.rgb(193, 212, 224),
            20, 25, dp(root, 48)
        ));
        LinearLayout transportRow = new LinearLayout(root.getContext());
        transportRow.setOrientation(LinearLayout.HORIZONTAL);
        transportRow.setGravity(Gravity.CENTER);
        transportRow.setPadding(dp(root, 8), dp(root, 4), dp(root, 8), dp(root, 4));
        addProxyButton(state, transportRow, state.nativeShuffle, false, 44);
        addProxyButton(state, transportRow, state.nativePrevious, false, 48);
        addProxyButton(state, transportRow, state.nativePlayPause, true, 66);
        addProxyButton(state, transportRow, state.nativeNext, false, 48);
        addProxyButton(state, transportRow, state.nativeRepeat, false, 44);
        state.transportCapsule.addView(transportRow, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        ));
        overlay.addView(state.transportCapsule);

        host.addView(overlay, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
        overlay.bringToFront();
        state.overlay = overlay;
        state.layoutReady = true;

        overlay.addOnLayoutChangeListener((v, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> layoutSurface(state));
    }

    private static void addProxyButton(
        PlayerState state, LinearLayout row, View nativeView,
        boolean prominent, int requestedSizeDp
    ) {
        Context context = row.getContext();
        int size = dp(context, requestedSizeDp);
        FrameLayout slot = new FrameLayout(context);
        slot.setClipChildren(false);
        slot.setClickable(nativeView != null);
        slot.setFocusable(nativeView != null);

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        int rippleColor = prominent
            ? Color.argb(50, 20, 32, 48)
            : Color.argb(48, 255, 255, 255);
        slot.setBackground(new RippleDrawable(
            ColorStateList.valueOf(rippleColor), null, mask
        ));

        ImageView icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSize = prominent ? dp(context, 27) : dp(context, 23);
        FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(
            iconSize, iconSize, Gravity.CENTER
        );
        slot.addView(icon, iconParams);
        if (prominent) {
            GradientDrawable playCircle = new GradientDrawable();
            playCircle.setShape(GradientDrawable.OVAL);
            playCircle.setColor(Color.argb(246, 245, 248, 252));
            playCircle.setStroke(dp(context, 1), Color.argb(180, 255, 255, 255));
            slot.setBackground(playCircle);
            slot.setElevation(dp(context, 5));
        }

        if (nativeView != null) {
            slot.setOnClickListener(v -> {
                View target = nativeView;
                if (target.isEnabled()) target.performClick();
                ButtonBinding binding = findBinding(state, target);
                if (binding != null) {
                    binding.lastNativeDrawable = null;
                    updateButtonIcon(binding, context, true);
                }
                scheduleRefresh(state, 110L);
            });
        }

        LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(
            size, size
        );
        slotParams.weight = 1.0f;
        row.addView(slot, slotParams);

        ButtonBinding binding = new ButtonBinding(nativeView, slot, icon, prominent);
        if (row == state.actionRow) {
            state.actionButtons.add(binding);
        } else {
            state.transportButtons.add(binding);
        }
        updateButtonIcon(binding, context, true);
    }

    private static ButtonBinding findBinding(PlayerState state, View nativeView) {
        for (ButtonBinding binding : state.actionButtons) {
            if (binding.nativeView.get() == nativeView) return binding;
        }
        for (ButtonBinding binding : state.transportButtons) {
            if (binding.nativeView.get() == nativeView) return binding;
        }
        return null;
    }

    private static void updateButtonIcon(
        ButtonBinding binding, Context context, boolean force
    ) {
        View nativeView = binding.nativeView.get();
        if (nativeView == null || binding.icon == null) return;
        ImageView source = findIconImage(nativeView, new long[] {0L});
        Drawable sourceDrawable = source == null ? null : source.getDrawable();

        if (!force && sourceDrawable == binding.lastNativeDrawable
            && binding.icon.getDrawable() != null) return;

        Drawable replacement = sourceDrawable == null
            ? null : copyDrawable(sourceDrawable, context);
        if (replacement != null) {
            binding.icon.setImageDrawable(replacement);
        } else {
            binding.icon.setImageDrawable(createFallbackIcon(context, fallbackGlyph(nativeView)));
        }
        if (binding.prominent) {
            binding.icon.setColorFilter(Color.rgb(38, 51, 65));
        } else {
            binding.icon.clearColorFilter();
        }
        binding.lastNativeDrawable = sourceDrawable;
    }

    private static char fallbackGlyph(View nativeView) {
        if (nativeView == null) return '•';
        if (nativeView.getId() == PLAY_PAUSE_ID) return nativeView.isSelected() ? '▶' : 'Ⅱ';
        if (nativeView.getId() == PREVIOUS_ID) return '◀';
        if (nativeView.getId() == NEXT_ID) return '▶';
        if (nativeView.getId() == SHUFFLE_ID) return '⤨';
        if (nativeView.getId() == REPEAT_ID) return '↻';
        if (nativeView.getId() == FAVORITE_ID) return '♡';
        if (nativeView.getId() == ADD_PLAYLIST_ID) return '+';
        return '♫';
    }

    private static Drawable createFallbackIcon(Context context, char glyph) {
        int size = dp(context, 48);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        android.graphics.Paint paint = new android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG
        );
        paint.setColor(Color.WHITE);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(dp(context, 30));
        canvas.drawText(String.valueOf(glyph), size * 0.5f,
            size * 0.68f, paint);
        return new BitmapDrawable(context.getResources(), bitmap);
    }

    private static Drawable copyDrawable(Drawable source, Context context) {
        Drawable.ConstantState constantState = source.getConstantState();
        if (constantState != null) {
            Drawable copy = constantState.newDrawable(context.getResources()).mutate();
            copy.setState(source.getState());
            copy.setLevel(source.getLevel());
            return copy;
        }

        int width = Math.max(dp(context, 24), source.getIntrinsicWidth());
        int height = Math.max(dp(context, 24), source.getIntrinsicHeight());
        width = Math.min(width, dp(context, 96));
        height = Math.min(height, dp(context, 96));
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Rect previousBounds = new Rect(source.getBounds());
        try {
            source.setBounds(0, 0, width, height);
            source.draw(canvas);
        } finally {
            source.setBounds(previousBounds);
        }
        return new BitmapDrawable(context.getResources(), bitmap);
    }

    private static ImageView findIconImage(View view, long[] largestArea) {
        ImageView best = null;
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            Drawable drawable = image.getDrawable();
            long area = (long) Math.max(1, image.getWidth())
                * (long) Math.max(1, image.getHeight());
            if (drawable != null && area >= largestArea[0]) {
                largestArea[0] = area;
                best = image;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView candidate = findIconImage(group.getChildAt(i), largestArea);
                if (candidate != null) best = candidate;
            }
        }
        return best;
    }

    private static void captureAndHideNativeContent(PlayerState state, ViewGroup root) {
        hideNative(state, root.findViewById(ALBUM_PAGER_ID));
        hideNative(state, root.findViewById(ALBUM_TRANSITION_ID));
        hideNative(state, root.findViewById(TITLE_ID));
        hideNative(state, root.findViewById(ARTIST_ID));
        hideNative(state, root.findViewById(SEEK_BAR_ID));
        hideNative(state, root.findViewById(LIST_ID));
        hideNative(state, root.findViewById(FAVORITE_ID));
        hideNative(state, root.findViewById(ADD_PLAYLIST_ID));
        hideNative(state, root.findViewById(SHUFFLE_ID));
        hideNative(state, root.findViewById(PREVIOUS_ID));
        hideNative(state, root.findViewById(PLAY_PAUSE_ID));
        hideNative(state, root.findViewById(NEXT_ID));
        hideNative(state, root.findViewById(REPEAT_ID));

        state.timeLabels.clear();
        findTimeLabels(root, state.nativeSeekBar, state.timeLabels);
        for (TimeLabel label : state.timeLabels) {
            hideNative(state, label.nativeView.get());
        }
    }

    private static void hideNative(PlayerState state, View view) {
        if (view == null) return;
        for (HiddenView hidden : state.hiddenViews) {
            if (hidden.view.get() == view) return;
        }
        state.hiddenViews.add(new HiddenView(view));
        view.setAlpha(0.0f);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private static void restoreNative(PlayerState state) {
        for (HiddenView hidden : state.hiddenViews) {
            View view = hidden.view.get();
            if (view != null) {
                view.setAlpha(hidden.alpha);
                view.setImportantForAccessibility(hidden.accessibilityImportance);
            }
        }
        state.hiddenViews.clear();
    }

    private static void findTimeLabels(
        View view, SeekBar nativeSeekBar, ArrayList<TimeLabel> result
    ) {
        if (view == null || nativeSeekBar == null) return;
        int[] seekLocation = new int[2];
        nativeSeekBar.getLocationInWindow(seekLocation);
        float seekCenterY = seekLocation[1] + nativeSeekBar.getHeight() * 0.5f;
        if (view instanceof TextView && view != nativeSeekBar) {
            TextView text = (TextView) view;
            CharSequence value = text.getText();
            if (value != null && TIME_LABEL.matcher(value.toString()).matches()) {
                int[] location = new int[2];
                text.getLocationInWindow(location);
                float centerY = location[1] + text.getHeight() * 0.5f;
                if (Math.abs(centerY - seekCenterY) <= dp(view, 74)) {
                    result.add(new TimeLabel(text, location[0], centerY));
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                findTimeLabels(group.getChildAt(i), nativeSeekBar, result);
            }
        }
        if (view == nativeSeekBar) return;
    }

    private static void registerLayoutListeners(PlayerState state, ViewGroup root) {
        if (state.layoutListener == null) {
            state.layoutListener = (view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
                if (state.active) layoutSurface(state);
            };
            root.addOnLayoutChangeListener(state.layoutListener);
        }
        if (state.globalLayoutListener == null) {
            state.globalLayoutListener = () -> {
                if (state.active) layoutSurface(state);
            };
        }
        ViewTreeObserver observer = root.getViewTreeObserver();
        if (observer.isAlive() && state.registeredTreeObserver != observer) {
            if (state.registeredTreeObserver != null
                && state.registeredTreeObserver.isAlive()) {
                state.registeredTreeObserver.removeOnGlobalLayoutListener(
                    state.globalLayoutListener
                );
            }
            observer.addOnGlobalLayoutListener(state.globalLayoutListener);
            state.registeredTreeObserver = observer;
        }
    }

    private static void layoutSurface(PlayerState state) {
        if (state == null || !state.active || state.overlay == null) return;
        FrameLayout overlay = state.overlay;
        int width = overlay.getWidth();
        int height = overlay.getHeight();
        if (width <= 0 || height <= 0) return;

        Context context = overlay.getContext();
        int artTop = Math.round(height * 0.15f);
        int artSize = Math.min(Math.round(width * 0.62f), Math.round(height * 0.285f));
        int titleHeight = dp(context, 28);
        int artistHeight = dp(context, 24);
        int lyricHeight = dp(context, 82);
        int actionHeight = dp(context, 46);
        int transportHeight = dp(context, 78);
        int transportTop = height - dp(context, 96);
        int seekTop = transportTop - dp(context, 60);

        int titleTop;
        int artistTop;
        int lyricTop;
        int actionTop;
        for (int pass = 0; pass < 3; pass++) {
            titleTop = artTop + artSize + dp(context, 8);
            artistTop = titleTop + titleHeight;
            lyricTop = artistTop + artistHeight + dp(context, 8);
            actionTop = lyricTop + lyricHeight + dp(context, 12);
            int overflow = actionTop + actionHeight + dp(context, 8) - seekTop;
            if (overflow <= 0) break;
            artSize = Math.max(dp(context, 128), artSize - overflow - dp(context, 2));
            artTop = Math.max(dp(context, 72), artTop - dp(context, 4));
        }

        titleTop = artTop + artSize + dp(context, 8);
        artistTop = titleTop + titleHeight;
        lyricTop = artistTop + artistHeight + dp(context, 8);
        actionTop = lyricTop + lyricHeight + dp(context, 12);

        FrameLayout.LayoutParams artParams = new FrameLayout.LayoutParams(
            artSize, artSize, Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        artParams.topMargin = artTop;
        state.artworkCard.setLayoutParams(artParams);

        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
            width - dp(context, 40), titleHeight,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        titleParams.topMargin = titleTop;
        state.title.setLayoutParams(titleParams);

        FrameLayout.LayoutParams artistParams = new FrameLayout.LayoutParams(
            width - dp(context, 40), artistHeight,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        artistParams.topMargin = artistTop;
        state.artist.setLayoutParams(artistParams);

        FrameLayout.LayoutParams lyricParams = new FrameLayout.LayoutParams(
            width - dp(context, 56), lyricHeight,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        lyricParams.topMargin = lyricTop;
        state.lyricsCard.setLayoutParams(lyricParams);

        FrameLayout.LayoutParams actionParams = new FrameLayout.LayoutParams(
            width - dp(context, 76), actionHeight,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        actionParams.topMargin = actionTop;
        state.actionRow.setLayoutParams(actionParams);

        FrameLayout.LayoutParams seekParams = new FrameLayout.LayoutParams(
            width - dp(context, 56), dp(context, 48),
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        seekParams.topMargin = seekTop;
        state.seekColumn.setLayoutParams(seekParams);

        FrameLayout.LayoutParams transportParams = new FrameLayout.LayoutParams(
            width - dp(context, 58), transportHeight,
            Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        transportParams.topMargin = transportTop;
        state.transportCapsule.setLayoutParams(transportParams);
    }

    private static void refresh(PlayerState state, boolean forceArtwork) {
        if (state == null || !state.active || state.refreshing) return;
        state.refreshing = true;
        try {
            ViewGroup root = state.root.get();
            if (root == null) return;

            CharSequence title = state.nativeTitle == null ? null : state.nativeTitle.getText();
            CharSequence artist = state.nativeArtist == null ? null : state.nativeArtist.getText();
            state.title.setText(TextUtils.isEmpty(title) ? "Unknown track" : title);
            state.artist.setText(TextUtils.isEmpty(artist) ? "Unknown artist" : artist);

            ImageView artwork = findLargestArtwork(
                root.findViewById(ALBUM_PAGER_ID), new long[] {0L}
            );
            if (artwork == null) artwork = findLargestArtwork(root, new long[] {0L});
            Drawable drawable = artwork == null ? null : artwork.getDrawable();
            if (artwork != null && drawable != null
                && (forceArtwork || state.lastArtworkDrawable != drawable
                    || state.artworkImage.getDrawable() == null)) {
                Bitmap bitmap = snapshotArtwork(artwork);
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

            updateButtonBindings(state, forceArtwork);
            updateSeekAndTime(state);
        } catch (RuntimeException error) {
            Log.w(TAG, "Could not refresh Custom Full Player surface", error);
        } finally {
            state.refreshing = false;
        }
    }

    private static void updateButtonBindings(PlayerState state, boolean force) {
        Context context = state.overlay.getContext();
        for (ButtonBinding binding : state.actionButtons) {
            updateButtonIcon(binding, context, force);
        }
        for (ButtonBinding binding : state.transportButtons) {
            updateButtonIcon(binding, context, force);
        }
    }

    private static Bitmap snapshotArtwork(ImageView source) {
        int sourceWidth = source.getWidth();
        int sourceHeight = source.getHeight();
        if (sourceWidth <= 0 || sourceHeight <= 0) return null;
        float scale = Math.min(1.0f, 640.0f / Math.max(sourceWidth, sourceHeight));
        int width = Math.max(1, Math.round(sourceWidth * scale));
        int height = Math.max(1, Math.round(sourceHeight * scale));
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            source.draw(canvas);
            return bitmap;
        } catch (RuntimeException error) {
            Log.w(TAG, "Album-art snapshot failed", error);
            return null;
        }
    }

    private static void updateSeekAndTime(PlayerState state) {
        SeekBar nativeSeek = state.nativeSeekBar;
        if (nativeSeek == null || state.seekBar == null) return;
        int max = Math.max(1, nativeSeek.getMax());
        if (state.seekBar.getMax() != max) state.seekBar.setMax(max);
        int progress = Math.max(0, Math.min(max, nativeSeek.getProgress()));
        if (state.seekBar.getProgress() != progress) {
            state.seekBar.setProgress(progress);
        }

        if (state.timeLabels.size() >= 2) {
            ArrayList<TimeLabel> ordered = new ArrayList<>(state.timeLabels);
            Collections.sort(ordered, Comparator.comparingDouble(label -> label.x));
            TextView left = ordered.get(0).nativeView.get();
            TextView right = ordered.get(ordered.size() - 1).nativeView.get();
            if (left != null && state.elapsedText != null) {
                state.elapsedText.setText(left.getText());
            }
            if (right != null && state.durationText != null) {
                state.durationText.setText(right.getText());
            }
        } else {
            state.elapsedText.setText("0:00");
            state.durationText.setText("--:--");
        }
    }

    private static boolean relaySeekTouch(PlayerState state, View customView, MotionEvent event) {
        SeekBar nativeSeek = state.nativeSeekBar;
        if (nativeSeek == null || nativeSeek.getWidth() <= 0 || customView.getWidth() <= 0) {
            return true;
        }
        float fraction = event.getX() / Math.max(1.0f, customView.getWidth());
        fraction = Math.max(0.0f, Math.min(1.0f, fraction));
        float mappedX = fraction * nativeSeek.getWidth();
        float mappedY = nativeSeek.getHeight() * 0.5f;

        MotionEvent forwarded = MotionEvent.obtain(event);
        forwarded.setLocation(mappedX, mappedY);
        try {
            nativeSeek.dispatchTouchEvent(forwarded);
        } catch (RuntimeException error) {
            Log.w(TAG, "Native SeekBar rejected forwarded touch event", error);
        } finally {
            forwarded.recycle();
        }
        updateSeekAndTime(state);
        return true;
    }

    private static void startTicker(PlayerState state) {
        if (state.ticker != null) MAIN.removeCallbacks(state.ticker);
        state.ticker = new Runnable() {
            @Override
            public void run() {
                if (!state.active || activeState != state) return;
                refresh(state, false);
                MAIN.postDelayed(this, REFRESH_INTERVAL_MS);
            }
        };
        MAIN.post(state.ticker);
    }

    private static void scheduleRefresh(PlayerState state, long delayMs) {
        Runnable task = new Runnable() {
            @Override
            public void run() {
                state.pending.remove(this);
                if (state.active && activeState == state) refresh(state, true);
            }
        };
        state.pending.add(task);
        MAIN.postDelayed(task, delayMs);
    }

    public static void onTrackChanged(Object controller) {
        MAIN.post(() -> {
            PlayerState state = activeState;
            if (state == null || !state.active || state.controller.get() != controller) return;
            state.lastArtworkDrawable = null;
            scheduleRefresh(state, 180L);
            scheduleRefresh(state, 520L);
            scheduleRefresh(state, 980L);
        });
    }

    public static void onPlaybackStateChanged(Object controller, Object playbackState) {
        MAIN.post(() -> {
            PlayerState state = activeState;
            if (state == null || !state.active || state.controller.get() != controller) return;
            refresh(state, false);
        });
    }

    private static void removeOverlay(PlayerState state) {
        if (state == null || state.overlay == null) return;
        ViewGroup parent = state.overlay.getParent() instanceof ViewGroup
            ? (ViewGroup) state.overlay.getParent() : null;
        if (parent != null) {
            try {
                parent.removeView(state.overlay);
            } catch (RuntimeException ignored) {
                // Best-effort removal; native scene teardown must continue.
            }
        }
        state.overlay = null;
    }

    /** Called at Samsung's scene-detach entry, before native views are removed. */
    public static void detach(Object controller, ViewGroup root) {
        if (controller == null || root == null) return;
        MAIN.post(() -> {
            PlayerState state = STATES.get(root);
            if (state != null && state.controller.get() == controller) clearState(state);
        });
    }

    public static void release(Object controller) {
        if (controller == null) return;
        MAIN.post(() -> {
            ArrayList<PlayerState> matches = new ArrayList<>();
            for (Map.Entry<ViewGroup, PlayerState> entry : STATES.entrySet()) {
                PlayerState state = entry.getValue();
                if (state != null && state.controller.get() == controller) {
                    matches.add(state);
                }
            }
            for (PlayerState state : matches) clearState(state);
        });
    }

    private static void clearState(PlayerState state) {
        if (state == null || !state.active) return;
        state.active = false;
        for (Runnable pending : new ArrayList<>(state.pending)) {
            MAIN.removeCallbacks(pending);
        }
        state.pending.clear();
        if (state.ticker != null) MAIN.removeCallbacks(state.ticker);

        ViewGroup root = state.root.get();
        if (root != null) {
            InlineLyricsExtension.clearExternalLyricsTarget(root);
            if (state.layoutListener != null) {
                root.removeOnLayoutChangeListener(state.layoutListener);
            }
            if (state.globalLayoutListener != null
                && state.registeredTreeObserver != null
                && state.registeredTreeObserver.isAlive()) {
                state.registeredTreeObserver.removeOnGlobalLayoutListener(
                    state.globalLayoutListener
                );
            }
        }
        state.registeredTreeObserver = null;

        restoreNative(state);
        removeOverlay(state);

        if (state.lastArtworkBitmap != null && !state.lastArtworkBitmap.isRecycled()) {
            state.lastArtworkBitmap.recycle();
            state.lastArtworkBitmap = null;
        }
        if (root != null) STATES.remove(root);
        if (activeState == state) activeState = null;
        Log.i(TAG, "Custom Full Player detached; native Full Player appearance restored");
    }

    private static ImageView findLargestArtwork(View view, long[] largestArea) {
        if (view == null) return null;
        ImageView best = null;
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            long area = (long) image.getWidth() * (long) image.getHeight();
            if (image.getVisibility() == View.VISIBLE && image.getDrawable() != null
                && image.getWidth() > 0 && image.getHeight() > 0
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

    private static ViewGroup findOverlayHost(ViewGroup root) {
        if (root instanceof FrameLayout) return root;
        if (root.getWidth() <= 0 || root.getHeight() <= 0) return null;
        ViewGroup[] best = new ViewGroup[] {null};
        long[] bestArea = new long[] {0L};
        findOverlayHost(root, root, best, bestArea);
        return best[0];
    }

    private static void findOverlayHost(
        View view, ViewGroup root, ViewGroup[] best, long[] bestArea
    ) {
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        if (group instanceof FrameLayout) {
            long area = (long) group.getWidth() * (long) group.getHeight();
            long rootArea = (long) root.getWidth() * (long) root.getHeight();
            if (area >= rootArea * 0.78d && area > bestArea[0]) {
                best[0] = group;
                bestArea[0] = area;
            }
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            findOverlayHost(group.getChildAt(i), root, best, bestArea);
        }
    }

    private static TextView createTimeText(Context context, int gravity) {
        TextView text = new TextView(context);
        text.setGravity(gravity | Gravity.CENTER_VERTICAL);
        text.setTextColor(Color.argb(214, 236, 241, 247));
        text.setTextSize(11.0f);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    private static Drawable createRoundedProgress(Context context) {
        int height = Math.max(1, dp(context, 4));
        float radius = height * 0.5f;

        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setColor(Color.argb(72, 255, 255, 255));
        track.setCornerRadius(radius);

        GradientDrawable secondary = new GradientDrawable();
        secondary.setShape(GradientDrawable.RECTANGLE);
        secondary.setColor(Color.argb(130, 244, 247, 255));
        secondary.setCornerRadius(radius);

        GradientDrawable progress = new GradientDrawable();
        progress.setShape(GradientDrawable.RECTANGLE);
        progress.setColor(Color.argb(238, 248, 250, 255));
        progress.setCornerRadius(radius);

        LayerDrawable layers = new LayerDrawable(new Drawable[] {
            track,
            new ClipDrawable(secondary, Gravity.START, ClipDrawable.HORIZONTAL),
            new ClipDrawable(progress, Gravity.START, ClipDrawable.HORIZONTAL)
        });
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.secondaryProgress);
        layers.setId(2, android.R.id.progress);
        for (int i = 0; i < 3; i++) {
            layers.setLayerWidth(i, -1);
            layers.setLayerHeight(i, height);
            layers.setLayerGravity(i, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        }
        return layers;
    }

    private static Drawable createCircularThumb(Context context) {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.argb(246, 249, 250, 255));
        thumb.setStroke(dp(context, 1), Color.argb(115, 170, 214, 226));
        int size = dp(context, 17);
        thumb.setSize(size, size);
        return thumb;
    }

    private static ViewOutlineProvider roundOutline(final float radiusPx) {
        return new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (view.getWidth() <= 0 || view.getHeight() <= 0) {
                    outline.setEmpty();
                    return;
                }
                outline.setRoundRect(
                    0, 0, view.getWidth(), view.getHeight(), radiusPx
                );
            }
        };
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int dp(View view, float value) {
        return dp(view.getContext(), value);
    }
}
