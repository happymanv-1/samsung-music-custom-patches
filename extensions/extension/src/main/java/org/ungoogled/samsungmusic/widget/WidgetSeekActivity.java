package org.ungoogled.samsungmusic.widget;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

import app.template.extension.HomeScreenWidgetsExtension;

/**
 * Small native seek surface opened when the user taps a widget's progress track.
 *
 * AppWidget RemoteViews can display progress and receive a click PendingIntent,
 * but cannot forward continuous drag coordinates to the host app. This activity
 * supplies a real SeekBar and commits the seek when the user releases it.
 */
public final class WidgetSeekActivity extends Activity {
    private long durationMs;
    private long targetPositionMs;
    private TextView timeLabel;
    private boolean committed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        HomeScreenWidgetsExtension.registerContext(getApplicationContext());

        durationMs = HomeScreenWidgetsExtension.getWidgetSeekDurationMs(
            getApplicationContext()
        );
        long position = HomeScreenWidgetsExtension.getWidgetSeekPositionMs(
            getApplicationContext()
        );
        if (durationMs <= 0L) {
            Toast.makeText(this, "Seeking is unavailable for this track", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        targetPositionMs = Math.max(0L, Math.min(durationMs, position));
        setFinishOnTouchOutside(true);

        int pad = dp(20);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(pad, dp(18), pad, dp(16));

        TextView heading = new TextView(this);
        heading.setText("Seek playback");
        heading.setTextSize(18);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(heading, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        TextView hint = new TextView(this);
        hint.setText("Drag the slider and release to jump to that position.");
        hint.setTextSize(12);
        hint.setAlpha(0.75f);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        hintParams.topMargin = dp(5);
        content.addView(hint, hintParams);

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setProgress((int) Math.min(1000L,
            targetPositionMs * 1000L / durationMs));
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        seekParams.topMargin = dp(14);
        content.addView(seekBar, seekParams);

        timeLabel = new TextView(this);
        timeLabel.setText(formatTime(targetPositionMs) + "  /  " + formatTime(durationMs));
        timeLabel.setTextSize(12);
        timeLabel.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        timeParams.topMargin = dp(4);
        content.addView(timeLabel, timeParams);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                targetPositionMs = durationMs * progress / 1000L;
                timeLabel.setText(formatTime(targetPositionMs) + "  /  " + formatTime(durationMs));
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                if (committed) return;
                committed = true;
                boolean success = HomeScreenWidgetsExtension.seekFromWidgetActivity(
                    getApplicationContext(), targetPositionMs
                );
                if (!success) {
                    Toast.makeText(WidgetSeekActivity.this,
                        "Samsung Music did not expose seek control for this session",
                        Toast.LENGTH_SHORT).show();
                }
                finish();
            }
        });

        setContentView(content);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String formatTime(long millis) {
        long seconds = Math.max(0L, millis / 1000L);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L);
    }
}
