import com.terry.sketchpad.net.BridgeClient;

/** Draws strokes with the tablet app's real network code. Used by test_interop.py. */
public final class InteropStrokes {
    public static void main(String[] args) throws Exception {
        BridgeClient client = new BridgeClient("self-test", "Interop", new BridgeClient.Listener() {
            @Override public void onBridgeChanged() {
            }
        });
        client.setSurfaceSize(1280, 800);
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
        System.out.println("round trip ms: " + client.roundTripMs());
        client.down(0, 0.5f, 0.5f, 1f);
        client.stop();              // leaves in the middle of a stroke
        Thread.sleep(300);
    }
}
