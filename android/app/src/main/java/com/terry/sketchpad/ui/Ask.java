package com.terry.sketchpad.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import com.terry.sketchpad.engine.Document;

/** The questions the app asks. */
public final class Ask {
    public interface OnName {
        void onName(String name);
    }

    public interface OnChoice {
        void onChoice(int which);
    }

    public interface OnLook {
        void onLook(Document.Look look);
    }

    private Ask() {
    }

    public static void name(Activity a, String title, String now, final OnName action) {
        final EditText text = new EditText(a);
        text.setSingleLine();
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        text.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_ACTION_DONE);
        text.setText(now);
        text.selectAll();
        final AlertDialog dialog = new AlertDialog.Builder(a).setTitle(title).setView(text)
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

    public static void sure(Activity a, String question, String yes, final Runnable action) {
        new AlertDialog.Builder(a).setMessage(question).setNegativeButton("Keep", null)
                .setPositiveButton(yes, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        action.run();
                    }
                }).show();
    }

    public static void choice(Activity a, String title, String[] names, final OnChoice action) {
        new AlertDialog.Builder(a).setTitle(title).setItems(names, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                action.onChoice(which);
            }
        }).show();
    }

    /** @param pictures whether an imported picture may be in it */
    public static void look(Activity a, boolean pictures, final OnLook action) {
        final Document.Look[] looks = pictures
                ? new Document.Look[]{Document.Look.AS_SHOWN, Document.Look.STRONG_PICTURE,
                        Document.Look.DRAWING, Document.Look.DRAWING_CLEAR}
                : new Document.Look[]{Document.Look.AS_SHOWN, Document.Look.DRAWING_CLEAR};
        String[] names = pictures
                ? new String[]{"Everything, as on the screen", "My drawing over the picture at full strength",
                        "Only my drawing, on white", "Only my drawing, see-through background"}
                : new String[]{"On white", "See-through background"};
        choice(a, "What should be saved?", names, new OnChoice() {
            @Override public void onChoice(int which) {
                action.onLook(looks[which]);
            }
        });
    }
}
