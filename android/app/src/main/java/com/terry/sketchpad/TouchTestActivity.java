package com.terry.sketchpad;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.terry.sketchpad.input.TouchStats;
import com.terry.sketchpad.ui.Theme;

/** Shows the raw touch data, to find out whether this screen senses pressure. */
public final class TouchTestActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.addView(new Pad(this), new FrameLayout.LayoutParams(-1, -1));
        TextView back = Theme.button(this, "Back", Theme.PRESSED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                finish();
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        lp.topMargin = lp.rightMargin = Theme.dp(this, 12);
        root.addView(back, lp);
        setContentView(root);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            Theme.goFullScreen(this);
        }
    }

    private static final class Pad extends View {
        private final TouchStats stats = new TouchStats();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private MotionEvent last;

        Pad(Context c) {
            super(c);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                stats.down(e.getEventTime());
            }
            if (action != MotionEvent.ACTION_CANCEL) {
                for (int h = 0; h < e.getHistorySize(); h++) {
                    stats.sample(e.getHistoricalEventTime(h), e.getHistoricalPressure(h),
                            e.getHistoricalSize(h), e.getHistoricalTouchMajor(h));
                }
                stats.sample(e.getEventTime(), e.getPressure(), e.getSize(), e.getTouchMajor());
            }
            stats.mostFingers = Math.max(stats.mostFingers, e.getPointerCount());
            boolean over = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
            if (over) {
                stats.end(action == MotionEvent.ACTION_CANCEL);
            }
            if (last != null) {
                last.recycle();
            }
            last = over ? null : MotionEvent.obtain(e);
            invalidate();
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(Theme.DESK);
            float d = Theme.dp(getContext(), 1), y = 48 * d;
            paint.setColor(Theme.TEXT);
            paint.setTextSize(24 * d);
            c.drawText("Touch test: draw lightly, then firmly, then with two fingers", 24 * d, y, paint);
            paint.setTextSize(17 * d);
            String[] lines = {
                "Device: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE
                        + ", screen " + getWidth() + " x " + getHeight(),
                "Pressure: " + stats.pressure,
                "Touch size: " + stats.size,
                "Touch width: " + stats.width + " (pixels)",
                "Samples a second: " + (stats.samplesPerSecond() == 0 ? "-" : stats.samplesPerSecond()),
                "Most fingers at once: " + stats.mostFingers,
                "Finger down " + stats.downs + ",  lifted " + stats.ups + ",  cancelled " + stats.cancels,
            };
            for (String line : lines) {
                y += 30 * d;
                c.drawText(line, 24 * d, y, paint);
            }
            paint.setColor(Theme.WARN);
            c.drawText(stats.verdict(), 24 * d, y + 40 * d, paint);
            if (last != null) {
                for (int i = 0; i < last.getPointerCount(); i++) {
                    paint.setColor(0x802F9E78);
                    c.drawCircle(last.getX(i), last.getY(i), 40 * d, paint);
                    paint.setColor(Color.WHITE);
                    c.drawText("finger " + last.getPointerId(i), last.getX(i) + 48 * d, last.getY(i), paint);
                }
            }
        }
    }
}
