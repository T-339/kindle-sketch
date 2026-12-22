import com.terry.sketchpad.net.BridgeClient;
import com.terry.sketchpad.net.PictureSink;

import java.util.zip.CRC32;

/** Draws strokes with the tablet app's real network code. Used by test_interop.py. */
public final class InteropStrokes {
    /** Puts the live picture together and says what came out. */
    private static final class Picture implements PictureSink {
        private byte[] all = new byte[0];
        private int width;
        volatile int count;

        @Override public void newPicture(int width, int height) {
            this.width = width;
            all = new byte[width * height * 2];
        }

        @Override public void piece(int x, int y, int w, int h, byte[] pixels) {
            for (int row = 0; row < h; row++) {
                System.arraycopy(pixels, row * w * 2, all, ((y + row) * width + x) * 2, w * 2);
            }
        }

        @Override public void pictureDone(float[] part, int cursorX, int cursorY, long penMs) {
            count++;
        }

        @Override public void noPicture() {
        }

        long crc() {
            CRC32 crc = new CRC32();
            crc.update(all, 0, all.length);
            return crc.getValue();
        }
    }

    public static void main(String[] args) throws Exception {
        BridgeClient client = new BridgeClient("self-test", "Interop", new BridgeClient.Listener() {
            @Override public void onBridgeChanged() {
            }
        });
        client.setSurfaceSize(1280, 800);
        Picture picture = new Picture();
        client.setPictureSink(picture);
        client.start("127.0.0.1", Integer.parseInt(args[0]));
        while (!client.state().equals("drawing")) {
            Thread.sleep(5);
        }
        int strokes = Integer.parseInt(args[1]);
        for (int n = 0; n < strokes; n++) {
            float x = (n % 20) / 20f, y = (n / 20) / 20f;
            client.down(0, x, y, 1f);
            for (int i = 1; i <= 10; i++) {
                client.move(0, x + i * 0.002f, y, 1f);
                if (n % 2 == 0) {
                    Thread.sleep(1);
                }
            }
            client.up(0, x + 0.02f, y, 1f);
        }
        Thread.sleep(1000);         // two heartbeats, to report the counts
        client.hover(0, 0.3f, 0.3f);
        client.click(0, 0.3f, 0.3f);
        Thread.sleep(400);
        System.out.println("picture crc: " + picture.crc() + " after " + picture.count);
        System.out.println("round trip ms: " + client.roundTripMs());
        client.down(0, 0.5f, 0.5f, 1f);
        client.stop();              // leaves in the middle of a stroke
        Thread.sleep(300);
    }
}
