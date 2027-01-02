package in.gowelmart.gpscamera;

import android.app.Activity;
import android.view.View;
import android.widget.FrameLayout;

import org.json.JSONObject;

/** Only the Purchase and the Warehouse app read barcodes with the phone's own camera (src/eye). */
final class Eye {
    static final boolean HERE = false;

    interface Told { void tell(JSONObject o); }

    Eye(Activity a, FrameLayout root) { }

    void open(int n, View web, JSONObject at, Told t) { }

    void warm() { }

    void place(int n, JSONObject at) { }

    void text(int n) { }

    void light(int n, boolean on) { }

    void saver(boolean on) { }
    void done(boolean on) { }
    void line(int n, float y, float x1, float x2) { }

    void mark(int colour, int ms) { }

    void close(int n) { }

    void stop(String why) { }
}
