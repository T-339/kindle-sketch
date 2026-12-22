package com.terry.sketchpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.terry.sketchpad.engine.Brush;
import com.terry.sketchpad.engine.BrushBox;
import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.DrawingEngine;
import com.terry.sketchpad.storage.DocumentStore;
import com.terry.sketchpad.storage.PictureExporter;
import com.terry.sketchpad.ui.BrushPanel;
import com.terry.sketchpad.ui.ColorPanel;
import com.terry.sketchpad.ui.IconButton;
import com.terry.sketchpad.ui.IconButton.Icon;
import com.terry.sketchpad.ui.LayerPanel;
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
    private static final int BUTTONS = 10;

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
    private BrushPanel brushPanel;
    private LayerPanel layerPanel;
    private IconButton brush, eraser, size, color, undo, redo;
    private boolean colorUsed;
    private File file;
    private int savedChanges;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        file = new File(getFilesDir(), "current.sketch");
        engine = new DrawingEngine(open(), restoreBrushes());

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
        brush = add(Icon.PEN, "Brush");
        eraser = add(Icon.ERASER, "Eraser");
        size = add(Icon.SIZE, "Size");
        color = add(Icon.COLOR, "Colour");
        add(Icon.LAYERS, "Layers");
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
        int side = Math.min(Theme.dp(this, 64), (height - Theme.dp(this, 16)) / BUTTONS);
        toolbar.addView(b, new LinearLayout.LayoutParams(side, side));
        return b;
    }

    private void press(Icon icon) {
        page.endTouch();
        boolean wasOpen = panel != null && panelOwner == icon;
        closePanel();
        switch (icon) {
            case PEN:
                if (!engine.brushes.erasing() && !wasOpen) {
                    openPanel(icon, brushPanel());      // second press on the same tool
                }
                engine.brushes.choose(engine.brushes.paintTool());
                break;
            case ERASER:
                boolean already = engine.brushes.erasing();
                engine.brushes.choose(Brush.Tool.ERASER);
                if (already && !wasOpen) {
                    openPanel(icon, brushPanel());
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
                askName("Name for this brush", engine.brushes.current().tool.label, new OnName() {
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
                askName("Name for this layer", engine.document().activeLayer().name, new OnName() {
                    @Override public void onName(String name) {
                        engine.renameLayer(name);
                        layerPanel.rebuild();
                        onDrawingChanged();
                    }
                });
            }

            @Override public void onMessage(String message) {
                toast(message);
            }
        });
        return layerPanel.view();
    }

    private interface OnName {
        void onName(String name);
    }

    private void askName(String title, String now, final OnName action) {
        final EditText text = new EditText(this);
        text.setSingleLine();
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        text.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_ACTION_DONE);
        text.setText(now);
        text.selectAll();
        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(text)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String name = text.getText().toString().trim();
                        if (!name.isEmpty()) {
                            action.onName(name.length() > 40 ? name.substring(0, 40) : name);
                        }
                    }
                }).create();
        text.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, KeyEvent e) {
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();   // "Done" key
                return true;
            }
        });
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
    }

    private View menuPanel() {
        LinearLayout menu = Panels.menu(this);
        Panels.addAction(menu, "Save picture", "PNG in Pictures/Sketchbook", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closePanel();
                savePicture();
            }
        });
        Panels.addAction(menu, "Clear layer", "Undo brings it back", new View.OnClickListener() {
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
            brushPanel = null;
            layerPanel = null;
        }
    }

    private void setToolbarShown(boolean shown) {
        closePanel();
        toolbar.setVisibility(shown ? View.VISIBLE : View.GONE);
        showHandle.setVisibility(shown ? View.GONE : View.VISIBLE);
        preferences().edit().putBoolean("toolbar", shown).apply();
    }

    private void updateButtons() {
        BrushBox b = engine.brushes;
        brush.setIcon(iconFor(b.paintTool()));
        brush.setChosen(!b.erasing());
        eraser.setChosen(b.erasing());
        size.setDot(BrushPanel.toPosition(b.current().size()));
        color.setColor(b.color());
        undo.setEnabled(engine.canUndo());
        redo.setEnabled(engine.canRedo());
    }

    // ----- page events -----

    @Override public boolean onTouchStarted() {
        boolean open = panel != null;
        closePanel();
        handler.removeCallbacks(autosave);
        return open;
    }

    @Override public void onStrokeStarted() {
        colorUsed |= !engine.brushes.erasing();
    }

    @Override public void onLayerHidden() {
        toast("This layer is hidden. Show it, or choose another one, in Layers.");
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
        if (version == savedChanges) {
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
        STORAGE.execute(new Runnable() {
            @Override public void run() {
                try {
                    copy.write(file);
                } catch (final IOException e) {
                    Log.e(TAG, "autosave failed", e);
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
        preferences().edit().putString("brushes", engine.brushes.save()).apply();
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
