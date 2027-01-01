package com.terry.sketchpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.terry.sketchpad.engine.Brush;
import com.terry.sketchpad.engine.BrushBox;
import com.terry.sketchpad.engine.CutShape;
import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.DrawingEngine;
import com.terry.sketchpad.engine.Effect;
import com.terry.sketchpad.engine.EffectWorker;
import com.terry.sketchpad.engine.Effects;
import com.terry.sketchpad.engine.GapFiller;
import com.terry.sketchpad.engine.Layer;
import com.terry.sketchpad.storage.DocumentStore;
import com.terry.sketchpad.storage.FilmSaver;
import com.terry.sketchpad.storage.Library;
import com.terry.sketchpad.storage.PictureExporter;
import com.terry.sketchpad.storage.PictureImporter;
import com.terry.sketchpad.ui.AnimationBar;
import com.terry.sketchpad.ui.Ask;
import com.terry.sketchpad.ui.BrushPanel;
import com.terry.sketchpad.ui.ColorPanel;
import com.terry.sketchpad.ui.EffectPanel;
import com.terry.sketchpad.ui.IconButton;
import com.terry.sketchpad.ui.IconButton.Icon;
import com.terry.sketchpad.ui.LayerPanel;
import com.terry.sketchpad.ui.ModeBar;
import com.terry.sketchpad.ui.Panels;
import com.terry.sketchpad.ui.ShapePanel;
import com.terry.sketchpad.ui.SketchView;
import com.terry.sketchpad.ui.Theme;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/** The sketchbook: page, toolbar and autosave. Needs no PC and no network. */
public final class MainActivity extends Activity implements SketchView.Listener {
    private static final String TAG = "Sketchbook";
    private static final long AUTOSAVE_AFTER_MS = 2500;
    private static final long PRESS_MS = 700;
    private static final int BUTTONS = 14;
    private static final int GALLERY = 1, IMPORT = 2;

    private final Handler handler = new Handler();
    private final Runnable autosave = new Runnable() {
        @Override public void run() {
            save();
        }
    };

    private DrawingEngine engine;
    private SketchView page;
    private FrameLayout root;
    private LinearLayout toolbar;
    private View showHandle;
    private View besideTools, besideHandle; // the gaps round them, where a missed tap must not draw
    private int controlFinger = -1;         // the pointer ID of the finger on a button
    private long controlTouchedAt;
    private View panel;
    private Icon panelOwner;
    private BrushPanel brushPanel;
    private LayerPanel layerPanel;
    private IconButton brush, eraser, shapes, size, color, undo, redo;
    private IconButton film;
    private AnimationBar animation;         // null while its strip is not shown
    private boolean colorUsed;
    private Library library;
    private Library.Book book;
    private String pageName;
    private File file;                      // of the open page; null if it must not be saved
    private int savedChanges;
    private volatile boolean saveFailed;
    private View modeBar;                   // shown while placing a picture or cutting out
    private Bitmap importing;
    private EffectWorker effectWorker;      // while an effect is being tried out
    private Bitmap effectShown;
    private int cutLayer;
    private Runnable cancelMode;            // what "Cancel" and the back key do; null just to leave
    private Matrix pieceHome;               // where the collage piece being cut belongs, or null
    private int ghostTicket;                // so that only the last request for a faint page counts

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        library = library(this);
        Library.waitForQueue();     // saves from an earlier copy of this screen
        try {
            library.adopt(new File(getFilesDir(), "current.sketch"));
        } catch (IOException e) {
            Log.e(TAG, "cannot move the old drawing", e);
        }
        engine = new DrawingEngine(Document.blank(), restoreBrushes());
        engine.shapes.restore(preferences().getString("shapes", "{}"));
        engine.close();
        load();

        root = new FrameLayout(this);
        page = new SketchView(this, engine, this);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        buildToolbar();
        setContentView(root);
        updateButtons();
        setToolbarShown(preferences().getBoolean("toolbar", true));
        showPageBefore();
        showAnimation(preferences().getBoolean("animation", false));
    }

    static Library library(Context c) {
        return new Library(new File(c.getFilesDir(), "books"));
    }

    // ----- pages -----

    /** Opens the page last worked on. The engine must have let go of the one before. */
    private void load() {
        file = null;
        try {
            book = library.current();
            pageName = book.open;
            File f = library.file(book, pageName);
            Document d;
            try {
                d = DocumentStore.exists(f) ? DocumentStore.load(f) : Document.blank();
            } catch (IOException e) {
                Log.e(TAG, "cannot open the page", e);
                f.renameTo(new File(f.getParentFile(), "unreadable-" + System.currentTimeMillis() + ".damaged"));
                toast("This page could not be opened, so it is empty now. The old file was kept.");
                d = Document.blank();
            }
            engine.setDocument(d);
            file = f;
            boolean pictured = DocumentStore.thumbnailOf(f).exists() || !DocumentStore.exists(f);
            savedChanges = pictured ? engine.changes() : -1;
        } catch (IOException e) {
            Log.e(TAG, "cannot read the sketchbooks", e);
            toast("The sketchbook could not be opened: " + e.getMessage());
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "no memory to open the page", e);
            toast("There is not enough memory to open this page. Close other apps and try again.");
        }
    }

    /** Saves the open page; returns false if that is not possible now. */
    private boolean saveNow() {
        page.endTouch();
        save();
        Library.waitForQueue();
        if (file != null && (savedChanges != engine.changes() || saveFailed)) {
            saveFailed = false;
            savedChanges = -1;
            toast("This page could not be saved, so it stays open. Is the tablet's storage full?");
            return false;
        }
        return true;
    }

    private void openPage(String bookId, String name) {
        closePanel();
        if (!saveNow()) {
            return;
        }
        handler.removeCallbacks(autosave);
        try {
            library.open(bookId, name);
        } catch (IOException e) {
            Log.e(TAG, "cannot change the page", e);
            toast("The page could not be opened: " + e.getMessage());
            return;
        }
        engine.close();
        load();
        page.documentChanged();
        updateButtons();
        showPageBefore();
    }

    /** Puts the page before faintly behind this one, or takes it away, as the user wishes. */
    private void showPageBefore() {
        final int ticket = ++ghostTicket;
        engine.setGhost(null);
        page.invalidate();
        int at = book == null ? -1 : book.pages.indexOf(pageName);
        final File before = at > 0 && preferences().getBoolean("ghost", false)
                ? library.file(book, book.pages.get(at - 1)) : null;
        final File after = at >= 0 && at < book.pages.size() - 1 && preferences().getBoolean("ghostAfter", false)
                ? library.file(book, book.pages.get(at + 1)) : null;
        updateAnimation();
        if (before == null && after == null) {
            return;
        }
        Library.QUEUE.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                boolean memory = true;
                try {
                    for (File f : new File[]{after, before}) {
                        if (f != null && DocumentStore.exists(f)) {
                            Document d = DocumentStore.load(f);
                            b = b == null ? d.sheet() : b;
                            DrawingEngine.addGhost(b, d, f == after);
                            d.recycle();
                        }
                    }
                } catch (IOException e) {
                    Log.e(TAG, "cannot show the page before", e);
                } catch (OutOfMemoryError e) {
                    Log.e(TAG, "no memory to show the page before", e);
                    memory = false;
                }
                final Bitmap found = b;
                final boolean enough = memory;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (ticket == ghostTicket && !isFinishing()) {
                            engine.setGhost(found);
                            page.invalidate();
                            if (!enough) {
                                toast("There is not enough memory to show the page before.");
                            }
                        } else if (found != null) {
                            found.recycle();
                        }
                    }
                });
            }
        });
    }

    // ----- animating -----

    private void showAnimation(boolean on) {
        if (animation != null) {
            root.removeView(animation.view());
            animation = null;
        }
        if (on && book != null) {
            animation = new AnimationBar(this, library, new AnimationBar.Listener() {
                @Override public void onAction(AnimationBar.Action action) {
                    animate(action);
                }

                @Override public void onFrame(int index) {
                    openPage(book.id, book.pages.get(index));
                }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, Theme.dp(this, AnimationBar.HEIGHT),
                    Gravity.BOTTOM);
            lp.leftMargin = Theme.dp(this, 78);         // beside the toolbar
            lp.rightMargin = Theme.dp(this, 6);
            root.addView(animation.view(), lp);
        }
        preferences().edit().putBoolean("animation", on).apply();
        film.setChosen(animation != null);
        placePage();
        updateAnimation();
    }

    /** The page makes room for the strip, so that nothing is hidden under it. */
    private void placePage() {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) page.getLayoutParams();
        boolean shown = animation != null && modeBar == null;
        int margin = shown ? Theme.dp(this, AnimationBar.HEIGHT) : 0;
        if (animation != null) {
            animation.view().setVisibility(shown ? View.VISIBLE : View.GONE);
        }
        if (lp.bottomMargin != margin) {
            lp.bottomMargin = margin;
            page.setLayoutParams(lp);
        }
    }

    private void updateAnimation() {
        if (animation != null && book != null) {
            boolean before = preferences().getBoolean("ghost", false);
            boolean after = preferences().getBoolean("ghostAfter", false);
            animation.show(book, Math.max(0, book.pages.indexOf(pageName)),
                    before && after ? "both sides" : before ? "before" : after ? "after" : "none");
        }
    }

    private void animate(AnimationBar.Action action) {
        closePanel();
        page.endTouch();
        switch (action) {
            case PLAY:
                play();
                break;
            case COPY:
                openNew(new MakePage() {
                    @Override public String make() throws IOException {
                        return library.duplicatePage(book.id, pageName);
                    }
                });
                break;
            case EMPTY:
                openNew(new MakePage() {
                    @Override public String make() throws IOException {
                        return library.addPage(book.id, pageName);
                    }
                });
                break;
            case DELETE:
                Ask.sure(this, "Delete frame " + (book.pages.indexOf(pageName) + 1) + "? This cannot be undone.",
                        "Delete", new Runnable() {
                    @Override public void run() {
                        deleteFrame();
                    }
                });
                break;
            case EARLIER:
                changeBook(new ChangeBook() {
                    @Override public void change() throws IOException {
                        library.movePage(book.id, pageName, -1);
                    }
                });
                break;
            case LATER:
                changeBook(new ChangeBook() {
                    @Override public void change() throws IOException {
                        library.movePage(book.id, pageName, 1);
                    }
                });
                break;
            case HOLD:
                askHold();
                break;
            case FAINT:
                boolean before = preferences().getBoolean("ghost", false);
                boolean after = preferences().getBoolean("ghostAfter", false);
                // None, before, both, after, and round again.
                preferences().edit().putBoolean("ghost", before ? !after : !after)
                        .putBoolean("ghostAfter", before).apply();
                showPageBefore();
                break;
            case SAVE:
                askFilm();
                break;
            default:
                showAnimation(false);
                break;
        }
    }

    private interface ChangeBook {
        void change() throws IOException;
    }

    /** For changes to the order or timing of the pages, while the same one stays open. */
    private void changeBook(ChangeBook change) {
        try {
            change.change();
            for (Library.Book b : library.books()) {
                book = b.id.equals(book.id) ? b : book;
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot change the sketchbook", e);
            toast("That could not be saved: " + e.getMessage());
        }
        showPageBefore();
    }

    private void deleteFrame() {
        if (!saveNow()) {
            return;
        }
        final String gone = pageName;
        try {
            library.deletePage(book.id, gone);
            openPage(book.id, library.current().open);
        } catch (IOException e) {
            Log.e(TAG, "cannot delete the page", e);
            toast("The frame could not be deleted: " + e.getMessage());
        }
    }

    private void askHold() {
        final int[] frames = {1, 2, 3, 4, 6, 8, 12, 24};
        String[] names = new String[frames.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = frames[i] == 1 ? "1: as long as the others" : frames[i] + " times as long";
        }
        Ask.choice(this, "How long should this frame stay?", names, new Ask.OnChoice() {
            @Override public void onChoice(final int which) {
                changeBook(new ChangeBook() {
                    @Override public void change() throws IOException {
                        library.setHold(book.id, pageName, frames[which]);
                    }
                });
            }
        });
    }

    private void askFilm() {
        if (book.pages.size() < 2) {
            toast("There is only one frame. Add another one first.");
            return;
        }
        final int speed = PlayActivity.perSecond(this);
        Ask.choice(this, "Save the film as a GIF, at " + speed + " frames a second", new String[]{
                "Small, quick to send", "Large, as sharp as the page", "Small, without imported pictures",
                "Large, without imported pictures"}, new Ask.OnChoice() {
            @Override public void onChoice(int which) {
                if (saveNow()) {
                    toast("Saving " + book.pages.size() + " frames. This can take a while; you can go on drawing.");
                    new FilmSaver(MainActivity.this, library, book, which < 2 ? Document.Look.AS_SHOWN
                            : Document.Look.DRAWING, which % 2 == 1, speed,
                            preferences().getBoolean("bounce", false)).start();
                }
            }
        });
    }

    private void play() {
        closePanel();
        if (book.pages.size() < 2) {
            toast("There is only one page. Add or duplicate a page first.");
        } else if (saveNow()) {
            startActivityForResult(new Intent(this, PlayActivity.class).putExtra(GalleryActivity.BOOK, book.id)
                    .putExtra(GalleryActivity.PAGE, pageName), GALLERY);
        }
    }

    private interface MakePage {
        String make() throws IOException;
    }

    private boolean addEmptyPage() {
        return openNew(new MakePage() {
            @Override public String make() throws IOException {
                return library.addPage(book.id, pageName);
            }
        });
    }

    private boolean openNew(MakePage maker) {
        closePanel();
        if (!saveNow()) {
            return false;
        }
        try {
            String old = pageName;
            openPage(book.id, maker.make());
            return !pageName.equals(old);
        } catch (IOException e) {
            Log.e(TAG, "cannot add a page", e);
            toast("No page could be added: " + e.getMessage());
            return false;
        }
    }

    private View pagesPanel() {
        LinearLayout p = Panels.menu(this, book == null ? "Pages" : book.name);
        if (book != null) {
            final int at = book.pages.indexOf(pageName);
            p.addView(Theme.text(this, "Page " + (at + 1) + " of " + book.pages.size(), 16, Theme.SOFT));
            LinearLayout turn = new LinearLayout(this);
            turnButton(turn, "Page before", at - 1);
            turnButton(turn, "Next page", at + 1);
            p.addView(turn, new LinearLayout.LayoutParams(Theme.dp(this, 320), -2));
            Panels.addAction(p, "New page", "After this one", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    addEmptyPage();
                }
            });
            Panels.addAction(p, "Duplicate page", "Same layers, to change a little", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    openNew(new MakePage() {
                        @Override public String make() throws IOException {
                            return library.duplicatePage(book.id, pageName);
                        }
                    });
                }
            });
            final boolean ghost = preferences().getBoolean("ghost", false);
            Panels.addAction(p, ghost ? "Hide the page before" : "Show the page before",
                    ghost ? "It is shown faintly in blue" : "Faintly in blue, behind this one", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    preferences().edit().putBoolean("ghost", !ghost).apply();
                    closePanel();
                    showPageBefore();
                    if (!ghost && book.pages.indexOf(pageName) == 0) {
                        toast("This is the first page. You will see it behind page 2.");
                    }
                }
            });
            Panels.addAction(p, "Play the pages", "One after the other, like a film", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    play();
                }
            });
        }
        Panels.addAction(p, "All pages and sketchbooks", "Look, sort, rename, delete", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                if (saveNow()) {
                    startActivityForResult(new Intent(MainActivity.this, GalleryActivity.class)
                            .putExtra(GalleryActivity.BOOK, book == null ? null : book.id)
                            .putExtra(GalleryActivity.PAGE, pageName), GALLERY);
                }
            }
        });
        return p;
    }

    private void turnButton(LinearLayout row, String name, final int to) {
        View b = Theme.smallButton(this, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                openPage(book.id, book.pages.get(to));
                openPanel(Icon.BOOK, pagesPanel());     // to turn on without opening it again
            }
        });
        Theme.setUsable(b, to >= 0 && to < book.pages.size());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.setMargins(0, Theme.dp(this, 8), Theme.dp(this, 6), Theme.dp(this, 8));
        row.addView(b, lp);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == GALLERY) {
            boolean chosen = result == RESULT_OK && data != null;
            String bookId = chosen ? data.getStringExtra(GalleryActivity.BOOK) : book == null ? "" : book.id;
            String name = chosen ? data.getStringExtra(GalleryActivity.PAGE) : pageName;
            Library.waitForQueue();
            try {
                Library.Book found = null;
                for (Library.Book b : library.books()) {
                    found = b.id.equals(bookId) && b.pages.contains(name) ? b : found;
                }
                if (found != null && name.equals(pageName) && bookId.equals(book.id)) {
                    book = found;                       // still here; perhaps renamed or moved
                    showPageBefore();
                } else {
                    Library.Book b = found != null ? found : library.current();
                    openPage(b.id, found != null ? name : b.open);
                }
            } catch (IOException e) {
                Log.e(TAG, "after the gallery", e);
                toast("The sketchbooks could not be read: " + e.getMessage());
            }
        } else if (request == IMPORT && result == RESULT_OK && data != null && data.getData() != null) {
            readPicture(data.getData());
        }
    }

    // ----- tracing: importing a picture and cutting out of it -----

    /** @param piece for a collage, otherwise to trace. Kept in the settings, because Android may
     *               close this screen to make room for the app that shows the pictures. */
    private void choosePicture(boolean piece) {
        if (piece && noRoom()) {
            return;
        }
        preferences().edit().putBoolean("importPiece", piece).apply();
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Choose a picture"), IMPORT);
        } catch (ActivityNotFoundException e) {
            toast("This tablet has no app for choosing pictures.");
        }
    }

    private void readPicture(final Uri source) {
        toast("Opening the picture...");
        Library.QUEUE.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                String problem = null;
                try {
                    b = PictureImporter.read(MainActivity.this, source);
                } catch (IOException e) {
                    Log.e(TAG, "import failed", e);
                    problem = "Not imported: " + e.getMessage();
                }
                final Bitmap found = b;
                final String message = problem;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (found == null) {
                            toast(message);
                        } else if (!isFinishing()) {
                            if (preferences().getBoolean("importPiece", false)) {
                                placePiece(found);
                            } else {
                                placePicture(found);
                            }
                        }
                    }
                });
            }
        });
    }

    private void placePicture(Bitmap b) {
        endMode();
        importing = b;
        page.startPlacing(b, true);
        ModeBar bar = new ModeBar(this, "Slide the picture into place. Pinch to change its size.");
        bar.add("Turn", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                page.turnPlaced();
            }
        });
        bar.add("Cancel", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                endMode();
            }
        });
        bar.add("Use it", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean added = engine.addPicture(importing, page.placement());
                endMode();
                if (added) {
                    onDrawingChanged();
                    toast("Draw over it. The picture is locked; Layers makes it fainter, stronger or hidden.");
                } else {
                    toast("There is no room for another layer. Merge or delete one first.");
                }
            }
        });
        beginMode(bar);
    }

    private boolean noRoom() {
        if (engine.document().layers.size() < engine.maxLayers()) {
            return false;
        }
        toast("There is no room for another layer. Merge or delete one first.");
        return true;
    }

    private static final String HOLD_ADVICE = "One finger moves it. Two fingers turn and resize it.";

    private ModeBar holdingBar() {
        ModeBar bar = new ModeBar(this, HOLD_ADVICE);
        bar.add("Turn", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                page.turnPlaced();
            }
        });
        bar.add("Mirror", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                page.mirrorPlaced();
            }
        });
        bar.add("Cancel", false, cancelButton);
        return bar;
    }

    private final View.OnClickListener cancelButton = new View.OnClickListener() {
        @Override public void onClick(View v) {
            cancelMode();
        }
    };

    private void cancelMode() {
        Runnable action = cancelMode;
        endMode();
        if (action != null) {
            action.run();
        }
    }

    /** A picture for a collage: at full strength, in front of everything, on a layer of its own. */
    private void placePiece(Bitmap b) {
        endMode();
        importing = b;
        page.startPlacing(b, false);
        ModeBar bar = holdingBar();
        bar.add("Cut a shape", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ask.choice(MainActivity.this, "Which shape?", CutShape.labels(), new Ask.OnChoice() {
                    @Override public void onChoice(int which) {
                        cutPiece(CutShape.values()[which]);
                    }
                });
            }
        });
        bar.add("Use it, add another", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (usePiece()) {
                    choosePicture(true);
                }
            }
        });
        bar.add("Use it", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (usePiece()) {
                    toast("It has its own layer. To change it later: Layers > Move, turn or resize.");
                }
            }
        });
        beginMode(bar);
    }

    private boolean usePiece() {
        boolean added = engine.addPiece(importing, page.placement());
        endMode();
        if (added) {
            onDrawingChanged();
        } else {
            toast("There is no room for another layer. Merge or delete one first.");
        }
        return added;
    }

    /**
     * Cuts the picture while it is as large as the page, so that it stays sharp.
     * Afterwards it goes back to the size and place it had.
     */
    private void cutPiece(CutShape shape) {
        if (importing == null) {
            return;
        }
        Document d = engine.document();
        float w = importing.getWidth(), h = importing.getHeight(), scale = Math.min(d.width / w, d.height / h);
        Matrix large = new Matrix(), home = new Matrix();
        large.setScale(scale, scale);
        large.postTranslate((d.width - w * scale) / 2, (d.height - h * scale) / 2);
        large.invert(home);
        home.postConcat(page.placement());
        if (!engine.addPiece(importing, large)) {
            toast("There is no room for another layer. Merge or delete one first.");
            return;
        }
        endMode();
        onDrawingChanged();
        startCutting(d.active, shape, home);
    }

    /** @param steps how many steps for undo the piece has taken so far */
    private void placeCutPiece(int index, Matrix home, final int steps) {
        startMoving(engine.document().layers.get(index), home, true);
        cancelMode = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < steps; i++) {
                    engine.undo();
                }
                page.invalidate();
                onDrawingChanged();
            }
        };
    }

    /** @param collage offers to go on with the next picture */
    private void startMoving(final Layer layer, Matrix at, boolean collage) {
        closePanel();
        if (layer.locked && !layer.picture) {
            onLayerClosed();
            return;
        }
        if (!page.startMoving(layer)) {
            toast("There is nothing on this layer yet.");
            return;
        }
        page.setPlacement(at);
        ModeBar bar = holdingBar();
        if (collage) {
            bar.add("Use it, add another", false, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (useMoved(layer)) {
                        choosePicture(true);
                    }
                }
            });
        }
        bar.add("Use it", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                useMoved(layer);
            }
        });
        beginMode(bar);
    }

    private boolean useMoved(Layer layer) {
        Matrix place = page.placement();
        endMode();
        if (place.isIdentity()) {
            return true;
        }
        boolean done = engine.transformLayer(layer, place);
        if (done) {
            onDrawingChanged();
        } else {
            toast("There is not enough memory for that. Merge or delete a layer first.");
        }
        return done;
    }

    // ----- effects -----

    private View effectPanel() {
        final Layer layer = engine.effectTarget();
        return Panels.scrolling(new EffectPanel(this, layer, engine.brushes.color(), new EffectPanel.Listener() {
            @Override public void onEffect(Effect effect) {
                startEffect(effect, layer);
            }
        }).view());
    }

    private void startEffect(final Effect effect, final Layer layer) {
        closePanel();
        if (!layer.visible || layer.locked && !layer.picture) {
            toast("The layer \"" + layer.name + "\" is " + (layer.visible ? "locked" : "hidden")
                    + ". Choose another one in Layers.");
            return;
        }
        if (Effects.used(layer.bitmap).isEmpty()) {
            toast("There is nothing on this layer yet. Draw something, or choose another one in Layers.");
            return;
        }
        final boolean[] whole = {false}, use = {false};     // the finished one is there; waiting for it
        final Matrix half = new Matrix();
        half.setScale(2, 2);
        final TextView[] ok = new TextView[1];
        final EffectWorker worker = new EffectWorker(layer.bitmap, effect, engine.brushes.color(), handler,
                new EffectWorker.Listener() {
            @Override public void onEffect(Bitmap result, boolean full) {
                if (effectShown != null) {
                    effectShown.recycle();
                }
                effectShown = result;
                whole[0] = full;
                engine.setPreview(layer, result, full ? new Matrix() : half, !full);
                page.invalidate();
                if (full && use[0]) {
                    useEffect(layer);
                }
            }

            @Override public void onNoMemory() {
                endMode();
                toast("There is not enough memory for this effect. Merge or delete a layer first.");
            }
        });
        ModeBar bar = new ModeBar(this, "On the layer \"" + layer.name + "\"."
                + (effect.usesColor() ? " It takes the brush colour." : "")
                + (effect.isBehind() ? " It shows around the edges." : ""));
        if (effect.hasStrength()) {
            bar.slider(effect.label, effect.start, new Panels.OnSlide() {
                @Override public void onSlide(float position) {
                    whole[0] = use[0] = false;
                    ok[0].setText("Use it");
                    worker.show(position);
                }

                @Override public String describe(float position) {
                    return Math.round(position * 100) + "%";
                }
            });
        }
        bar.add("Cancel", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                endMode();
            }
        });
        ok[0] = bar.add("Use it", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (whole[0]) {
                    useEffect(layer);
                } else {
                    use[0] = true;
                    ok[0].setText("One moment...");
                }
            }
        });
        beginMode(bar);
        effectWorker = worker;
        page.setWatching(true);
        worker.start();
        worker.show(Math.max(0, effect.start));
    }

    private void useEffect(Layer layer) {
        boolean done = engine.replacePixels(layer, effectShown);
        endMode();
        onDrawingChanged();
        if (!done) {
            toast("There is not enough memory for this effect. Merge or delete a layer first.");
        }
    }

    // ----- cutting out -----

    private static String adviceFor(CutShape shape) {
        return shape == CutShape.FREE ? "Draw a loop round the figure. More loops add to it. Two fingers zoom."
                : "Put the pen in the middle and pull outwards. Two fingers zoom.";
    }

    /** @param home for a collage piece: where it goes afterwards. Otherwise null. */
    private void startCutting(final int layer, final CutShape shape, final Matrix home) {
        closePanel();
        // Only something traced always ends up as two layers.
        if (engine.document().layers.get(layer).picture && noRoom()) {
            return;
        }
        try {
            page.startCutting(engine.document().layers.get(layer));
        } catch (OutOfMemoryError e) {
            toast("There is not enough memory for that. Merge or delete a layer first.");
            return;
        }
        cutLayer = layer;
        page.setCutShape(shape);
        final ModeBar bar = new ModeBar(this, adviceFor(shape));
        final TextView[] kind = new TextView[2];
        kind[1] = bar.add("Shape: " + shape.label, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ask.choice(MainActivity.this, "Which shape?", CutShape.labels(), new Ask.OnChoice() {
                    @Override public void onChoice(int which) {
                        CutShape chosen = CutShape.values()[which];
                        page.setCutShape(chosen);
                        bar.setAdvice(adviceFor(chosen));
                        kind[1].setText("Shape: " + chosen.label);
                    }
                });
            }
        });
        kind[0] = bar.add("Adds", false, new View.OnClickListener() {
            private boolean adds = true;

            @Override public void onClick(View v) {
                adds = !adds;
                page.setCutAdds(adds);
                kind[0].setText(adds ? "Adds" : "Takes away");
            }
        });
        bar.add("Clear", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                page.clearCut();
            }
        });
        bar.add("Cancel", false, cancelButton);
        bar.add(engine.document().layers.get(layer).picture ? "Take it out" : "Cut", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                askWhatStays();
            }
        });
        beginMode(bar);
        pieceHome = home;
        if (home != null) {
            cancelMode = new Runnable() {
                @Override public void run() {
                    placeCutPiece(layer, home, 1);
                }
            };
        }
    }

    private void askWhatStays() {
        if (!page.hasCut()) {
            toast("First draw the shape to cut.");
        } else if (!engine.document().layers.get(cutLayer).picture) {
            askWhatToKeep();
        } else {
            Ask.choice(this, "What should be left behind it?", new String[]{
                    "Fill it in from the surroundings", "Leave a gap"}, new Ask.OnChoice() {
                @Override public void onChoice(int which) {
                    if (which == 0) {
                        fillGap();
                    } else {
                        finishCut(null);
                    }
                }
            });
        }
    }

    private void askWhatToKeep() {
        if (engine.document().layers.get(cutLayer).locked) {
            if (!noRoom()) {
                finishCut(null);        // leaves everything there, only on two layers
            }
            return;
        }
        String[] names = {"Keep only the shape", "Cut a hole, and keep the rest", "Keep both, on two layers"};
        Ask.choice(this, "What should stay?", pieceHome == null ? names
                : new String[]{names[0], names[1]}, new Ask.OnChoice() {
            @Override public void onChoice(int which) {
                if (which < 2) {
                    cutWithScissors(which == 0);
                } else if (!noRoom()) {
                    finishCut(null);
                }
            }
        });
    }

    private void cutWithScissors(boolean inside) {
        int index = cutLayer;
        Matrix home = pieceHome;
        if (!engine.cutLayer(index, page.cutMask(), inside)) {
            toast("There is not enough memory for that. Merge or delete a layer first.");
            return;
        }
        if (Effects.used(engine.document().layers.get(index).bitmap).isEmpty()) {
            engine.undo();
            toast("Nothing would be left. Draw the shape on the picture.");
            return;
        }
        endMode();
        page.invalidate();
        onDrawingChanged();
        if (home != null) {
            placeCutPiece(index, home, 2);
        }
    }

    private void fillGap() {
        final Layer layer = engine.document().layers.get(cutLayer);
        final Bitmap mask = page.cutMask();
        final AtomicBoolean stop = new AtomicBoolean();
        final ProgressDialog wait = new ProgressDialog(this);
        wait.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        wait.setMessage("Filling in the gap...");
        wait.setProgressNumberFormat(null);
        wait.setCanceledOnTouchOutside(false);
        wait.setButton(DialogInterface.BUTTON_NEGATIVE, "Stop", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                d.cancel();
            }
        });
        wait.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) {
                stop.set(true);
            }
        });
        wait.show();
        new Thread("fill-gap") {
            @Override public void run() {
                Bitmap result = null;
                boolean memory = true;
                try {
                    result = withoutFigure(layer.bitmap, mask, new GapFiller.Progress() {
                        @Override public boolean at(float done) {
                            wait.setProgress(Math.round(done * 100));       // may be called from any thread
                            return !stop.get();
                        }
                    });
                } catch (OutOfMemoryError e) {
                    Log.e(TAG, "no memory to fill the gap", e);
                    memory = false;
                }
                final Bitmap behind = result;
                final boolean enough = memory;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        wait.dismiss();
                        if (behind != null && !stop.get()) {
                            finishCut(behind);
                        } else if (!enough) {
                            toast("There is not enough memory to fill it in. Leave a gap instead.");
                        }
                    }
                });
            }
        }.start();
    }

    /** The layer with its figure replaced by what is around it, or null if given up. */
    private static Bitmap withoutFigure(Bitmap from, Bitmap mask, GapFiller.Progress progress) {
        int w = from.getWidth(), h = from.getHeight(), row = mask.getRowBytes();
        ByteBuffer alpha = ByteBuffer.allocate(row * h);
        mask.copyPixelsToBuffer(alpha);
        boolean[] gap = new boolean[w * h];
        for (int i = 0; i < gap.length; i++) {
            gap[i] = alpha.get(i / w * row + i % w) != 0;
        }
        GapFiller.grow(gap, w, h, 4);
        int[] pixels = new int[w * h];
        from.getPixels(pixels, 0, w, 0, 0, w, h);
        if (!GapFiller.fill(pixels, w, h, gap, progress)) {
            return null;
        }
        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        result.setPixels(pixels, 0, w, 0, 0, w, h);
        return result;
    }

    private void finishCut(Bitmap behind) {
        boolean picture = engine.document().layers.get(cutLayer).picture;
        boolean done = engine.cutOut(cutLayer, page.cutMask(), behind);
        endMode();
        onDrawingChanged();
        toast(!done ? "There is not enough memory for that. Merge or delete a layer first."
                : picture ? "Done. The figure is kept on the hidden layer \"Cut-out\"."
                : "Done. The figure is on its own layer, \"Cut-out\".");
    }

    private void beginMode(ModeBar bar) {
        closePanel();
        toolbar.setVisibility(View.GONE);
        showHandle.setVisibility(View.GONE);
        besideTools.setVisibility(View.GONE);
        besideHandle.setVisibility(View.GONE);
        modeBar = bar.view();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = Theme.dp(this, 8);
        root.addView(modeBar, lp);
        placePage();
    }

    private void endMode() {
        if (modeBar != null) {
            root.removeView(modeBar);
            modeBar = null;
            cancelMode = null;
            pieceHome = null;
            if (effectWorker != null) {
                effectWorker.finish();
                effectWorker = null;
                engine.setPreview(null, null, new Matrix(), false);
                page.setWatching(false);
                if (effectShown != null) {
                    effectShown.recycle();
                    effectShown = null;
                }
            }
            page.stopPlacing();
            page.stopCutting();
            if (importing != null) {
                importing.recycle();
                importing = null;
            }
            setToolbarShown(preferences().getBoolean("toolbar", true));
            placePage();
        }
    }

    private void buildToolbar() {
        toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.VERTICAL);
        toolbar.setBackground(Theme.rounded(this, 0xF01B2129, 14));
        toolbar.setClickable(true);
        brush = add(Icon.PEN, "Brush");
        eraser = add(Icon.ERASER, "Eraser");
        shapes = add(Icon.SHAPES, "Shapes");
        add(Icon.EFFECTS, "Effects");
        size = add(Icon.SIZE, "Size");
        color = add(Icon.COLOR, "Colour");
        add(Icon.LAYERS, "Layers");
        undo = add(Icon.UNDO, "Undo");
        redo = add(Icon.REDO, "Redo");
        add(Icon.FIT, "Show whole page");
        add(Icon.BOOK, "Pages");
        film = add(Icon.FILM, "Animation");
        add(Icon.MENU, "Menu");
        add(Icon.HIDE, "Hide toolbar");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        lp.leftMargin = Theme.dp(this, 6);
        besideTools = new View(this);
        besideTools.setClickable(true);
        besideTools.setSoundEffectsEnabled(false);
        root.addView(besideTools, new FrameLayout.LayoutParams(buttonSide() + Theme.dp(this, 14), -1, Gravity.LEFT));
        root.addView(toolbar, lp);

        View.OnClickListener show = new View.OnClickListener() {
            @Override public void onClick(View v) {
                setToolbarShown(true);
            }
        };
        besideHandle = new View(this);
        besideHandle.setOnClickListener(show);
        root.addView(besideHandle, new FrameLayout.LayoutParams(Theme.dp(this, 48), Theme.dp(this, 136),
                Gravity.LEFT | Gravity.CENTER_VERTICAL));
        showHandle = new IconButton(this, Icon.SHOW, "Show toolbar", show);
        showHandle.setBackground(Theme.rounded(this, 0x801B2129, 8));
        root.addView(showHandle, new FrameLayout.LayoutParams(Theme.dp(this, 32), Theme.dp(this, 80),
                Gravity.LEFT | Gravity.CENTER_VERTICAL));
    }

    private IconButton add(final Icon icon, String description) {
        IconButton b = new IconButton(this, icon, description, new View.OnClickListener() {
            @Override public void onClick(View v) {
                press(icon);
            }
        });
        int side = buttonSide();
        toolbar.addView(b, new LinearLayout.LayoutParams(side, side));
        return b;
    }

    private int buttonSide() {
        DisplayMetrics screen = new DisplayMetrics();       // all of it, since the system's bars are hidden
        getWindowManager().getDefaultDisplay().getRealMetrics(screen);
        int height = Math.min(screen.heightPixels, screen.widthPixels);
        return Math.min(Theme.dp(this, 64), (height - Theme.dp(this, 16)) / BUTTONS);
    }

    private void press(Icon icon) {
        page.endTouch();
        boolean wasOpen = panel != null && panelOwner == icon;
        closePanel();
        switch (icon) {
            case PEN:
                if (!engine.brushes.erasing() && !engine.shapes.active() && !wasOpen) {
                    openPanel(icon, brushPanel());      // second press on the same tool
                }
                engine.shapes.setActive(false);
                engine.brushes.choose(engine.brushes.paintTool());
                break;
            case ERASER:
                boolean already = engine.brushes.erasing();
                engine.brushes.choose(Brush.Tool.ERASER);
                engine.shapes.setActive(false);
                if (already && !wasOpen) {
                    openPanel(icon, brushPanel());
                }
                break;
            case SHAPES:
                engine.brushes.choose(engine.brushes.paintTool());
                engine.shapes.setActive(true);
                if (!wasOpen) {
                    openPanel(icon, new ShapePanel(this, engine.shapes, new ShapePanel.Listener() {
                        @Override public void onShapesChanged() {
                            page.invalidate();
                            updateButtons();
                            saveBrushes();
                        }
                    }).view());
                }
                break;
            case EFFECTS:
                if (!wasOpen) {
                    openPanel(icon, effectPanel());
                }
                break;
            case SIZE:
                if (!wasOpen) {
                    openPanel(icon, brushPanel());
                }
                break;
            case COLOR:
                if (!wasOpen) {
                    openPanel(icon, colorPanel());
                }
                break;
            case LAYERS:
                if (!wasOpen) {
                    openPanel(icon, layerPanel());
                }
                break;
            case UNDO:
                page.redraw(engine.undo());
                onDrawingChanged();
                break;
            case REDO:
                page.redraw(engine.redo());
                onDrawingChanged();
                break;
            case FIT:
                page.fit();
                break;
            case BOOK:
                if (!wasOpen) {
                    openPanel(icon, pagesPanel());
                }
                break;
            case FILM:
                showAnimation(animation == null);
                break;
            case MENU:
                if (!wasOpen) {
                    openPanel(icon, menuPanel());
                }
                break;
            case HIDE:
                setToolbarShown(false);
                break;
            default:
                break;
        }
        updateButtons();
    }

    private View brushPanel() {
        brushPanel = new BrushPanel(this, engine.brushes, page.zoom(), new BrushPanel.Listener() {
            @Override public void onBrushChanged() {
                updateButtons();
            }

            @Override public void onSavePreset() {
                Ask.name(MainActivity.this, "Name for this brush", engine.brushes.current().tool.label, new Ask.OnName() {
                    @Override public void onName(String name) {
                        if (!engine.brushes.addPreset(name)) {
                            toast("There are too many brushes. Delete one of your own first.");
                        }
                        brushPanel.rebuild();
                        saveBrushes();
                    }
                });
            }

            @Override public void onDeletePreset(final BrushBox.Preset preset) {
                new AlertDialog.Builder(MainActivity.this).setMessage("Delete \"" + preset.name + "\"?")
                        .setNegativeButton("Keep", null)
                        .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                engine.brushes.deletePreset(preset);
                                brushPanel.rebuild();
                                saveBrushes();
                            }
                        }).show();
            }
        });
        return brushPanel.view();
    }

    private View colorPanel() {
        return new ColorPanel(this, engine.brushes.color(), engine.brushes.recent(), new ColorPanel.Listener() {
            @Override public void onColor(int chosen) {
                engine.brushes.setColor(chosen);
                updateButtons();
            }

            @Override public void onPickFromPage() {
                closePanel();
                page.startPicking();
                toast("Touch the page to pick its colour.");
            }
        }).view();
    }

    private View layerPanel() {
        layerPanel = new LayerPanel(this, engine, new LayerPanel.Listener() {
            @Override public void onLayersChanged() {
                page.invalidate();
                onDrawingChanged();
            }

            @Override public void onRenameLayer() {
                Ask.name(MainActivity.this, "Name for this layer", engine.document().activeLayer().name, new Ask.OnName() {
                    @Override public void onName(String name) {
                        engine.renameLayer(name);
                        layerPanel.rebuild();
                        onDrawingChanged();
                    }
                });
            }

            @Override public void onSaveLayer() {
                closePanel();
                Layer layer = engine.document().activeLayer();
                export(layer.bitmap.copy(Bitmap.Config.ARGB_8888, false));
            }

            @Override public void onCutOut() {
                startCutting(engine.document().active, CutShape.FREE, null);
            }

            @Override public void onMoveLayer() {
                startMoving(engine.document().activeLayer(), new Matrix(), false);
            }

            @Override public void onMessage(String message) {
                toast(message);
            }
        });
        return layerPanel.view();
    }

    private View menuPanel() {
        LinearLayout menu = Panels.menu(this, "Sketchbook");
        if (book != null) {
            Panels.addAction(menu, "New picture", "This one is kept", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (addEmptyPage()) {
                        toast("A new page. Your other pictures are in the open book.");
                    }
                }
            });
        }
        Panels.addAction(menu, "Trace a picture", "Import one, faintly behind your drawing", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                choosePicture(false);
            }
        });
        Panels.addAction(menu, "Collage: add a picture", "Move, turn and resize it. Add as many as you like",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                choosePicture(true);
            }
        });
        Panels.addAction(menu, "Cut out a figure", "Take it out of the imported picture", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startCutting(engine.cutTarget(), CutShape.FREE, null);
            }
        });
        Panels.addAction(menu, "Save picture", "All of it, or only your drawing", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                savePicture();
            }
        });
        Panels.addAction(menu, "Clear layer", "Undo brings it back", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                if (engine.document().activeLayer().locked) {
                    onLayerClosed();
                }
                page.redraw(engine.clear());
                onDrawingChanged();
            }
        });
        Panels.addAction(menu, "Tablet mode", "Draw in a program on your PC", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                startActivity(new Intent(MainActivity.this, TabletActivity.class));
            }
        });
        Panels.addAction(menu, "Calibrate the stylus", "If lines do not start under its tip", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                startActivity(new Intent(MainActivity.this, CalibrationActivity.class));
            }
        });
        Panels.addAction(menu, "Touch test", "What this screen can sense", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                startActivity(new Intent(MainActivity.this, TouchTestActivity.class));
            }
        });
        Panels.addAction(menu, "Close Sketchbook", "Your drawing is saved", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                finish();
            }
        });
        return Panels.scrolling(menu);
    }

    private void openPanel(Icon owner, View content) {
        panel = content;
        panelOwner = owner;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        lp.leftMargin = toolbar.getRight() + Theme.dp(this, 8);
        root.addView(content, lp);
    }

    private void closePanel() {
        if (panel != null) {
            ((ViewGroup) panel.getParent()).removeView(panel);
            panel = null;
            panelOwner = null;
            brushPanel = null;
            layerPanel = null;
        }
    }

    private void setToolbarShown(boolean shown) {
        closePanel();
        toolbar.setVisibility(shown ? View.VISIBLE : View.GONE);
        showHandle.setVisibility(shown ? View.GONE : View.VISIBLE);
        besideTools.setVisibility(shown ? View.VISIBLE : View.GONE);
        besideHandle.setVisibility(shown ? View.GONE : View.VISIBLE);
        preferences().edit().putBoolean("toolbar", shown).apply();
    }

    private void updateButtons() {
        BrushBox b = engine.brushes;
        brush.setIcon(iconFor(b.paintTool()));
        brush.setChosen(!b.erasing() && !engine.shapes.active());
        shapes.setChosen(engine.shapes.active());
        shapes.setIcon(engine.shapes.active() ? ShapePanel.icon(engine.shapes.shape()) : Icon.SHAPES);
        eraser.setChosen(b.erasing());
        size.setDot(BrushPanel.toPosition(b.current().size()));
        color.setColor(b.color());
        undo.setEnabled(engine.canUndo());
        redo.setEnabled(engine.canRedo());
    }

    // ----- page events -----

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked(), i = e.getActionIndex();
        if (action == MotionEvent.ACTION_DOWN) {
            controlFinger = -1;
        }
        if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
                && isControl(e.getX(i), e.getY(i))) {
            controlFinger = e.getPointerId(i);
            controlTouchedAt = e.getEventTime();
            page.onControlTouched();
        } else if (action == MotionEvent.ACTION_POINTER_UP && e.getPointerId(i) == controlFinger) {
            controlFinger = -1;
        }
        return super.dispatchTouchEvent(e);
    }

    private boolean isControl(float x, float y) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v != page && v.getVisibility() == View.VISIBLE
                    && x >= v.getLeft() && x < v.getRight() && y >= v.getTop() && y < v.getBottom()) {
                return true;
            }
        }
        return false;
    }

    /** Only as long as a press takes: a thumb that rests on the toolbar must not stop the other hand. */
    @Override public boolean isUsingControls(long time) {
        return controlFinger >= 0 && time - controlTouchedAt < PRESS_MS;
    }

    @Override public boolean onTouchStarted() {
        boolean open = panel != null;
        closePanel();
        handler.removeCallbacks(autosave);
        return open;
    }

    @Override public void onStrokeStarted() {
        colorUsed |= !engine.brushes.erasing();
    }

    @Override public void onLayerClosed() {
        toast(engine.document().activeLayer().locked
                ? "This layer is locked. Choose another one, or unlock it, in Layers."
                : "This layer is hidden. Show it, or choose another one, in Layers.");
        handler.postDelayed(autosave, AUTOSAVE_AFTER_MS);      // the touch had put it off
    }

    @Override public void onColorPicked(int picked, boolean last) {
        engine.brushes.setColor(picked);
        updateButtons();
    }

    @Override public void onDrawingChanged() {
        if (colorUsed) {
            engine.brushes.colorUsed();
            colorUsed = false;
        }
        updateButtons();
        handler.removeCallbacks(autosave);
        handler.postDelayed(autosave, AUTOSAVE_AFTER_MS);
    }

    // ----- saving -----

    private void save() {
        handler.removeCallbacks(autosave);
        if (engine.isDrawing()) {
            handler.postDelayed(autosave, AUTOSAVE_AFTER_MS);
            return;
        }
        saveBrushes();      // here too, so that a crash does not lose them
        final int version = engine.changes();
        final File target = file;
        if (version == savedChanges || target == null) {
            return;
        }
        final DocumentStore.Snapshot copy;
        try {
            copy = new DocumentStore.Snapshot(engine.document());
        } catch (IOException e) {
            Log.e(TAG, "cannot describe the drawing", e);
            return;
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "no memory to save now; trying again shortly", e);
            handler.postDelayed(autosave, AUTOSAVE_AFTER_MS);
            return;
        }
        savedChanges = version;
        Library.QUEUE.execute(new Runnable() {
            @Override public void run() {
                try {
                    copy.write(target);
                    saveFailed = false;
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (animation != null) {
                                animation.refresh();
                            }
                        }
                    });
                } catch (final IOException e) {
                    Log.e(TAG, "autosave failed", e);
                    saveFailed = true;
                    handler.post(new Runnable() {
                        @Override public void run() {
                            savedChanges = -1;      // so that the next save tries again
                            toast("The drawing could not be saved: " + e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void savePicture() {
        Ask.look(this, engine.document().showsPicture(), new Ask.OnLook() {
            @Override public void onLook(Document.Look look) {
                try {
                    export(engine.document().flatten(look));
                } catch (OutOfMemoryError e) {
                    toast("Not enough memory to save a picture right now.");
                }
            }
        });
    }

    private void export(final Bitmap picture) {
        Library.QUEUE.execute(new Runnable() {
            @Override public void run() {
                String message;
                try {
                    message = "Saved: Pictures/Sketchbook/"
                            + PictureExporter.exportPng(MainActivity.this, picture).getName();
                } catch (IOException e) {
                    Log.e(TAG, "export failed", e);
                    message = "Not saved: " + e.getMessage();
                } finally {
                    picture.recycle();
                }
                final String result = message;
                handler.post(new Runnable() {
                    @Override public void run() {
                        toast(result);
                    }
                });
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
    }

    // ----- brush settings and life cycle -----

    private SharedPreferences preferences() {
        return getSharedPreferences("sketchbook", MODE_PRIVATE);
    }

    private BrushBox restoreBrushes() {
        SharedPreferences p = preferences();
        String saved = p.getString("brushes", null);
        if (saved != null) {
            return BrushBox.restore(saved);
        }
        BrushBox box = new BrushBox();              // carry over the settings of version 0.1
        box.current().setSize(p.getFloat("penSize", box.current().size()));
        box.setColor(p.getInt("color", box.color()));
        return box;
    }

    private void saveBrushes() {
        preferences().edit().putString("brushes", engine.brushes.save())
                .putString("shapes", engine.shapes.save()).apply();
    }

    private static Icon iconFor(Brush.Tool tool) {
        switch (tool) {
            case PENCIL: return Icon.PENCIL;
            case MARKER: return Icon.MARKER;
            case SOFT: return Icon.SOFT;
            default: return Icon.PEN;
        }
    }

    @Override protected void onPause() {
        page.endTouch();
        save();
        super.onPause();
    }

    @Override protected void onDestroy() {
        endMode();                  // stops the thread that works on an effect
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            Theme.goFullScreen(this);
        } else {
            page.endTouch();
        }
    }

    @Override public void onBackPressed() {
        if (modeBar != null) {
            cancelMode();
        } else if (panel != null) {
            closePanel();
        } else {
            super.onBackPressed();
        }
    }
}
