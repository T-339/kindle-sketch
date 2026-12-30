package com.terry.sketchpad;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.storage.DocumentStore;
import com.terry.sketchpad.storage.Library;
import com.terry.sketchpad.ui.IconButton;
import com.terry.sketchpad.ui.Theme;

import java.io.File;
import java.io.IOException;

/**
 * Flips through the pages of a sketchbook like a film, over and over.
 *
 * It starts at once with the small gallery pictures, and swaps in sharp ones
 * as they are read. Answers with the page to open, if the user asks for one.
 */
public final class PlayActivity extends Activity {
    private static final String TAG = "Sketchbook";
    private static final int[] SPEEDS = {1, 2, 3, 4, 6, 8, 10, 12};     // pages a second
    private static final int USUAL_SPEED = 5;

    private final Handler handler = new Handler();
    private final Runnable next = new Runnable() {
        @Override public void run() {
            advance();
            // Kept to the clock, so that the time spent drawing does not slow the film down.
            due = Math.max(SystemClock.uptimeMillis(), due + interval());
            handler.postAtTime(this, due);
        }
    };

    private Library library;
    private Library.Book book;
    private Bitmap[] small, sharp;
    private int at;
    private int speed;
    private boolean bounce, backwards;      // forwards and then backwards, or round and round
    private boolean playing;
    private long due;
    private int ready;
    private boolean pictures, withPictures = true;
    private volatile Reader reader;
    private Film film;
    private IconButton play;
    private TextView place, pace, state, pictureButton, bounceButton;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        library = MainActivity.library(this);
        String id = getIntent().getStringExtra(GalleryActivity.BOOK);
        String page = getIntent().getStringExtra(GalleryActivity.PAGE);
        try {
            for (Library.Book b : library.books()) {
                book = b.id.equals(id) ? b : book;
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot play", e);
        }
        if (book == null) {
            finish();
            return;
        }
        at = Math.max(0, book.pages.indexOf(page));
        speed = Math.max(0, Math.min(SPEEDS.length - 1, preferences().getInt("speed", USUAL_SPEED)));
        bounce = preferences().getBoolean("bounce", false);
        small = new Bitmap[book.pages.size()];
        sharp = new Bitmap[book.pages.size()];

        FrameLayout root = new FrameLayout(this);
        film = new Film(this);
        film.setContentDescription("Film");
        film.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setPlaying(!playing);
            }
        });
        root.addView(film, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Theme.dp(this, 10);
        root.addView(controls(), lp);
        setContentView(root);
        read();
        setPlaying(true);
    }

    private View controls() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Theme.rounded(this, 0xE01B2129, 14));
        bar.setClickable(true);
        int pad = Theme.dp(this, 6);
        bar.setPadding(pad, pad, pad, pad);
        icon(bar, IconButton.Icon.BACK, "Back", new Runnable() {
            @Override public void run() {
                finish();
            }
        });
        icon(bar, IconButton.Icon.HIDE, "One page back", new Runnable() {
            @Override public void run() {
                setPlaying(false);
                step(-1);
            }
        });
        play = icon(bar, IconButton.Icon.PAUSE, "Play or pause", new Runnable() {
            @Override public void run() {
                setPlaying(!playing);
            }
        });
        icon(bar, IconButton.Icon.SHOW, "One page on", new Runnable() {
            @Override public void run() {
                setPlaying(false);
                step(1);
            }
        });
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(pad, 0, pad, 0);
        place = Theme.text(this, "", 16, Theme.TEXT);
        state = Theme.text(this, "", 12, Theme.SOFT);
        words.addView(place);
        words.addView(state);
        bar.addView(words, new LinearLayout.LayoutParams(Theme.dp(this, 128), -2));
        button(bar, "Slower", new Runnable() {
            @Override public void run() {
                setSpeed(speed - 1);
            }
        });
        pace = Theme.text(this, "", 15, Theme.TEXT);
        pace.setGravity(Gravity.CENTER);
        bar.addView(pace, new LinearLayout.LayoutParams(Theme.dp(this, 100), -2));
        button(bar, "Faster", new Runnable() {
            @Override public void run() {
                setSpeed(speed + 1);
            }
        });
        bounceButton = button(bar, bounce ? "Back and forth" : "Round and round", new Runnable() {
            @Override public void run() {
                bounce = !bounce;
                backwards = false;
                bounceButton.setText(bounce ? "Back and forth" : "Round and round");
                preferences().edit().putBoolean("bounce", bounce).apply();
            }
        });
        pictureButton = button(bar, "Hide picture", new Runnable() {
            @Override public void run() {
                withPictures = !withPictures;
                pictureButton.setText(withPictures ? "Hide picture" : "Show picture");
                read();
            }
        });
        pictureButton.setVisibility(View.GONE);     // until a page turns out to have one
        button(bar, "Draw on this page", new Runnable() {
            @Override public void run() {
                setResult(RESULT_OK, new Intent().putExtra(GalleryActivity.BOOK, book.id)
                        .putExtra(GalleryActivity.PAGE, book.pages.get(at)));
                finish();
            }
        });
        setSpeed(speed);
        return bar;
    }

    private IconButton icon(LinearLayout bar, IconButton.Icon icon, String name, final Runnable action) {
        IconButton b = new IconButton(this, icon, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                action.run();
            }
        });
        bar.addView(b, new LinearLayout.LayoutParams(Theme.dp(this, 56), Theme.dp(this, 52)));
        return b;
    }

    private TextView button(LinearLayout bar, String name, final Runnable action) {
        TextView b = Theme.smallButton(this, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                action.run();
            }
        });
        b.setPadding(Theme.dp(this, 14), 0, Theme.dp(this, 14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Theme.dp(this, 48));
        lp.leftMargin = Theme.dp(this, 6);
        bar.addView(b, lp);
        return b;
    }

    private SharedPreferences preferences() {
        return getSharedPreferences("sketchbook", MODE_PRIVATE);
    }

    // ----- playing -----

    /** Pages a second, as chosen here. */
    static int perSecond(Context c) {
        int n = c.getSharedPreferences("sketchbook", MODE_PRIVATE).getInt("speed", USUAL_SPEED);
        return SPEEDS[Math.max(0, Math.min(SPEEDS.length - 1, n))];
    }

    /** How long the page shown now stays. */
    private long interval() {
        return 1000L * book.hold(book.pages.get(at)) / SPEEDS[speed];
    }

    private void advance() {
        if (bounce) {
            backwards = backwards ? at > 0 : at == book.pages.size() - 1;
        }
        step(bounce && backwards ? -1 : 1);
    }

    private void setSpeed(int to) {
        speed = Math.max(0, Math.min(SPEEDS.length - 1, to));
        pace.setText(SPEEDS[speed] + " a second");
        preferences().edit().putInt("speed", speed).apply();
    }

    private void setPlaying(boolean on) {
        playing = on && book.pages.size() > 1;
        handler.removeCallbacks(next);
        play.setIcon(playing ? IconButton.Icon.PAUSE : IconButton.Icon.PLAY);
        if (playing) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            due = SystemClock.uptimeMillis() + interval();
            handler.postAtTime(next, due);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        show();
    }

    private void step(int by) {
        at = (at + by + book.pages.size()) % book.pages.size();
        show();
    }

    private void show() {
        place.setText("Page " + (at + 1) + " of " + book.pages.size());
        state.setText(ready < book.pages.size() ? "Reading: " + ready + " of " + book.pages.size() : "");
        film.invalidate();
    }

    private final class Film extends View {
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF box = new RectF();

        Film(Context c) {
            super(c);
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(Theme.DESK);
            Bitmap b = sharp[at] != null ? sharp[at] : small[at];
            float w = b == null ? Document.DEFAULT_WIDTH : b.getWidth();
            float h = b == null ? Document.DEFAULT_HEIGHT : b.getHeight();
            float scale = Math.min(getWidth() / w, getHeight() / h);
            box.set(0, 0, w * scale, h * scale);
            box.offset((getWidth() - box.width()) / 2, (getHeight() - box.height()) / 2);
            if (b == null) {
                paint.setColor(Color.WHITE);        // an empty page, or one not read yet
                c.drawRect(box, paint);
            } else {
                c.drawBitmap(b, null, box, paint);
            }
        }
    }

    // ----- reading the pages -----

    /** Starts reading all pages, giving up any reading still going on. */
    private void read() {
        for (int i = 0; i < sharp.length; i++) {
            sharp[i] = null;
            File thumbnail = DocumentStore.thumbnailOf(library.file(book, book.pages.get(i)));
            // The small ones include the picture, so they are of no use without it.
            small[i] = withPictures && thumbnail.exists() ? BitmapFactory.decodeFile(thumbnail.getPath()) : null;
        }
        ready = 0;
        reader = new Reader(withPictures ? Document.Look.AS_SHOWN : Document.Look.DRAWING, halvings());
        reader.start();
        show();
    }

    /** How often to halve the pages so that all of them fit into memory at the same time. */
    private int halvings() {
        Runtime r = Runtime.getRuntime();
        long free = r.maxMemory() - r.totalMemory() + r.freeMemory();
        long room = Math.max(4L << 20, Math.min(64L << 20, free / 2));
        long page = Document.DEFAULT_WIDTH * Document.DEFAULT_HEIGHT * 2L;
        int n = 0;
        while (n < 3 && (page >> 2 * n) * book.pages.size() > room) {
            n++;
        }
        return n;
    }

    /** One page per job in the queue, so that nothing else has to wait for long. */
    private final class Reader implements Runnable {
        private final Document.Look look;
        private final int halvings;
        private int page;

        Reader(Document.Look look, int halvings) {
            this.look = look;
            this.halvings = halvings;
        }

        void start() {
            Library.QUEUE.execute(this);
        }

        @Override public void run() {
            if (reader != this) {
                return;
            }
            Bitmap result = null;
            boolean pictured = false;
            try {
                File file = library.file(book, book.pages.get(page));
                if (DocumentStore.exists(file)) {
                    Document d = DocumentStore.load(file);
                    pictured = d.showsPicture();
                    Bitmap flat = d.flatten(look);
                    d.recycle();
                    result = shrink(flat);
                }
            } catch (IOException e) {
                Log.e(TAG, "cannot play page " + page, e);
            } catch (OutOfMemoryError e) {
                Log.e(TAG, "no memory to play page " + page, e);     // the small picture stays
            }
            final Bitmap found = result;
            final boolean hasPicture = pictured;
            final int index = page;
            handler.post(new Runnable() {
                @Override public void run() {
                    if (reader != Reader.this) {
                        return;
                    }
                    sharp[index] = found;
                    ready = index + 1;
                    pictures |= hasPicture;
                    pictureButton.setVisibility(pictures ? View.VISIBLE : View.GONE);
                    show();
                }
            });
            if (++page < book.pages.size()) {
                start();
            }
        }

        private Bitmap shrink(Bitmap b) {
            for (int i = 0; i < halvings; i++) {
                Bitmap half = Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true);
                b.recycle();
                b = half;
            }
            // Half the memory of a drawing: enough colours for a quick look.
            Bitmap result = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.RGB_565);
            new Canvas(result).drawBitmap(b, 0, 0, new Paint(Paint.DITHER_FLAG));
            b.recycle();
            return result;
        }
    }

    // ----- life cycle -----

    @Override protected void onPause() {
        if (book != null) {
            setPlaying(false);
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        reader = null;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            Theme.goFullScreen(this);
        }
    }
}
