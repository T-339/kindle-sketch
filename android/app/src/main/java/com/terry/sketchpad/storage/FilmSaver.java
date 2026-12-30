package com.terry.sketchpad.storage;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.Effects;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Saves the pages of a sketchbook as one moving picture. One page per job, so that nothing has to wait long. */
public final class FilmSaver implements Runnable {
    private static final String TAG = "Sketchbook";
    private final Context context;
    private final Library library;
    private final Library.Book book;
    private final Document.Look look;
    private final boolean large, bounce;
    private final int perSecond;
    private final List<GifWriter.Frame> frames = new ArrayList<GifWriter.Frame>();

    /** @param bounce forwards and then backwards */
    public FilmSaver(Context context, Library library, Library.Book book, Document.Look look, boolean large,
                     int perSecond, boolean bounce) {
        this.context = context.getApplicationContext();
        this.library = library;
        this.book = book;
        this.look = look;
        this.large = large;
        this.perSecond = perSecond;
        this.bounce = bounce;
    }

    public void start() {
        Library.QUEUE.execute(this);
    }

    @Override public void run() {
        try {
            File file = library.file(book, book.pages.get(frames.size()));
            Document d = DocumentStore.exists(file) ? DocumentStore.load(file) : Document.blank();
            Bitmap picture = d.flatten(look);
            d.recycle();
            if (!large) {
                Bitmap small = Effects.shrink(picture, picture.getWidth() / 2, picture.getHeight() / 2);
                picture.recycle();
                picture = small;
            }
            frames.add(GifWriter.frame(picture));
            picture.recycle();
            if (frames.size() < book.pages.size()) {
                start();
            } else {
                tell("Saved: Pictures/Sketchbook/" + write().getName());
            }
        } catch (IOException e) {
            Log.e(TAG, "save film", e);
            tell("The film was not saved: " + e.getMessage());
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "save film", e);
            frames.clear();
            tell("The film was not saved: not enough memory. Try the small size.");
        }
    }

    private File write() throws IOException {
        File file = PictureExporter.newFile(book.name, ".gif");
        FileOutputStream target = new FileOutputStream(file);
        boolean done = false;
        try {
            BufferedOutputStream out = new BufferedOutputStream(target);
            GifWriter gif = new GifWriter(out);
            long units = 0, written = 0;
            for (int page : order(frames.size(), bounce)) {
                units += book.hold(book.pages.get(page));
                // Rounded on the whole, so that small errors do not add up.
                long until = Math.round(units * 100.0 / perSecond);
                gif.write(frames.get(page), (int) (until - written));
                written = until;
            }
            gif.finish();
            target.getFD().sync();
            done = true;
        } finally {
            target.close();
            if (!done) {
                file.delete();
            }
        }
        PictureExporter.announce(context, file, "image/gif");
        return file;
    }

    /** The pages of one round. Backwards leaves out both ends, which would otherwise show twice. */
    public static List<Integer> order(int pages, boolean bounce) {
        List<Integer> all = new ArrayList<Integer>();
        for (int i = 0; i < pages; i++) {
            all.add(i);
        }
        for (int i = pages - 2; i > 0 && bounce; i--) {
            all.add(i);
        }
        return all;
    }

    private void tell(final String message) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            }
        });
    }
}
