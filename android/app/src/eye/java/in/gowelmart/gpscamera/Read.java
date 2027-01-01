package in.gowelmart.gpscamera;

import android.graphics.Rect;
import android.os.SystemClock;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Printed text in one picture, read on the phone itself (ML Kit with its model inside the app), only when the page asks. The manifest keeps ML Kit's usage reports off. */
final class Read {
    interface Out { void lines(JSONArray l, long ms); }      // null = it did not work

    private final ExecutorService job = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "text"); t.setPriority(Thread.MIN_PRIORITY); return t; });      // never in the way of the barcodes
    private TextRecognizer r;

    /** Loads the model, so that the first real picture does not wait for it. */
    void warm() { byte[] b = new byte[64 * 64 * 3 / 2]; java.util.Arrays.fill(b, (byte) 128); read(b, 64, 64, 0, (l, ms) -> { }); }

    /** nv21 = the picture, turn = how many degrees it has to be turned to stand upright. */
    void read(byte[] nv21, int w, int h, int turn, Out out) {
        long t0 = SystemClock.elapsedRealtime();
        try {
            job.execute(() -> {
                try {
                    if (r == null) r = TextRecognition.getClient(new TextRecognizerOptions.Builder().setExecutor(job).build());
                    r.process(InputImage.fromByteArray(nv21, w, h, turn, InputImage.IMAGE_FORMAT_NV21)).addOnCompleteListener(job, t -> {
                        JSONArray l = null;
                        try { if (t.isSuccessful()) l = lines(t.getResult()); } catch (Exception ignored) { }
                        out.lines(l, SystemClock.elapsedRealtime() - t0);
                    });
                } catch (Exception | OutOfMemoryError | LinkageError e) { android.util.Log.w("GoWelMart", "text: " + e); out.lines(null, SystemClock.elapsedRealtime() - t0); }
            });
        } catch (RejectedExecutionException e) { out.lines(null, 0); }
    }

    // [[text, how sure 0-100, x, y, w, h], ...] from top to bottom, and from left to right where lines stand beside each other
    private static JSONArray lines(Text t) throws org.json.JSONException {
        List<Text.Line> all = new ArrayList<>();
        for (Text.TextBlock b : t.getTextBlocks()) for (Text.Line l : b.getLines()) if (l.getBoundingBox() != null) all.add(l);
        Collections.sort(all, (a, b) -> Integer.compare(a.getBoundingBox().centerY(), b.getBoundingBox().centerY()));
        JSONArray o = new JSONArray();
        for (int i = 0; i < all.size(); ) {
            Rect f = all.get(i).getBoundingBox();
            int n = i + 1;
            while (n < all.size() && all.get(n).getBoundingBox().centerY() - f.centerY() < Math.min(f.height(), all.get(n).getBoundingBox().height()) / 2) n++;
            List<Text.Line> row = new ArrayList<>(all.subList(i, n));
            Collections.sort(row, (a, b) -> Integer.compare(a.getBoundingBox().left, b.getBoundingBox().left));
            for (Text.Line l : row) {
                Rect q = l.getBoundingBox();
                o.put(new JSONArray().put(l.getText()).put(Math.round(l.getConfidence() * 100)).put(q.left).put(q.top).put(q.width()).put(q.height()));
            }
            i = n;
        }
        return o;
    }

    void close() {
        try { job.execute(() -> { if (r != null) r.close(); r = null; }); } catch (RejectedExecutionException ignored) { }
        job.shutdown();
    }
}
