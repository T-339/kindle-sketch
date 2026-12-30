package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Toolbar button with a line drawing made in code, so it is sharp at any size. */
public final class IconButton extends View {
    public enum Icon {
        PEN, PENCIL, MARKER, SOFT, ERASER, SIZE, COLOR, LAYERS, UNDO, REDO, FIT, MENU, HIDE, SHOW,
        EYE, EYE_OFF, UP, DOWN, ARROW, PAGE, WINDOW, BOOK, MORE, BACK, PLAY, PAUSE,
        SHAPES, LINE, ARROW_LINE, RECTANGLE, ELLIPSE, TRIANGLE, EFFECTS, FILM
    }

    private Icon icon;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    private boolean selected;
    private int color = Color.BLACK;
    private float dot = 0.5f;

    public IconButton(Context c, Icon icon, String description, OnClickListener action) {
        super(c);
        this.icon = icon;
        setContentDescription(description);
        setOnClickListener(action);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.8f);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setIcon(Icon icon) {
        if (this.icon != icon) {
            this.icon = icon;
            invalidate();
        }
    }

    public void setChosen(boolean chosen) {
        if (selected != chosen) {
            selected = chosen;
            invalidate();
        }
    }

    public void setColor(int color) {
        this.color = color;
        invalidate();
    }

    /** @param size 0..1, how big the dot of the size button is */
    public void setDot(float size) {
        dot = size;
        invalidate();
    }

    @Override public void setEnabled(boolean enabled) {
        if (enabled != isEnabled()) {
            super.setEnabled(enabled);
            invalidate();
        }
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), side = Math.min(w, h);
        float inset = side * 0.07f;
        if (selected || isPressed()) {
            fill.setColor(isPressed() ? Theme.PRESSED : Theme.ACCENT);
            box.set(inset, inset, w - inset, h - inset);
            c.drawRoundRect(box, side * 0.16f, side * 0.16f, fill);
        }
        line.setColor(isEnabled() ? Theme.TEXT : 0x50E8EDF2);
        float scale = side * 0.54f / 24f;      // icons are drawn on a 24 x 24 grid
        c.translate((w - 24 * scale) / 2, (h - 24 * scale) / 2);
        c.scale(scale, scale);
        path.rewind();
        switch (icon) {
            case PEN:
                poly(4, 20, 5, 15.5f, 16.5f, 4, 20, 7.5f, 8.5f, 19);
                path.close();
                seg(14, 6.5f, 17.5f, 10);
                break;
            case PENCIL:
                poly(7, 21, 7, 8, 12, 2.5f, 17, 8, 17, 21);
                path.close();
                seg(7, 8, 17, 8);
                seg(12, 11, 12, 21);
                break;
            case MARKER:
                poly(8, 21, 8, 13, 5.5f, 10, 18.5f, 10, 16, 13, 16, 21);
                path.close();
                poly(9, 10, 9, 5.5f, 15, 2.5f, 15, 10);
                break;
            case SOFT:
                fill.setColor(line.getColor());
                for (int i = 0; i < 4; i++) {
                    fill.setAlpha(60);
                    c.drawCircle(12, 12, 10 - i * 2.4f, fill);
                }
                fill.setAlpha(255);
                break;
            case LAYERS:
                poly(12, 3, 21.5f, 8, 12, 13, 2.5f, 8);
                path.close();
                poly(2.5f, 12.2f, 12, 17.2f, 21.5f, 12.2f);
                poly(2.5f, 16.4f, 12, 21.4f, 21.5f, 16.4f);
                break;
            case EYE:
            case EYE_OFF:
                path.moveTo(2, 12);
                path.quadTo(12, 1.5f, 22, 12);
                path.quadTo(12, 22.5f, 2, 12);
                path.addCircle(12, 12, 3.2f, Path.Direction.CW);
                if (icon == Icon.EYE_OFF) {
                    line.setColor(0x90E8EDF2);
                    seg(4, 20, 20, 4);
                }
                break;
            case ARROW:
                poly(6, 3, 6, 19, 10, 15.5f, 12.8f, 21.5f, 15.6f, 20.2f, 12.8f, 14.4f, 18, 14);
                path.close();
                break;
            case PAGE:
                poly(5, 4, 19, 4, 19, 20, 5, 20);
                path.close();
                poly(8, 15, 11, 10, 13.5f, 13.5f, 16, 8.5f);
                break;
            case BOOK:
                poly(12, 6, 12, 20);
                poly(12, 6, 9, 4, 2.5f, 4, 2.5f, 18, 9, 18, 12, 20, 15, 18, 21.5f, 18, 21.5f, 4, 15, 4, 12, 6);
                break;
            case MORE:
                fill.setColor(line.getColor());
                for (int i = 0; i < 3; i++) {
                    c.drawCircle(12, 5 + i * 7, 2, fill);
                }
                break;
            case PLAY:
                fill.setColor(line.getColor());
                poly(7, 4, 20, 12, 7, 20);
                path.close();
                c.drawPath(path, fill);
                break;
            case PAUSE:
                fill.setColor(line.getColor());
                c.drawRect(6, 4, 10, 20, fill);
                c.drawRect(14, 4, 18, 20, fill);
                break;
            case BACK:
                poly(11, 5, 4, 12, 11, 19);
                seg(4, 12, 20, 12);
                break;
            case WINDOW:
                poly(2.5f, 4, 21.5f, 4, 21.5f, 20, 2.5f, 20);
                path.close();
                seg(2.5f, 8, 21.5f, 8);
                seg(7.5f, 8, 7.5f, 20);
                break;
            case UP:
                poly(5, 15.5f, 12, 8.5f, 19, 15.5f);
                break;
            case DOWN:
                poly(5, 8.5f, 12, 15.5f, 19, 8.5f);
                break;
            case ERASER:
                poly(3, 14.5f, 13, 4.5f, 20, 11.5f, 12, 19.5f, 8, 19.5f);
                path.close();
                seg(8, 9.5f, 15, 16.5f);
                seg(12, 19.5f, 21, 19.5f);
                break;
            case SIZE:
                fill.setColor(Theme.TEXT);
                c.drawCircle(12, 12, 1.5f + 9.5f * dot, fill);
                break;
            case COLOR:
                fill.setColor(color);
                c.drawCircle(12, 12, 10, fill);
                c.drawCircle(12, 12, 10, line);
                break;
            case UNDO:
            case REDO:
                if (icon == Icon.REDO) {
                    c.scale(-1, 1, 12, 12);
                }
                poly(8, 4.5f, 3.5f, 9, 8, 13.5f);
                path.moveTo(3.5f, 9);
                path.lineTo(14.5f, 9);
                box.set(9.5f, 9, 19.5f, 19);
                path.arcTo(box, -90, 180);
                path.lineTo(9, 19);
                break;
            case FIT:
                poly(3, 8, 3, 3, 8, 3);
                poly(16, 3, 21, 3, 21, 8);
                poly(21, 16, 21, 21, 16, 21);
                poly(8, 21, 3, 21, 3, 16);
                break;
            case MENU:
                seg(4, 6, 20, 6);
                seg(4, 12, 20, 12);
                seg(4, 18, 20, 18);
                break;
            case SHAPES:
                poly(2.5f, 2.5f, 15, 2.5f, 15, 15, 2.5f, 15);
                path.close();
                path.addCircle(15.5f, 15.5f, 6, Path.Direction.CW);
                break;
            case EFFECTS:
                star(9.5f, 13.5f, 8);
                star(19, 5, 4);
                break;
            case FILM:
                poly(2.5f, 4, 21.5f, 4, 21.5f, 20, 2.5f, 20);
                path.close();
                seg(2.5f, 8, 21.5f, 8);
                seg(2.5f, 16, 21.5f, 16);
                for (int i = 0; i < 3; i++) {
                    seg(7 + 5 * i, 4, 7 + 5 * i, 8);
                    seg(7 + 5 * i, 16, 7 + 5 * i, 20);
                }
                break;
            case LINE:
                seg(3.5f, 20.5f, 20.5f, 3.5f);
                break;
            case ARROW_LINE:
                seg(3.5f, 20.5f, 20.5f, 3.5f);
                poly(12, 3.5f, 20.5f, 3.5f, 20.5f, 12);
                break;
            case RECTANGLE:
                poly(2.5f, 5, 21.5f, 5, 21.5f, 19, 2.5f, 19);
                path.close();
                break;
            case ELLIPSE:
                box.set(2, 4.5f, 22, 19.5f);
                path.addOval(box, Path.Direction.CW);
                break;
            case TRIANGLE:
                poly(12, 3.5f, 21.5f, 20, 2.5f, 20);
                path.close();
                break;
            case HIDE:
                poly(15, 5, 8, 12, 15, 19);
                break;
            case SHOW:
                poly(9, 5, 16, 12, 9, 19);
                break;
        }
        c.drawPath(path, line);
    }

    private void poly(float... p) {
        path.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) {
            path.lineTo(p[i], p[i + 1]);
        }
    }

    private void star(float x, float y, float r) {
        path.moveTo(x, y - r);
        path.quadTo(x, y, x + r, y);
        path.quadTo(x, y, x, y + r);
        path.quadTo(x, y, x - r, y);
        path.quadTo(x, y, x, y - r);
    }

    private void seg(float x0, float y0, float x1, float y1) {
        path.moveTo(x0, y0);
        path.lineTo(x1, y1);
    }
}
