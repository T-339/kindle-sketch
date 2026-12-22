package com.terry.sketchpad;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.terry.sketchpad.net.BridgeClient;
import com.terry.sketchpad.net.BridgeClient.Link;
import com.terry.sketchpad.net.Discovery;
import com.terry.sketchpad.net.Protocol;
import com.terry.sketchpad.ui.IconButton;
import com.terry.sketchpad.ui.IconButton.Icon;
import com.terry.sketchpad.ui.TabletSurface;
import com.terry.sketchpad.ui.Theme;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Tablet mode: the whole screen becomes a drawing surface for the PC. */
public final class TabletActivity extends Activity implements BridgeClient.Listener {
    private final Handler handler = new Handler();
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            update();
        }
    };

    private BridgeClient client;
    private TabletSurface surface;
    private TextView pill, message;
    private String readRemark = "";
    private LinearLayout panel;
    private EditText address;
    private TextView find;
    private WifiManager.WifiLock wifiLock;
    private LinearLayout bar, mode;
    private IconButton modeIcon, view;
    private TextView modeText, viewText, side;
    private boolean drawMode = true, held;
    private final boolean[] windowFor = {true, false};     // the view that Move and Draw each use
    private boolean wanted;         // reconnect when the screen comes back
    private boolean panelOpen = true;
    private boolean searching;
    private boolean resumed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        client = new BridgeClient(deviceId(), Build.MODEL.trim().isEmpty() ? "Tablet" : Build.MODEL, this);
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi != null) {
            // Without this, Wi-Fi power saving adds delays of 100 ms and more.
            wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sketchbook-bridge");
            wifiLock.setReferenceCounted(false);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(TabletSurface.BACK);
        surface = new TabletSurface(this, client);
        client.setPictureSink(surface);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        buildBar(root);

        pill = Theme.text(this, "", 14, Theme.TEXT);
        pill.setPadding(Theme.dp(this, 16), Theme.dp(this, 8), Theme.dp(this, 16), Theme.dp(this, 8));
        pill.setBackground(Theme.pressable(this, Theme.PANEL, Theme.PRESSED));
        pill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                panelOpen = !panelOpen;
                update();
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        lp.topMargin = lp.rightMargin = Theme.dp(this, 8);
        root.addView(pill, lp);
        root.addView(buildPanel(), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        Theme.goFullScreen(this);       // before anything is measured
        placeBar();
        showMode();
        wanted = !preferences().getString("host", "").isEmpty() && preferences().getBoolean("wanted", false);
    }

    private View buildPanel() {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 22);
        panel.setPadding(pad, pad, pad, pad);
        panel.setBackground(Theme.rounded(this, Theme.PANEL, 14));
        panel.setClickable(true);
        int width = Theme.dp(this, 440), gap = Theme.dp(this, 10);

        panel.addView(Theme.text(this, "Tablet mode", 24, Theme.TEXT));
        message = Theme.text(this, "", 16, Theme.SOFT);
        message.setPadding(0, gap, 0, gap);
        panel.addView(message, new LinearLayout.LayoutParams(width, -2));
        find = Theme.button(this, "Find my PC", Theme.ACCENT, new View.OnClickListener() {
            @Override public void onClick(View v) {
                findPc();
            }
        });
        find.setGravity(Gravity.CENTER);
        panel.addView(find, new LinearLayout.LayoutParams(width, -2));

        side = Theme.button(this, "", Theme.PRESSED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                preferences().edit().putBoolean("barRight", !preferences().getBoolean("barRight", false)).apply();
                placeBar();
            }
        });
        side.setTextSize(15);
        LinearLayout.LayoutParams sideAt = new LinearLayout.LayoutParams(width, -2);
        sideAt.topMargin = gap;
        panel.addView(side, sideAt);

        TextView or = Theme.text(this, "Or type the address shown on the PC:", 15, Theme.SOFT);
        or.setPadding(0, gap * 2, 0, 0);
        panel.addView(or);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        address = new EditText(this);
        address.setSingleLine();
        address.setHint("192.168.1.20");
        address.setTextColor(Color.WHITE);
        address.setHintTextColor(0xFF6B7A8A);
        address.setTextSize(20);
        // Not a number keyboard: those have no dot on some tablets.
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        address.setText(preferences().getString("host", ""));
        row.addView(address, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(Theme.button(this, "Connect", Theme.PRESSED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String typed = address.getText().toString().trim();
                if (typed.isEmpty()) {
                    message.setText("Type the address shown on the PC first.");
                } else {
                    connect(typed, Protocol.TCP_PORT);
                }
            }
        }));
        panel.addView(row, new LinearLayout.LayoutParams(width, -2));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setPadding(0, gap * 2, 0, 0);
        bottom.addView(Theme.button(this, "Disconnect", Theme.PRESSED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                setWanted(false);
                client.stop();
            }
        }));
        View space = new View(this);
        bottom.addView(space, new LinearLayout.LayoutParams(0, 1, 1));
        bottom.addView(Theme.button(this, "Back to sketchbook", Theme.PRESSED, new View.OnClickListener() {
            @Override public void onClick(View v) {
                finish();
            }
        }));
        panel.addView(bottom, new LinearLayout.LayoutParams(width, -2));
        return panel;
    }

    // ----- the Move / Draw button and the view button -----

    private static final int BAR = 84;      // dp, kept free beside the surface
    private static final long HOLD_MS = 350;

    @SuppressLint("ClickableViewAccessibility")
    private void buildBar(FrameLayout root) {
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER_HORIZONTAL);
        int width = Theme.dp(this, BAR - 12);

        mode = new LinearLayout(this);
        mode.setOrientation(LinearLayout.VERTICAL);
        mode.setGravity(Gravity.CENTER);
        modeIcon = new IconButton(this, Icon.PEN, null, null);
        modeIcon.setClickable(false);
        mode.addView(modeIcon, new LinearLayout.LayoutParams(Theme.dp(this, 60), Theme.dp(this, 60)));
        modeText = Theme.text(this, "", 17, Theme.TEXT);
        modeText.setGravity(Gravity.CENTER);
        mode.addView(modeText);
        mode.setOnTouchListener(new View.OnTouchListener() {
            private long pressedAt;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:       // works at once, so that holding feels direct
                        pressedAt = e.getEventTime();
                        held = true;
                        showMode();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        held = false;
                        if (e.getActionMasked() == MotionEvent.ACTION_UP
                                && e.getEventTime() - pressedAt < HOLD_MS) {
                            drawMode = !drawMode;       // a tap: stay in the other mode
                        }
                        showMode();
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
        bar.addView(mode, new LinearLayout.LayoutParams(width, Theme.dp(this, 190)));

        view = new IconButton(this, Icon.PAGE, "Change view", new View.OnClickListener() {
            @Override public void onClick(View v) {
                windowFor[drawMode ? 1 : 0] = !windowFor[drawMode ? 1 : 0];
                showMode();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, Theme.dp(this, 72));
        lp.topMargin = Theme.dp(this, 20);
        bar.addView(view, lp);
        viewText = Theme.text(this, "", 13, Theme.SOFT);
        viewText.setGravity(Gravity.CENTER);
        bar.addView(viewText);

        LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(width, Theme.dp(this, 72));
        below.topMargin = Theme.dp(this, 20);
        bar.addView(new IconButton(this, Icon.MENU, "Connection", new View.OnClickListener() {
            @Override public void onClick(View v) {
                panelOpen = !panelOpen;
                update();
            }
        }), below);
        root.addView(bar);
    }

    private void placeBar() {
        boolean right = preferences().getBoolean("barRight", false);
        side.setText(right ? "Put the buttons on the left" : "Put the buttons on the right");
        int edge = right ? Gravity.RIGHT : Gravity.LEFT, other = right ? Gravity.LEFT : Gravity.RIGHT;
        bar.setLayoutParams(new FrameLayout.LayoutParams(Theme.dp(this, BAR), -2, edge | Gravity.CENTER_VERTICAL));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1);
        lp.leftMargin = right ? 0 : Theme.dp(this, BAR);
        lp.rightMargin = right ? Theme.dp(this, BAR) : 0;
        surface.setLayoutParams(lp);
        FrameLayout.LayoutParams at = (FrameLayout.LayoutParams) pill.getLayoutParams();
        at.gravity = Gravity.TOP | other;
        pill.setLayoutParams(at);
    }

    /** Passes the state of the buttons on. Holding the button never changes the view. */
    private void showMode() {
        boolean pen = drawMode != held;
        surface.setPen(pen);
        surface.showWindow(windowFor[drawMode ? 1 : 0]);
        mode.setBackground(Theme.rounded(this, pen ? Theme.ACCENT : 0xFF3D6FB5, 14));
        mode.setContentDescription(pen ? "Draw mode" : "Move mode");
        modeIcon.setIcon(pen ? Icon.PEN : Icon.ARROW);
        modeText.setText(pen ? "Draw" : "Move");
        boolean window = windowFor[drawMode ? 1 : 0];
        view.setIcon(window ? Icon.WINDOW : Icon.PAGE);
        viewText.setText(window ? "Program" : "Page");
    }

    private void connect(String host, int port) {
        hideKeyboard();
        preferences().edit().putString("host", host).putInt("port", port).apply();
        address.setText(host);
        setWanted(true);
        client.start(host, port);
    }

    private void setWanted(boolean wanted) {
        this.wanted = wanted;
        preferences().edit().putBoolean("wanted", wanted).apply();
    }

    private void findPc() {
        if (searching) {
            return;
        }
        searching = true;
        hideKeyboard();
        client.stop();
        update();
        new Thread(new Runnable() {
            @Override public void run() {
                Discovery.Found found = null;
                try {
                    found = Discovery.find(broadcastAddresses(), Protocol.UDP_PORT);
                } catch (IOException noNetwork) {
                    // Shown as "not found".
                }
                final Discovery.Found result = found;
                handler.post(new Runnable() {
                    @Override public void run() {
                        searching = false;
                        if (!resumed) {
                            return;
                        }
                        update();
                        if (result != null) {
                            connect(result.address, result.port);
                        } else {
                            message.setText("No PC answered. Check that Drawing Bridge is open on the PC "
                                    + "and that both use the same Wi-Fi, or type the address below.");
                        }
                    }
                });
            }
        }, "find-pc").start();
    }

    private static List<InetAddress> broadcastAddresses() throws IOException {
        List<InetAddress> all = new ArrayList<InetAddress>();
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (n.isUp() && !n.isLoopback()) {
                for (InterfaceAddress a : n.getInterfaceAddresses()) {
                    if (a != null && a.getBroadcast() != null) {
                        all.add(a.getBroadcast());
                    }
                }
            }
        }
        all.add(InetAddress.getByName("255.255.255.255"));
        return all;
    }

    // ----- status -----

    @Override public void onBridgeChanged() {       // on a network thread
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    private Link lastLink = Link.OFF;

    private void update() {
        Link link = client.link();
        String state = client.state();
        if (link == Link.CONNECTED && lastLink != Link.CONNECTED) {
            panelOpen = false;      // out of the way once connected
        } else if (link == Link.REFUSED || link == Link.OFF) {
            panelOpen = true;
        }
        lastLink = link;
        String shortText, longText;
        int color = Theme.WARN;
        if (searching) {
            shortText = longText = "Looking for your PC...";
        } else if (link == Link.CONNECTED) {
            if (state.equals("drawing")) {
                color = Theme.ACCENT;
                shortText = "Drawing on " + client.pcName();
                if (!client.detail().isEmpty()) {
                    color = Theme.WARN;
                    shortText = client.detail();
                }
                longText = "Connected to " + client.pcName() + "."
                        + (client.canMove() ? "" : "\nThis PC has an older Drawing Bridge. Update it to get "
                                + "the live picture and the Move button.")
                        + (client.detail().isEmpty() ? "" : "\n" + client.detail() + ": you see the whole screen. "
                                + "To fill the tablet with your page, press Set up a drawing program... on the PC.")
                        + (client.roundTripMs() >= 0 ? "\nDelay there and back: " + client.roundTripMs() + " ms" : "");
            } else {
                shortText = client.detail().isEmpty() ? "Connected" : client.detail();
                longText = "Connected to " + client.pcName() + ".\n" + client.detail();
            }
        } else if (link == Link.CONNECTING) {
            shortText = "Connecting...";
            longText = "Connecting to " + preferences().getString("host", "") + "..."
                    + (client.error().isEmpty() ? "" : "\n" + client.error() + ". Trying again.");
        } else if (link == Link.REFUSED) {
            shortText = "Not accepted";
            longText = "The PC said: " + client.error();
        } else {
            shortText = "Not connected";
            longText = "Open Drawing Bridge on the PC, then press Find my PC.";
        }
        pill.setText(shortText);
        pill.setTextColor(color);
        message.setText(longText);
        find.setText(searching ? "Looking..." : "Find my PC");
        panel.setVisibility(panelOpen ? View.VISIBLE : View.GONE);
        bar.setVisibility(client.canMove() ? View.VISIBLE : View.INVISIBLE);
        // While all is well the page is left alone; the menu button opens the panel.
        // So does a remark from the PC, until it has been read.
        String remark = link == Link.CONNECTED && state.equals("drawing") ? client.detail() : "";
        if (link != Link.CONNECTED) {
            readRemark = "";
        } else if (panelOpen && !remark.isEmpty()) {
            readRemark = remark;
        }
        pill.setVisibility(link == Link.CONNECTED && state.equals("drawing") && client.canMove()
                && (remark.isEmpty() || remark.equals(readRemark)) ? View.GONE : View.VISIBLE);
        if (link != Link.CONNECTED) {
            surface.noPicture();
        }
        surface.setStatus(link == Link.CONNECTED && state.equals("drawing"), client.area());
    }

    // ----- life cycle -----

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (wifiLock != null) {
            wifiLock.acquire();
        }
        if (wanted) {
            // Posted so that the surface knows its size before saying hello.
            surface.post(new Runnable() {
                @Override public void run() {
                    if (wanted && resumed && client.link() == Link.OFF) {
                        client.start(preferences().getString("host", ""),
                                preferences().getInt("port", Protocol.TCP_PORT));
                    }
                }
            });
        }
        update();
    }

    @Override protected void onPause() {
        resumed = false;
        surface.endTouch();
        client.stop();              // sends "cancel" and "bye", so nothing stays pressed
        if (wifiLock != null) {
            wifiLock.release();
        }
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            Theme.goFullScreen(this);
        } else {
            surface.endTouch();
            held = false;
            showMode();
        }
    }

    private void hideKeyboard() {
        InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        m.hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
        Theme.goFullScreen(this);
    }

    private SharedPreferences preferences() {
        return getSharedPreferences("bridge", MODE_PRIVATE);
    }

    /** A random name for this installation, so the PC can remember it. */
    private String deviceId() {
        String id = preferences().getString("device", "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
            preferences().edit().putString("device", id).apply();
        }
        return id;
    }
}
