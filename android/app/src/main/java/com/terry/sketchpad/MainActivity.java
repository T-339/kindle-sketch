package com.terry.sketchpad;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.DrawingEngine;
import com.terry.sketchpad.storage.DocumentStore;
import com.terry.sketchpad.storage.PictureExporter;
import com.terry.sketchpad.ui.IconButton;
import com.terry.sketchpad.ui.IconButton.Icon;
import com.terry.sketchpad.ui.Panels;
import com.terry.sketchpad.ui.SketchView;
import com.terry.sketchpad.ui.Theme;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The sketchbook: page, toolbar and autosave. Needs no PC and no network. */
public final class MainActivity extends Activity implements SketchView.Listener {
    private static final String TAG = "Sketchbook";
    private static final long AUTOSAVE_AFTER_MS = 2500;

    /** One queue for the whole app, so two saves can never overlap. */
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();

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
    private View panel;
    private Icon panelOwner;
    private IconButton pen, eraser, size, color, undo, redo;
    private File file;
    private int savedChanges;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        file = new File(getFilesDir(), "current.sketch");
        engine = new DrawingEngine(open());
        restoreBrush();

        root = new FrameLayout(this);
        page = new SketchView(this, engine, this);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        buildToolbar();
        setContentView(root);
        updateButtons();
        setToolbarShown(preferences().getBoolean("toolbar", true));
    }

    private Document open() {
        // Saves from an earlier copy of this screen must finish before reading.
        try {
            STORAGE.submit(new Runnable() {
                @Override public void run() {
                }
            }).get();
        } catch (Exception e) {
            Log.w(TAG, "waiting for storage", e);
        }
        if (DocumentStore.exists(file)) {
            try {
                return DocumentStore.load(file);
            } catch (IOException e) {
                Log.e(TAG, "cannot open the last drawing", e);
                File kept = new File(getFilesDir(), "unreadable-" + System.currentTimeMillis() + ".sketch");
                file.renameTo(kept);
                toast("The last drawing could not be opened, so this is a new page. "
                        + "The old file was kept.");
            }
        }
        return Document.blank();
    }

    private void buildToolbar() {
        toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.VERTICAL);
        toolbar.setBackground(Theme.rounded(this, 0xF01B2129, 14));
        toolbar.setClickable(true);
        pen = add(Icon.PEN, "Pen");
        eraser = add(Icon.ERASER, "Eraser");
        size = add(Icon.SIZE, "Size");
        color = add(Icon.COLOR, "Colour");
        undo = add(Icon.UNDO, "Undo");
        redo = add(Icon.REDO, "Redo");
        add(Icon.FIT, "Show whole page");
        add(Icon.MENU, "Menu");
        add(Icon.HIDE, "Hide toolbar");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.CENTER_VERTICAL);
        lp.leftMargin = Theme.dp(this, 6);
        root.addView(toolbar, lp);

        showHandle = new IconButton(this, Icon.SHOW, "Show toolbar", new View.OnClickListener() {
            @Override public void onClick(View v) {
                setToolbarShown(true);
            }
        });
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
        int height = Math.min(getResources().getDisplayMetrics().heightPixels,
                getResources().getDisplayMetrics().widthPixels);
        int side = Math.min(Theme.dp(this, 64), (height - Theme.dp(this, 16)) / 9);
        toolbar.addView(b, new LinearLayout.LayoutParams(side, side));
        return b;
    }

    private void press(Icon icon) {
        page.endTouch();
        boolean wasOpen = panel != null && panelOwner == icon;
        closePanel();
        switch (icon) {
            case PEN:
            case ERASER:
                boolean erase = icon == Icon.ERASER;
                if (engine.brush.eraser == erase && !wasOpen) {
                    openPanel(icon, sizePanel());       // second press on the same tool
                }
                engine.brush.eraser = erase;
                break;
            case SIZE:
                if (!wasOpen) {
                    openPanel(icon, sizePanel());
                }
                break;
            case COLOR:
                if (!wasOpen) {
                    openPanel(icon, Panels.colors(this, engine.brush.color, new Panels.OnColor() {
                        @Override public void onColor(int chosen) {
                            engine.brush.color = chosen;
                            engine.brush.eraser = false;
                            closePanel();
                            updateButtons();
                        }
                    }));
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

    private View sizePanel() {
        return Panels.size(this, engine.brush, page.zoom(), new Panels.OnSize() {
            @Override public void onSize(float chosen) {
                engine.brush.setSize(chosen);
                updateButtons();
            }
        });
    }

    private View menuPanel() {
        LinearLayout menu = Panels.menu(this);
        Panels.addAction(menu, "Save picture", "PNG in Pictures/Sketchbook", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                savePicture();
            }
        });
        Panels.addAction(menu, "Clear page", "Undo brings it back", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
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
        Panels.addAction(menu, "Touch test", "What this screen can sense", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                startActivity(new Intent(MainActivity.this, TouchTestActivity.class));
            }
        });
        return menu;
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
        }
    }

    private void setToolbarShown(boolean shown) {
        closePanel();
        toolbar.setVisibility(shown ? View.VISIBLE : View.GONE);
        showHandle.setVisibility(shown ? View.GONE : View.VISIBLE);
        preferences().edit().putBoolean("toolbar", shown).apply();
    }

    private void updateButtons() {
        pen.setChosen(!engine.brush.eraser);
        eraser.setChosen(engine.brush.eraser);
        size.setDot(Panels.toPosition(engine.brush.size()));
        color.setColor(engine.brush.color);
        undo.setEnabled(engine.canUndo());
        redo.setEnabled(engine.canRedo());
    }

    // ----- page events -----

    @Override public void onTouchStarted() {
        closePanel();
        handler.removeCallbacks(autosave);
    }

    @Override public void onDrawingChanged() {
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
        final int version = engine.changes();
        if (version == savedChanges) {
            return;
        }
        final Document copy;
        try {
            copy = engine.document().snapshot();
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "no memory to save now; trying again shortly", e);
            handler.postDelayed(autosave, AUTOSAVE_AFTER_MS);
            return;
        }
        savedChanges = version;
        STORAGE.execute(new Runnable() {
            @Override public void run() {
                try {
                    DocumentStore.save(copy, file);
                } catch (final IOException e) {
                    Log.e(TAG, "autosave failed", e);
                    handler.post(new Runnable() {
                        @Override public void run() {
                            savedChanges = -1;      // so that the next save tries again
                            toast("The drawing could not be saved: " + e.getMessage());
                        }
                    });
                } finally {
                    recycle(copy);
                }
            }
        });
    }

    private static void recycle(Document copy) {
        for (int i = 0; i < copy.layers.size(); i++) {
            copy.layers.get(i).bitmap.recycle();
        }
    }

    private void savePicture() {
        final Bitmap picture;
        try {
            picture = engine.document().flatten();
        } catch (OutOfMemoryError e) {
            toast("Not enough memory to save a picture right now.");
            return;
        }
        STORAGE.execute(new Runnable() {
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

    private void restoreBrush() {
        SharedPreferences p = preferences();
        engine.brush.color = p.getInt("color", engine.brush.color);
        engine.brush.setSize(false, p.getFloat("penSize", engine.brush.size(false)));
        engine.brush.setSize(true, p.getFloat("eraserSize", engine.brush.size(true)));
    }

    @Override protected void onPause() {
        page.endTouch();
        save();
        preferences().edit().putInt("color", engine.brush.color)
                .putFloat("penSize", engine.brush.size(false))
                .putFloat("eraserSize", engine.brush.size(true)).apply();
        super.onPause();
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
        if (panel != null) {
            closePanel();
        } else {
            super.onBackPressed();
        }
    }
}
