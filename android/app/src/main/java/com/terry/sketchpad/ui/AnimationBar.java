package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.terry.sketchpad.storage.DocumentStore;
import com.terry.sketchpad.storage.Library;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** The strip at the bottom for animating: every page is a frame of the film. */
public final class AnimationBar {
    public enum Action { PLAY, COPY, EMPTY, DELETE, EARLIER, LATER, HOLD, FAINT, SAVE, CLOSE }

    public interface Listener {
        void onAction(Action action);
        void onFrame(int index);
    }

    public static final int HEIGHT = 128;       // dp
    private static final int FRAME_WIDTH = 96, FRAME_HEIGHT = 60, GAP = 6;

    private final Context context;
    private final Library library;
    private final Listener listener;
    private final LinearLayout root;
    private final LinearLayout row;
    private final TextView place, hold, faint;
    private final TextView remove, earlier, later;
    private final IconButton before, after;
    private final Strip strip;
    private final HorizontalScrollView scroll;
    private Library.Book book;
    private int at;

    public AnimationBar(Context c, Library library, Listener listener) {
        context = c;
        this.library = library;
        this.listener = listener;
        root = Panels.column(c);
        root.setBackground(Theme.rounded(c, 0xFF1B2129, 12));
        root.setClickable(true);
        int pad = Theme.dp(c, 6);
        root.setPadding(pad, pad, pad, pad);
        row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        icon(IconButton.Icon.PLAY, "Play the film", Action.PLAY);
        before = turn(IconButton.Icon.HIDE, "Frame before", -1);
        place = Theme.text(c, "", 15, Theme.TEXT);
        place.setGravity(Gravity.CENTER);
        row.addView(place, new LinearLayout.LayoutParams(Theme.dp(c, 112), -2));
        after = turn(IconButton.Icon.SHOW, "Next frame", 1);
        button("+ Copy", Action.COPY);
        button("+ Empty", Action.EMPTY);
        remove = button("Delete", Action.DELETE);
        earlier = button("Earlier", Action.EARLIER);
        later = button("Later", Action.LATER);
        hold = button("", Action.HOLD);
        faint = button("", Action.FAINT);
        button("Save GIF", Action.SAVE);
        button("Close", Action.CLOSE);
        HorizontalScrollView all = new HorizontalScrollView(c);     // for screens that are too narrow
        all.setHorizontalScrollBarEnabled(false);
        all.addView(row);
        root.addView(all, new LinearLayout.LayoutParams(-1, Theme.dp(c, 46)));
        strip = new Strip(c);
        scroll = new HorizontalScrollView(c);
        scroll.addView(strip);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Theme.dp(c, FRAME_HEIGHT + 4));
        lp.topMargin = Theme.dp(c, 6);
        root.addView(scroll, lp);
    }

    public View view() {
        return root;
    }

    /** @param faintName which other pages show faintly behind this one */
    public void show(Library.Book book, int at, String faintName) {
        this.book = book;
        this.at = at;
        int n = book.pages.size();
        place.setText("Frame " + (at + 1) + " of " + n);
        before.setEnabled(at > 0);
        after.setEnabled(at < n - 1);
        Theme.setUsable(remove, n > 1);
        Theme.setUsable(earlier, at > 0);
        Theme.setUsable(later, at < n - 1);
        hold.setText("Hold: " + book.hold(book.pages.get(at)));
        faint.setText("Faint: " + faintName);
        strip.requestLayout();
        strip.invalidate();
        final int left = Theme.dp(context, (FRAME_WIDTH + GAP) * at), width = Theme.dp(context, FRAME_WIDTH);
        scroll.post(new Runnable() {
            @Override public void run() {
                if (left < scroll.getScrollX() || left + width > scroll.getScrollX() + scroll.getWidth()) {
                    scroll.scrollTo(left + width / 2 - scroll.getWidth() / 2, 0);
                }
            }
        });
    }

    /** For when a page has just been saved and its small picture has changed. */
    public void refresh() {
        strip.invalidate();
    }

    private IconButton icon(IconButton.Icon icon, String name, final Action action) {
        return icon(icon, name, new Runnable() {
            @Override public void run() {
                listener.onAction(action);
            }
        });
    }

    private IconButton turn(IconButton.Icon icon, String name, final int by) {
        return icon(icon, name, new Runnable() {
            @Override public void run() {
                listener.onFrame(at + by);
            }
        });
    }

    private IconButton icon(IconButton.Icon icon, String name, final Runnable action) {
        IconButton b = new IconButton(context, icon, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                action.run();
            }
        });
        row.addView(b, new LinearLayout.LayoutParams(Theme.dp(context, 50), Theme.dp(context, 46)));
        return b;
    }

    private TextView button(String name, final Action action) {
        TextView b = Theme.smallButton(context, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                listener.onAction(action);
            }
        });
        b.setPadding(Theme.dp(context, 11), 0, Theme.dp(context, 11), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Theme.dp(context, 44));
        lp.leftMargin = Theme.dp(context, 5);
        row.addView(b, lp);
        return b;
    }

    /** All frames side by side. Only what can be seen is drawn and read. */
    private final class Strip extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect seen = new Rect();
        private final RectF box = new RectF();
        private final LruCache<String, Bitmap> pictures = new LruCache<String, Bitmap>(80);
        private final Set<String> asked = new HashSet<String>();
        private float downX;

        Strip(Context c) {
            super(c);
            setContentDescription("Film strip");
        }

        @Override protected void onMeasure(int w, int h) {
            int n = book == null ? 0 : book.pages.size();
            setMeasuredDimension(Theme.dp(getContext(), n * (FRAME_WIDTH + GAP)), Theme.dp(getContext(), FRAME_HEIGHT + 4));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = e.getX();
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    && Math.abs(e.getX() - downX) < Theme.dp(getContext(), 16)) {
                int i = (int) (e.getX() / Theme.dp(getContext(), FRAME_WIDTH + GAP));
                if (i >= 0 && i < book.pages.size() && i != at) {
                    listener.onFrame(i);
                }
            }
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            if (book == null || !c.getClipBounds(seen)) {
                return;
            }
            float dp = getResources().getDisplayMetrics().density, step = Theme.dp(getContext(), FRAME_WIDTH + GAP);
            for (int i = Math.max(0, (int) (seen.left / step)); i < book.pages.size() && i * step < seen.right; i++) {
                box.set(i * step + 2 * dp, 2 * dp, i * step + FRAME_WIDTH * dp - 2 * dp, (FRAME_HEIGHT + 2) * dp);
                if (i == at) {
                    paint.setColor(Theme.ACCENT);
                    c.drawRect(box.left - 2 * dp, box.top - 2 * dp, box.right + 2 * dp, box.bottom + 2 * dp, paint);
                }
                paint.setColor(Color.WHITE);
                c.drawRect(box, paint);
                Bitmap b = picture(library.file(book, book.pages.get(i)));
                if (b != null) {
                    c.drawBitmap(b, null, box, paint);
                }
                int hold = book.hold(book.pages.get(i));
                String label = (i + 1) + (hold > 1 ? "  x" + hold : "");
                paint.setTextSize(13 * dp);
                paint.setColor(0xB01B2129);
                c.drawRect(box.left, box.bottom - 17 * dp, box.left + paint.measureText(label) + 8 * dp, box.bottom, paint);
                paint.setColor(Theme.TEXT);
                c.drawText(label, box.left + 4 * dp, box.bottom - 4 * dp, paint);
            }
        }

        private Bitmap picture(File page) {
            final File f = DocumentStore.thumbnailOf(page);
            final String key = f.getPath(), newest = key + f.lastModified();
            Bitmap b = pictures.get(key);
            if (f.lastModified() != 0 && asked.add(newest)) {
                Library.QUEUE.execute(new Runnable() {
                    @Override public void run() {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inSampleSize = 2;
                        o.inPreferredConfig = Bitmap.Config.RGB_565;
                        final Bitmap read = BitmapFactory.decodeFile(key, o);
                        post(new Runnable() {
                            @Override public void run() {
                                if (read != null) {
                                    pictures.put(key, read);        // the old one shows until now
                                }
                                invalidate();
                            }
                        });
                    }
                });
            } else if (b == null && f.lastModified() != 0) {
                asked.remove(newest);           // was dropped to save memory; ask again next time
            }
            return b;
        }
    }
}
