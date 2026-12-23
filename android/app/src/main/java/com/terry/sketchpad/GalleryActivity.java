package com.terry.sketchpad;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.storage.DocumentStore;
import com.terry.sketchpad.storage.Library;
import com.terry.sketchpad.storage.PictureExporter;
import com.terry.sketchpad.ui.Ask;
import com.terry.sketchpad.ui.IconButton;
import com.terry.sketchpad.ui.Theme;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** All sketchbooks, and the pages of one. Answers with the page to open. */
public final class GalleryActivity extends Activity {
    static final String BOOK = "book", PAGE = "page";
    private static final String TAG = "Sketchbook";

    private interface Work {
        void run() throws IOException;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Library library;
    private List<Library.Book> books = new ArrayList<Library.Book>();
    private String shown;                       // the sketchbook whose pages are shown; null for all sketchbooks
    private String openBook, openPage;          // where the user came from
    private LinearLayout header;
    private GridView grid;
    private final Cards cards = new Cards();
    private final LruCache<String, Bitmap> pictures = new LruCache<String, Bitmap>(8 << 20) {
        @Override protected int sizeOf(String key, Bitmap b) {
            return b.getByteCount();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        library = MainActivity.library(this);
        openBook = getIntent().getStringExtra(BOOK);
        openPage = getIntent().getStringExtra(PAGE);
        shown = state != null ? state.getString(BOOK) : openBook;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.DESK);
        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Theme.PANEL);
        int pad = Theme.dp(this, 8);
        header.setPadding(pad, pad, pad, pad);
        root.addView(header, new LinearLayout.LayoutParams(-1, Theme.dp(this, 68)));
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(Theme.dp(this, 210));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(pad);
        grid.setVerticalSpacing(pad);
        grid.setPadding(2 * pad, 2 * pad, 2 * pad, 2 * pad);
        grid.setClipToPadding(false);
        grid.setAdapter(cards);
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        change(null, null);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(BOOK, shown);
    }

    // ----- what is shown -----

    /**
     * Does the work after all saving that is still queued, then shows the result.
     *
     * @param sketchbook whose pages to show afterwards; null leaves it as it is
     */
    private void change(final Work work, final String[] sketchbook) {
        Library.QUEUE.execute(new Runnable() {
            @Override public void run() {
                String problem = null;
                List<Library.Book> found = null;
                try {
                    if (work != null) {
                        work.run();
                    }
                } catch (IOException e) {
                    Log.e(TAG, "gallery", e);
                    problem = "That did not work: " + e.getMessage();
                }
                try {
                    found = library.books();
                } catch (IOException e) {
                    Log.e(TAG, "gallery", e);
                    problem = "The sketchbooks could not be read: " + e.getMessage();
                }
                final String message = problem;
                final List<Library.Book> now = found;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (message != null) {
                            toast(GalleryActivity.this, message);
                        }
                        if (now != null) {
                            books = now;
                            shown = sketchbook != null ? sketchbook[0] : shown;
                            pictures.evictAll();
                            show();
                        }
                    }
                });
            }
        });
    }

    private Library.Book shownBook() {
        for (Library.Book b : books) {
            if (b.id.equals(shown)) {
                return b;
            }
        }
        return null;
    }

    private void show() {
        final Library.Book book = shownBook();
        header.removeAllViews();
        int side = Theme.dp(this, 52);
        header.addView(new IconButton(this, IconButton.Icon.BACK, book == null ? "Back to the page"
                : "All sketchbooks", new View.OnClickListener() {
            @Override public void onClick(View v) {
                onBackPressed();
            }
        }), new LinearLayout.LayoutParams(side, side));
        TextView title = Theme.text(this, book == null ? "Sketchbooks" : book.name, 22, Theme.TEXT);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(Theme.dp(this, 10), 0, Theme.dp(this, 10), 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (book == null) {
            headerButton("New sketchbook", new Runnable() {
                @Override public void run() {
                    Ask.name(GalleryActivity.this, "Name for the sketchbook",
                            "Sketchbook " + (books.size() + 1), new Ask.OnName() {
                        @Override public void onName(final String name) {
                            final String[] made = new String[1];
                            change(new Work() {
                                @Override public void run() throws IOException {
                                    made[0] = library.create(name).id;
                                }
                            }, made);
                        }
                    });
                }
            });
        } else {
            headerButton("Play", new Runnable() {
                @Override public void run() {
                    if (book.pages.size() < 2) {
                        toast(GalleryActivity.this, "There is only one page to play.");
                        return;
                    }
                    startActivityForResult(new Intent(GalleryActivity.this, PlayActivity.class)
                            .putExtra(BOOK, book.id).putExtra(PAGE, book.pages.get(0)), 1);
                }
            });
            headerButton("Save all as pictures", new Runnable() {
                @Override public void run() {
                    Ask.look(GalleryActivity.this, true, new Ask.OnLook() {
                        @Override public void onLook(Document.Look look) {
                            toast(GalleryActivity.this, "Saving " + pages(book) + ". This can take a while.");
                            new SaveAll(getApplicationContext(), library, book, look).start();
                        }
                    });
                }
            });
            headerButton("New page", new Runnable() {
                @Override public void run() {
                    final String[] made = new String[1];
                    Library.QUEUE.execute(new Runnable() {
                        @Override public void run() {
                            try {
                                made[0] = library.addPage(book.id, book.pages.get(book.pages.size() - 1));
                            } catch (IOException e) {
                                Log.e(TAG, "new page", e);
                            }
                            handler.post(new Runnable() {
                                @Override public void run() {
                                    if (made[0] != null) {
                                        choose(book.id, made[0]);
                                    } else {
                                        toast(GalleryActivity.this, "No page could be added.");
                                    }
                                }
                            });
                        }
                    });
                }
            });
        }
        cards.notifyDataSetChanged();
    }

    private void headerButton(String name, final Runnable action) {
        TextView b = Theme.smallButton(this, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                action.run();
            }
        });
        b.setPadding(Theme.dp(this, 16), 0, Theme.dp(this, 16), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Theme.dp(this, 48));
        lp.leftMargin = Theme.dp(this, 8);
        header.addView(b, lp);
    }

    static String pages(Library.Book b) {
        return b.pages.size() == 1 ? "1 page" : b.pages.size() + " pages";
    }

    private void choose(String book, String page) {
        setResult(RESULT_OK, new Intent().putExtra(BOOK, book).putExtra(PAGE, page));
        finish();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK && data != null) {          // a page chosen while playing
            choose(data.getStringExtra(BOOK), data.getStringExtra(PAGE));
        }
    }

    @Override public void onBackPressed() {
        if (shownBook() != null) {
            shown = null;
            show();
        } else {
            super.onBackPressed();
        }
    }

    // ----- cards -----

    private final class Cards extends BaseAdapter {
        @Override public int getCount() {
            Library.Book b = shownBook();
            return b == null ? books.size() : b.pages.size();
        }

        @Override public Object getItem(int at) {
            return at;
        }

        @Override public long getItemId(int at) {
            return at;
        }

        @Override public View getView(int at, View old, ViewGroup parent) {
            Card card = old == null ? new Card(GalleryActivity.this) : (Card) old;
            Library.Book b = shownBook();
            if (b == null) {
                card.show(books.get(at));
            } else {
                card.show(b, at);
            }
            return card;
        }
    }

    private final class Card extends LinearLayout {
        private final ImageView picture;
        private final TextView name;
        private final IconButton more;

        Card(Context c) {
            super(c);
            setOrientation(VERTICAL);
            int pad = Theme.dp(c, 8);
            setPadding(pad, pad, pad, 0);
            picture = new ImageView(c) {
                @Override protected void onMeasure(int w, int h) {
                    int width = MeasureSpec.getSize(w);
                    setMeasuredDimension(width, width * Document.DEFAULT_HEIGHT / Document.DEFAULT_WIDTH);
                }
            };
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(picture, new LayoutParams(-1, -2));
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            name = Theme.text(c, "", 16, Theme.TEXT);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LayoutParams(0, -2, 1));
            more = new IconButton(c, IconButton.Icon.MORE, "More", null);
            row.addView(more, new LayoutParams(Theme.dp(c, 48), Theme.dp(c, 52)));
            addView(row, new LayoutParams(-1, -2));
        }

        private void set(File file, String title, String description, boolean here,
                         OnClickListener open, OnClickListener menu) {
            Bitmap b = picture(file);
            picture.setImageBitmap(b);
            picture.setBackgroundColor(b == null ? Color.WHITE : 0);     // an empty page has no file
            name.setText(title);
            setContentDescription(description);
            setBackground(Theme.pressable(getContext(), here ? Theme.ACCENT : Theme.PANEL, Theme.PRESSED));
            setOnClickListener(open);
            more.setContentDescription("More for " + description);
            more.setOnClickListener(menu);
        }

        void show(final Library.Book b) {
            set(DocumentStore.thumbnailOf(library.file(b, b.pages.get(0))), b.name + "\n" + pages(b), b.name,
                    b.id.equals(openBook), new OnClickListener() {
                @Override public void onClick(View v) {
                    shown = b.id;
                    GalleryActivity.this.show();
                    grid.setSelection(0);
                }
            }, new OnClickListener() {
                @Override public void onClick(View v) {
                    bookMenu(b);
                }
            });
        }

        void show(final Library.Book b, final int at) {
            final String page = b.pages.get(at);
            set(DocumentStore.thumbnailOf(library.file(b, page)), "Page " + (at + 1), "Page " + (at + 1),
                    page.equals(openPage), new OnClickListener() {
                @Override public void onClick(View v) {
                    choose(b.id, page);
                }
            }, new OnClickListener() {
                @Override public void onClick(View v) {
                    pageMenu(b, at);
                }
            });
        }
    }

    private Bitmap picture(File file) {
        Bitmap b = pictures.get(file.getPath());
        if (b == null && file.exists()) {
            b = BitmapFactory.decodeFile(file.getPath());
            if (b != null) {
                pictures.put(file.getPath(), b);
            }
        }
        return b;
    }

    private void bookMenu(final Library.Book b) {
        Ask.choice(this, b.name, new String[]{"Rename", "Delete"}, new Ask.OnChoice() {
            @Override public void onChoice(int which) {
                if (which == 0) {
                    Ask.name(GalleryActivity.this, "Name for the sketchbook", b.name, new Ask.OnName() {
                        @Override public void onName(final String name) {
                            change(new Work() {
                                @Override public void run() throws IOException {
                                    library.rename(b.id, name);
                                }
                            }, null);
                        }
                    });
                } else {
                    Ask.sure(GalleryActivity.this, "Delete \"" + b.name + "\" with " + pages(b)
                            + "? This cannot be undone.", "Delete", new Runnable() {
                        @Override public void run() {
                            change(new Work() {
                                @Override public void run() throws IOException {
                                    library.delete(b.id);
                                }
                            }, null);
                        }
                    });
                }
            }
        });
    }

    private void pageMenu(final Library.Book b, final int at) {
        final String page = b.pages.get(at);
        Ask.choice(this, "Page " + (at + 1), new String[]{"Duplicate", "Move towards the start",
                "Move towards the end", "Delete"}, new Ask.OnChoice() {
            @Override public void onChoice(final int which) {
                final Work work = new Work() {
                    @Override public void run() throws IOException {
                        if (which == 0) {
                            library.duplicatePage(b.id, page);
                        } else if (which == 3) {
                            library.deletePage(b.id, page);
                        } else {
                            library.movePage(b.id, page, which == 1 ? -1 : 1);
                        }
                    }
                };
                if (which < 3) {
                    change(work, null);
                } else {
                    Ask.sure(GalleryActivity.this, "Delete page " + (at + 1) + "? This cannot be undone.",
                            "Delete", new Runnable() {
                        @Override public void run() {
                            change(work, null);
                        }
                    });
                }
            }
        });
    }

    static void toast(Context c, String message) {
        Toast.makeText(c.getApplicationContext(), message, Toast.LENGTH_LONG).show();
    }

    /**
     * Saves every page as a numbered picture. Each page is a job of its own in
     * the queue, so that saving a drawing meanwhile never has to wait for long.
     */
    private static final class SaveAll implements Runnable {
        private final Context context;
        private final Library library;
        private final Library.Book book;
        private final Document.Look look;
        private File folder;
        private int next;

        SaveAll(Context context, Library library, Library.Book book, Document.Look look) {
            this.context = context;
            this.library = library;
            this.book = book;
            this.look = look;
        }

        void start() {
            Library.QUEUE.execute(this);
        }

        @Override public void run() {
            try {
                if (folder == null) {
                    folder = PictureExporter.newFolder(book.name);
                }
                File file = library.file(book, book.pages.get(next));
                Document d = DocumentStore.exists(file) ? DocumentStore.load(file) : Document.blank();
                Bitmap picture = d.flatten(look);
                d.recycle();
                PictureExporter.write(context, picture,
                        new File(folder, String.format(Locale.US, "%03d.png", next + 1)));
                picture.recycle();
                if (++next < book.pages.size()) {
                    start();
                } else {
                    tell("Saved " + pages(book) + " in Pictures/Sketchbook/" + folder.getName());
                }
            } catch (IOException e) {
                Log.e(TAG, "save all", e);
                tell("Stopped at page " + (next + 1) + ": " + e.getMessage());
            } catch (OutOfMemoryError e) {
                Log.e(TAG, "save all", e);
                tell("Stopped at page " + (next + 1) + ": not enough memory.");
            }
        }

        private void tell(final String message) {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() {
                    toast(context, message);
                }
            });
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            Theme.goFullScreen(this);
        }
    }
}
