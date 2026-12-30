package com.terry.sketchpad;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.terry.sketchpad.input.Calibration;
import com.terry.sketchpad.ui.Theme;

/** Asks the user to touch nine crosses, then lets them try the correction before keeping it. */
public final class CalibrationActivity extends Activity {
    private static final float[] ACROSS = {0.12f, 0.5f, 0.88f}, DOWN = {0.13f, 0.5f, 0.87f};
    private static final int TARGETS = 9;

    private Pad pad;
    private TextView words;
    private LinearLayout buttons;
    private Calibration result;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        FrameLayout root = new FrameLayout(this);
        pad = new Pad(this);
        root.addView(pad, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout middle = new LinearLayout(this);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.setGravity(Gravity.CENTER_HORIZONTAL);
        words = Theme.text(this, "", 19, Theme.PANEL);
        words.setGravity(Gravity.CENTER);
        words.setMaxWidth(Theme.dp(this, 620));
        middle.addView(words);
        buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(0, Theme.dp(this, 14), 0, 0);
        middle.addView(buttons);
        // Between the first and the second row of crosses.
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Theme.dp(this, 160);
        root.addView(middle, lp);
        setContentView(root);
        begin();
    }

    private void begin() {
        result = null;
        pad.restart();
        words.setText("Hold the stylus as you do when drawing. Put its tip on the middle of the red cross, "
                + "hold it there for a moment, then lift it.");
        buttons.removeAllViews();
        button("Cancel", false, new Runnable() {
            @Override public void run() {
                finish();
            }
        });
        if (Calibration.load(this) != null) {
            button("Remove the calibration", false, new Runnable() {
                @Override public void run() {
                    Calibration.store(CalibrationActivity.this, null);
                    finish();
                }
            });
        }
    }

    private void tryOut(Calibration c) {
        result = c;
        words.setText("Try it: draw on the crosses. The dark line is the corrected one. "
                + "The pale red one shows where it would be without calibration.");
        buttons.removeAllViews();
        button("Do it again", false, new Runnable() {
            @Override public void run() {
                begin();
            }
        });
        button("Cancel", false, new Runnable() {
            @Override public void run() {
                finish();
            }
        });
        button("Keep it", true, new Runnable() {
            @Override public void run() {
                Calibration.store(CalibrationActivity.this, result);
                finish();
            }
        });
    }

    private void button(String name, boolean main, final Runnable action) {
        TextView b = Theme.button(this, name, main ? Theme.ACCENT : Theme.PRESSED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                action.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = lp.rightMargin = Theme.dp(this, 6);
        buttons.addView(b, lp);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            Theme.goFullScreen(this);
        }
    }

    private final class Pad extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] felt = new float[2 * TARGETS], wanted = new float[2 * TARGETS];
        private final boolean[] done = new boolean[TARGETS];
        private final int[] at = new int[2];
        private final float[] xs = new float[400], ys = new float[400];
        private int samples, repeats, now;
        private boolean spoiled;            // a second finger or the hand touched as well
        private Bitmap trial;
        private float lastX, lastY;

        Pad(Context c) {
            super(c);
        }

        void restart() {
            java.util.Arrays.fill(done, false);
            now = repeats = 0;
            trial = null;
            invalidate();
        }

        private float targetX(int i) {
            return Math.round(getWidth() * ACROSS[i % 3]);
        }

        private float targetY(int i) {
            return Math.round(getHeight() * DOWN[i / 3]);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (result != null) {
                tryLine(e);
                return true;
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    samples = 0;
                    spoiled = false;
                    sample(e);
                    break;
                case MotionEvent.ACTION_MOVE:
                    sample(e);
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    spoiled = true;
                    break;
                case MotionEvent.ACTION_UP:
                    if (spoiled) {
                        words.setText("Only the tip may touch the screen: lift your hand a little. "
                                + "Now the red cross once more.");
                    } else {
                        lifted();
                    }
                    invalidate();
                    break;
                default:
                    break;
            }
            return true;
        }

        private void sample(MotionEvent e) {
            if (samples < xs.length) {
                xs[samples] = e.getX();
                ys[samples++] = e.getY();
            }
        }

        private void lifted() {
            // The middle one of all samples: the first and last few wander.
            float x = Calibration.median(xs, samples), y = Calibration.median(ys, samples);
            if (Math.hypot(x - targetX(now), y - targetY(now)) > Theme.dp(getContext(), 80)) {
                words.setText("That was far from the red cross. Put the tip on its middle once more.");
                return;
            }
            getLocationOnScreen(at);
            felt[2 * now] = x + at[0];
            felt[2 * now + 1] = y + at[1];
            wanted[2 * now] = targetX(now) + at[0];
            wanted[2 * now + 1] = targetY(now) + at[1];
            done[now] = true;
            now = 0;
            while (now < TARGETS && done[now]) {
                now++;
            }
            if (now < TARGETS) {
                words.setText("Good. Now the next red cross.");
                return;
            }
            Calibration c = Calibration.fit(felt, wanted);
            int worst = 0;
            for (int i = 1; i < TARGETS; i++) {
                worst = c.miss(felt, wanted, i) > c.miss(felt, wanted, worst) ? i : worst;
            }
            if (c.miss(felt, wanted, worst) > Theme.dp(getContext(), 14) && repeats < 4) {
                repeats++;
                done[worst] = false;            // one slip should not spoil the rest
                now = worst;
                words.setText("One did not fit the others. Please touch this one again.");
                return;
            }
            tryOut(c);
        }

        private void tryLine(MotionEvent e) {
            if (trial == null) {
                trial = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
            }
            getLocationOnScreen(at);
            boolean first = e.getActionMasked() == MotionEvent.ACTION_DOWN;
            for (int h = 0; h < e.getHistorySize(); h++) {
                tryTo(e.getHistoricalX(h), e.getHistoricalY(h), first);
            }
            tryTo(e.getX(), e.getY(), first);
            invalidate();
        }

        private void tryTo(float x, float y, boolean first) {
            lastX = first ? x : lastX;
            lastY = first ? y : lastY;
            Canvas c = new Canvas(trial);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Theme.dp(getContext(), 3));
            paint.setColor(0x60E53935);
            c.drawLine(lastX, lastY, x + 0.01f, y, paint);
            paint.setColor(Theme.PANEL);
            float ax = lastX + at[0], ay = lastY + at[1], bx = x + at[0], by = y + at[1];
            c.drawLine(result.x(ax, ay) - at[0], result.y(ax, ay) - at[1],
                    result.x(bx, by) - at[0] + 0.01f, result.y(bx, by) - at[1], paint);
            lastX = x;
            lastY = y;
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(Color.WHITE);
            for (int i = 0; i < TARGETS; i++) {
                boolean wantedNow = result == null && i == now;
                int color = wantedNow ? 0xFFE53935 : done[i] ? Theme.ACCENT : 0xFFC4CCD4;
                cross(c, targetX(i), targetY(i), Theme.dp(getContext(), wantedNow ? 26 : 16), color);
            }
            if (trial != null) {
                c.drawBitmap(trial, 0, 0, null);
            }
        }

        private void cross(Canvas c, float x, float y, float arm, int color) {
            paint.setColor(color);
            paint.setStrokeWidth(Theme.dp(getContext(), 1.5f));
            c.drawLine(x - arm, y, x + arm, y, paint);
            c.drawLine(x, y - arm, x, y + arm, paint);
            paint.setStyle(Paint.Style.STROKE);
            c.drawCircle(x, y, arm * 0.6f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
