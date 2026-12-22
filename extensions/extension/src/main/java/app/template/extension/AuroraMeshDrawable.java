package app.template.extension;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Lightweight artwork-derived Aurora background.
 *
 * The default rendering is completely static. Optional motion is deliberately
 * slow and rate-limited; it never creates a ValueAnimator or a per-frame
 * Choreographer callback. Instances register weakly so the Settings toggle can
 * enable/disable every currently visible Aurora surface.
 */
@SuppressWarnings({"unused", "WeakerAccess"})
public final class AuroraMeshDrawable extends Drawable {
    private static final Object REGISTRY_LOCK = new Object();
    private static final WeakHashMap<AuroraMeshDrawable, Boolean> INSTANCES =
        new WeakHashMap<>();

    private static final int FRAME_INTERVAL_MS = 140;
    private static final float TWO_PI = (float) (Math.PI * 2.0);

    private static final int[] FALLBACK_COLORS = {
        Color.rgb(37, 91, 112),
        Color.rgb(37, 61, 91),
        Color.rgb(95, 74, 103),
        Color.rgb(35, 105, 105)
    };

    private static volatile boolean globalMotionEnabled;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF boundsRect = new RectF();

    private int[] palette = FALLBACK_COLORS.clone();
    private float phase;
    private int alpha = 255;
    private ColorFilter colorFilter;
    private boolean motionEnabled;
    private boolean frameScheduled;

    private final Runnable frameRunnable = new Runnable() {
        @Override
        public void run() {
            frameScheduled = false;
            if (!motionEnabled || !isVisible() || getCallback() == null) return;

            phase += 0.012f;
            if (phase >= TWO_PI) phase -= TWO_PI;
            invalidateSelf();
            scheduleNextFrame();
        }
    };

    public AuroraMeshDrawable() {
        basePaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
        shadePaint.setStyle(Paint.Style.FILL);
        synchronized (REGISTRY_LOCK) {
            INSTANCES.put(this, Boolean.TRUE);
            motionEnabled = globalMotionEnabled;
        }
    }

    /** Updates the four muted colour fields from the supplied album artwork. */
    public void setArtwork(Drawable artwork) {
        int[] next = extractPalette(artwork);
        boolean changed = false;
        for (int i = 0; i < next.length; i++) {
            if (next[i] != palette[i]) {
                changed = true;
                break;
            }
        }
        if (!changed) return;
        palette = next;
        invalidateSelf();
    }

    /** Recolours every live Aurora surface when the active track artwork changes. */
    public static void updateAllArtwork(Drawable artwork) {
        ArrayList<AuroraMeshDrawable> live = new ArrayList<>();
        synchronized (REGISTRY_LOCK) {
            for (AuroraMeshDrawable drawable : INSTANCES.keySet()) {
                if (drawable != null) live.add(drawable);
            }
        }
        for (AuroraMeshDrawable drawable : live) {
            drawable.setArtwork(artwork);
        }
    }

    public static boolean isGlobalMotionEnabled() {
        return globalMotionEnabled;
    }

    /** Applies the Settings toggle to all live Aurora surfaces. */
    public static void setGlobalMotionEnabled(boolean enabled) {
        globalMotionEnabled = enabled;
        ArrayList<AuroraMeshDrawable> live = new ArrayList<>();
        synchronized (REGISTRY_LOCK) {
            for (AuroraMeshDrawable drawable : INSTANCES.keySet()) {
                if (drawable != null) live.add(drawable);
            }
        }
        for (AuroraMeshDrawable drawable : live) {
            drawable.setMotionEnabled(enabled);
        }
    }

    public void setMotionEnabled(boolean enabled) {
        if (motionEnabled == enabled) {
            if (enabled) scheduleNextFrame();
            return;
        }
        motionEnabled = enabled;
        if (enabled) {
            scheduleNextFrame();
        } else {
            stopFrames();
        }
        invalidateSelf();
    }

    public boolean isMotionEnabled() {
        return motionEnabled;
    }

    private void scheduleNextFrame() {
        if (!motionEnabled || !isVisible() || getCallback() == null || frameScheduled) return;
        frameScheduled = true;
        scheduleSelf(frameRunnable, SystemClock.uptimeMillis() + FRAME_INTERVAL_MS);
    }

    private void stopFrames() {
        if (frameScheduled) {
            unscheduleSelf(frameRunnable);
            frameScheduled = false;
        }
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (!visible) {
            stopFrames();
        } else if (motionEnabled) {
            scheduleNextFrame();
        }
        return changed;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;

        int save = canvas.save();
        canvas.translate(bounds.left, bounds.top);
        float width = bounds.width();
        float height = bounds.height();
        boundsRect.set(0.0f, 0.0f, width, height);

        basePaint.setColor(Color.rgb(12, 16, 25));
        basePaint.setAlpha(alpha);
        basePaint.setColorFilter(colorFilter);
        canvas.drawRect(boundsRect, basePaint);

        float movementA = motionEnabled ? (float) Math.sin(phase) : 0.0f;
        float movementB = motionEnabled ? (float) Math.cos(phase * 0.82f) : 0.0f;
        float movementC = motionEnabled ? (float) Math.sin(phase * 0.61f + 1.2f) : 0.0f;

        drawGlow(canvas,
            width * (0.18f + movementA * 0.055f),
            height * (0.18f + movementB * 0.045f),
            Math.max(width, height) * 0.78f,
            palette[0], 142);

        drawGlow(canvas,
            width * (0.84f + movementB * 0.055f),
            height * (0.34f + movementC * 0.055f),
            Math.max(width, height) * 0.72f,
            palette[1], 124);

        drawGlow(canvas,
            width * (0.40f + movementC * 0.06f),
            height * (0.88f + movementA * 0.035f),
            Math.max(width, height) * 0.84f,
            palette[2], 132);

        drawGlow(canvas,
            width * (0.92f - movementA * 0.045f),
            height * (0.88f - movementB * 0.055f),
            Math.max(width, height) * 0.66f,
            palette[3], 92);

        // A very light dark veil keeps white titles and controls readable over
        // bright album covers without turning the Aurora into a solid slab.
        shadePaint.setColorFilter(colorFilter);
        shadePaint.setAlpha(alpha);
        shadePaint.setShader(new LinearGradient(
            0.0f, 0.0f, 0.0f, height,
            new int[] {
                Color.argb(14, 0, 0, 0),
                Color.argb(24, 0, 0, 0),
                Color.argb(42, 0, 0, 0)
            },
            new float[] {0.0f, 0.52f, 1.0f},
            Shader.TileMode.CLAMP
        ));
        canvas.drawRect(boundsRect, shadePaint);
        shadePaint.setShader(null);

        canvas.restoreToCount(save);
    }

    private void drawGlow(
        Canvas canvas, float centerX, float centerY, float radius, int color, int strength
    ) {
        int inner = Color.argb(
            Math.round(strength * alpha / 255.0f),
            Color.red(color), Color.green(color), Color.blue(color)
        );
        int middle = Color.argb(
            Math.round(strength * 0.38f * alpha / 255.0f),
            Color.red(color), Color.green(color), Color.blue(color)
        );
        glowPaint.setColorFilter(colorFilter);
        glowPaint.setShader(new RadialGradient(
            centerX, centerY, Math.max(1.0f, radius),
            new int[] {inner, middle, Color.TRANSPARENT},
            new float[] {0.0f, 0.56f, 1.0f},
            Shader.TileMode.CLAMP
        ));
        canvas.drawRect(boundsRect, glowPaint);
        glowPaint.setShader(null);
    }

    private static int[] extractPalette(Drawable drawable) {
        if (drawable == null) return FALLBACK_COLORS.clone();

        final int sampleSize = 36;
        Bitmap bitmap = null;
        Rect originalBounds = new Rect(drawable.getBounds());
        int[] result = new int[4];
        try {
            if (originalBounds.width() <= 0 || originalBounds.height() <= 0) {
                return FALLBACK_COLORS.clone();
            }

            bitmap = Bitmap.createBitmap(sampleSize, sampleSize, Bitmap.Config.ARGB_8888);
            Canvas sampleCanvas = new Canvas(bitmap);
            int canvasSave = sampleCanvas.save();
            sampleCanvas.scale(
                sampleSize / (float) originalBounds.width(),
                sampleSize / (float) originalBounds.height()
            );
            sampleCanvas.translate(-originalBounds.left, -originalBounds.top);
            // Draw using a transformed Canvas instead of changing the live ImageView drawable bounds.
            drawable.draw(sampleCanvas);
            sampleCanvas.restoreToCount(canvasSave);

            int[] pixels = new int[sampleSize * sampleSize];
            bitmap.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize);
            for (int quadrant = 0; quadrant < 4; quadrant++) {
                int left = (quadrant & 1) == 0 ? 0 : sampleSize / 2;
                int top = (quadrant & 2) == 0 ? 0 : sampleSize / 2;
                long red = 0L;
                long green = 0L;
                long blue = 0L;
                long count = 0L;
                for (int y = top; y < top + sampleSize / 2; y++) {
                    for (int x = left; x < left + sampleSize / 2; x++) {
                        int pixel = pixels[y * sampleSize + x];
                        if (Color.alpha(pixel) < 72) continue;
                        red += Color.red(pixel);
                        green += Color.green(pixel);
                        blue += Color.blue(pixel);
                        count++;
                    }
                }
                result[quadrant] = count == 0L
                    ? FALLBACK_COLORS[quadrant]
                    : mute(Color.rgb(
                        (int) (red / count),
                        (int) (green / count),
                        (int) (blue / count)
                    ));
            }
            return result;
        } catch (RuntimeException error) {
            android.util.Log.w("AuroraMesh", "Artwork palette sampling failed; using fallback", error);
            return FALLBACK_COLORS.clone();
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    private static int mute(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.max(0.28f, Math.min(0.58f, hsv[1] * 0.72f + 0.08f));
        hsv[2] = Math.max(0.34f, Math.min(0.66f, hsv[2] * 0.78f));
        return Color.HSVToColor(hsv);
    }

    @Override
    public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        colorFilter = filter;
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.OPAQUE;
    }
}
