package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.os.Handler;
import android.util.Log;

/**
 * Works out an effect in the background while the user moves its slider: first
 * quickly at half the size, then properly once the slider has come to rest.
 */
public final class EffectWorker extends Thread {
    public interface Listener {
        /** @param whole false for the quick half-size one. The receiver owns the picture. */
        void onEffect(Bitmap result, boolean whole);
        void onNoMemory();
    }

    private static final int REST_MS = 200;
    private final Bitmap source;
    private final Effect effect;
    private final int color;
    private final Handler handler;
    private final Listener listener;
    private float strength;
    private int asked, stop;

    public EffectWorker(Bitmap source, Effect effect, int color, Handler handler, Listener listener) {
        super("effect");
        this.source = source;
        this.effect = effect;
        this.color = color;
        this.handler = handler;
        this.listener = listener;
    }

    public synchronized void show(float strength) {
        this.strength = strength;
        asked++;
        notifyAll();
    }

    /** Nothing arrives after this. */
    public synchronized void finish() {
        stop = 1;
        notifyAll();
    }

    /** True if nothing newer was asked for within that time. */
    private synchronized boolean stillWanted(int number, long ms) throws InterruptedException {
        long end = System.nanoTime() / 1000000 + ms, left = ms;
        while (stop == 0 && asked == number && left > 0) {
            wait(left);
            left = end - System.nanoTime() / 1000000;
        }
        return stop == 0 && asked == number;
    }

    @Override public void run() {
        Bitmap small = null;
        int number = 0;
        try {
            while (true) {
                float s;
                synchronized (this) {
                    while (stop == 0 && asked == number) {
                        wait();
                    }
                    if (stop != 0) {
                        return;
                    }
                    number = asked;
                    s = strength;
                }
                try {
                    if (small == null) {
                        small = Bitmap.createScaledBitmap(source, source.getWidth() / 2, source.getHeight() / 2, true);
                    }
                    deliver(number, Effects.apply(small, effect, s, color, 0.5f), false);
                    if (stillWanted(number, REST_MS)) {
                        deliver(number, Effects.apply(source, effect, s, color, 1), true);
                    }
                } catch (OutOfMemoryError e) {
                    Log.e("Sketchbook", "no memory for an effect", e);
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (stop == 0) {
                                listener.onNoMemory();
                            }
                        }
                    });
                }
            }
        } catch (InterruptedException e) {
            Log.w("Sketchbook", "effect interrupted");
        }
    }

    private void deliver(final int number, final Bitmap result, final boolean whole) {
        handler.post(new Runnable() {
            @Override public void run() {
                boolean wanted;
                synchronized (EffectWorker.this) {
                    // An older quick one is still worth showing while the slider moves.
                    wanted = stop == 0 && (number == asked || !whole);
                }
                if (wanted) {
                    listener.onEffect(result, whole);
                } else {
                    result.recycle();
                }
            }
        });
    }
}
