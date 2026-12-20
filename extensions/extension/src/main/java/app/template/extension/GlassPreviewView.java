package app.template.extension;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/** Live visual preview used by the Happy Man Patches blur settings. */
public final class GlassPreviewView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF();
    private final Path clip = new Path();
    private final RenderNode backdrop;
    private int blurRadiusDp = 18;
    private int opacityPercent = 32;

    public GlassPreviewView(Context context) {
        super(context);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        backdrop = Build.VERSION.SDK_INT >= 31 ? new RenderNode("HappyManGlassPreview") : null;
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(dp(14));
        textPaint.setShadowLayer(dp(2), 0, dp(1), Color.argb(150, 0, 0, 0));
    }

    public void setSettings(int blur, int opacity) {
        blurRadiusDp = Math.max(0, Math.min(40, blur));
        opacityPercent = Math.max(0, Math.min(90, opacity));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) return;

        if (backdrop != null && canvas.isHardwareAccelerated()) {
            int w = Math.max(1, getWidth());
            int h = Math.max(1, getHeight());
            backdrop.setPosition(0, 0, w, h);
            float radius = dp(blurRadiusDp);
            backdrop.setRenderEffect(radius <= 0 ? null
                : RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
            RecordingCanvas recording = backdrop.beginRecording(w, h);
            drawArtworkBackground(recording, width, height);
            backdrop.endRecording();
            canvas.drawRenderNode(backdrop);
        } else {
            drawArtworkBackground(canvas, width, height);
        }

        card.set(
            dp(24),
            height * 0.30f,
            width - dp(24),
            height * 0.74f
        );
        float corner = dp(22);
        clip.reset();
        clip.addRoundRect(card, corner, corner, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(clip);

        int alpha = Math.round(255.0f * opacityPercent / 100.0f);
        paint.setShader(new android.graphics.LinearGradient(
            card.left, card.top, card.right, card.bottom,
            new int[] {
                Color.argb(Math.min(255, alpha + 24), 100, 74, 73),
                Color.argb(alpha, 82, 52, 50),
                Color.argb(Math.max(0, alpha - 8), 44, 37, 43)
            },
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(card, corner, corner, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(Color.argb(115, 255, 255, 255));
        canvas.drawRoundRect(card, corner, corner, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(save);

        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("Happy Man", width / 2.0f, card.centerY() - dp(2), textPaint);
        textPaint.setTextSize(dp(11));
        textPaint.setColor(Color.argb(220, 255, 255, 255));
        canvas.drawText("Live glass preview", width / 2.0f, card.centerY() + dp(22), textPaint);
        textPaint.setTextSize(dp(14));
        textPaint.setColor(Color.WHITE);
    }

    private void drawArtworkBackground(Canvas canvas, float width, float height) {
        paint.setShader(new android.graphics.LinearGradient(
            0, 0, width, height,
            new int[] {
                Color.rgb(35, 40, 58),
                Color.rgb(128, 69, 61),
                Color.rgb(50, 37, 50)
            },
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0, 0, width, height, paint);
        paint.setShader(null);

        paint.setColor(Color.rgb(226, 164, 111));
        canvas.drawCircle(width * 0.18f, height * 0.23f, dp(48), paint);
        paint.setColor(Color.rgb(91, 126, 147));
        canvas.drawCircle(width * 0.82f, height * 0.78f, dp(62), paint);
        paint.setColor(Color.rgb(176, 105, 94));
        canvas.drawRoundRect(width * 0.42f, height * 0.08f,
            width * 0.96f, height * 0.48f, dp(18), dp(18), paint);
        paint.setColor(Color.argb(80, 255, 255, 255));
        for (int i = 0; i < 5; i++) {
            float y = height * (0.18f + i * 0.13f);
            canvas.drawRoundRect(width * 0.07f, y, width * 0.92f, y + dp(2), dp(2), dp(2), paint);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
