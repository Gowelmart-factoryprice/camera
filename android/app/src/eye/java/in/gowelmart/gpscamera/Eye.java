package in.gowelmart.gpscamera;

import android.graphics.Bitmap;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import java.util.HashMap;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.util.SizeF;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2CameraControl;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.CaptureRequestOptions;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.FocusMeteringResult;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.Range;
import android.util.Size;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.camera.core.AspectRatio;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import zxingcpp.BarcodeReader;

/** The phone's own camera on top of the page, for Scan QC. It only reads barcodes and tells the page every picture's result: the page decides what they mean. Nothing is saved or sent. */
final class Eye {
    static final boolean HERE = true;

    interface Told { void tell(JSONObject o); }

    private final Activity me;
    private final FrameLayout root;
    private final SharedPreferences mem;
    private final Read text = new Read();      // stays for the next opening: closing it in the middle of a reading ends the whole app
    private View web;
    private Look now;

    Eye(Activity a, FrameLayout root) {
        me = a;
        this.root = root;
        mem = a.getSharedPreferences("app", Context.MODE_PRIVATE);
    }

    private static final String BAD = "eyeBad" + BuildConfig.VERSION_CODE;

    /** Finds out about the phone's cameras ahead, so that the first opening does not wait for it. */
    void warm() {
        if (bad(BAD) < 2) try { ProcessCameraProvider.getInstance(me.getApplicationContext()); } catch (RuntimeException | LinkageError e) { android.util.Log.w("GoWelMart", "warm: " + e); }
    }

    // the app was closed twice while print was read: it is left out on this phone
    private void print(byte[] b, int w, int h, int turn, Read.Out out) {
        int bad = bad(BAD + "t");
        if (bad >= 2) { out.lines(null, 0); return; }
        bad(BAD + "t", bad + 1);
        Read.Out o = (l, ms) -> { mem.edit().remove(BAD + "t").apply(); out.lines(l, ms); };
        if (b == null) text.warm(o); else text.read(b, w, h, turn, o);
    }

    /** How often in a row the app was closed in the middle of it. Old troubles don't count: otherwise one bad moment keeps a phone on the slow web camera for a whole version. */
    private int bad(String k) {
        long l = System.currentTimeMillis() - mem.getLong(k + "at", 0);
        return l >= 0 && l < 600000 ? mem.getInt(k, 0) : 0;
    }

    private void bad(String k, int n) { mem.edit().putInt(k, n).putLong(k + "at", System.currentTimeMillis()).commit(); }

    private static void no(Told t, String why) { try { t.tell(new JSONObject().put("s", "busy").put("why", why)); } catch (JSONException ignored) { } }

    // ---- what the page asks for, all on the main thread. n = the page's number of this opening ----
    void open(int n, View web, JSONObject at, Told t) {
        if (now != null) now.end(null);
        this.web = web;
        // the app was closed twice in the middle of opening this camera: on this phone the page goes on with the web camera
        int bad = bad(BAD);
        if (bad >= 2) { no(t, "closed twice"); return; }
        bad(BAD, bad + 1);
        try { now = new Look(n, t); } catch (RuntimeException | LinkageError e) { android.util.Log.w("GoWelMart", "eye: " + e); no(t, String.valueOf(e)); return; }
        root.addView(now, root.indexOfChild(web) + 1, new FrameLayout.LayoutParams(0, 0));
        place(n, at);
        now.start();
    }

    /** x, y, w, h in the page's own units; vw = how many of them the page is wide. */
    void place(int n, JSONObject at) {
        if (now == null || now.n != n) return;
        double k = web.getWidth() / Math.max(1, at.optDouble("vw", 1));
        now.looks((float) (at.optDouble("r", 0) * k), at.optBoolean("light"), at.optBoolean("shape"));
        int x = (int) Math.round(at.optDouble("x") * k), y = (int) Math.round(at.optDouble("y") * k), w = (int) Math.round(at.optDouble("w") * k), h = (int) Math.round(at.optDouble("h") * k);
        Rect r = new Rect(x, y, x + w, y + h);
        boolean seen = w > 0 && h > 0 && r.intersect(0, 0, web.getWidth(), web.getHeight());
        now.setVisibility(seen ? View.VISIBLE : View.INVISIBLE);
        now.hid = !seen;
        if (at.has("saver")) saver(at.optBoolean("saver"));
        if (at.has("line") && !at.isNull("line")) now.line((float) at.optDouble("line", -1), now.from, now.to);
        if (!seen) return;
        // what hangs over the page's edge is cut off, the picture itself stays where it is
        FrameLayout.LayoutParams o = (FrameLayout.LayoutParams) now.getLayoutParams(), i = (FrameLayout.LayoutParams) now.in.getLayoutParams();
        if (o.leftMargin == r.left && o.topMargin == r.top && o.width == r.width() && o.height == r.height() && i.width == w && i.height == h) return;
        o.leftMargin = r.left;
        o.topMargin = r.top;
        o.width = r.width();
        o.height = r.height();
        o.gravity = Gravity.TOP | Gravity.LEFT;
        i.leftMargin = x - r.left;
        i.topMargin = y - r.top;
        i.width = w;
        i.height = h;
        i.gravity = Gravity.TOP | Gravity.LEFT;
        now.in.setLayoutParams(i);
        now.setLayoutParams(o);
    }

    /** One sharp picture is read for printed text. Answer: { id, l, i }. */
    void text(int n) { if (now != null && now.n == n) now.ask(); }

    /** Battery saver, kept on this phone. Off = full speed all the time and no pause by itself. */
    void saver(boolean on) {
        if (on == mem.getBoolean("saver", true)) return;
        mem.edit().putBoolean("saver", on).apply();
        if (now != null) now.save(on);
    }

    /** The page tells whether all of the box in view is read: only then the camera rests. */
    void done(boolean on) { if (now != null) now.done(on); }

    /** Barcode only: a red line over the picture at y (0 to 1 of its height), -1 = off. x1 and x2 = where it begins and ends, 0 to 1 of the width. */
    void line(int n, float y, float x1, float x2) { if (now != null && now.n == n) now.line(y, x1, x2); }

    void light(int n, boolean on) { if (now != null && now.n == n) now.press(on); }

    void mark(int colour, int ms) { if (now != null) now.top.mark(colour, ms); }

    void close(int n) { if (now != null && now.n == n) now.end(null); }

    /** The app goes to the back or another page comes. */
    void stop(String why) { if (now != null) now.end(why); }

    // ---- one opening of the camera ----
    @SuppressLint("ViewConstructor")
    private final class Look extends FrameLayout implements LifecycleOwner {
        final int n;
        final FrameLayout in;
        final Top top;
        private final Told told;
        private final PreviewView view;
        private final TextView zoom, lamp, shape;
        private float corner;
        private boolean lit, hasLamp;
        private final LifecycleRegistry life = new LifecycleRegistry(this);
        private final ExecutorService work = Executors.newSingleThreadExecutor();
        private final BarcodeReader reader, flat, quick;
        private BarcodeReader every, level;      // for the red line: all kinds of barcodes, in every direction and only level ones
        private final boolean weak = Runtime.getRuntime().availableProcessors() <= 4;
        private ProcessCameraProvider all;
        private Camera cam;
        private ImageAnalysis read;
        private boolean up;
        volatile boolean want;
        private float near;
        private volatile boolean over;
        private volatile int vw, vh;

        // ---- battery and heat ----
        volatile boolean hid;                                  // the rectangle is scrolled away
        private volatile boolean saving = mem.getBoolean("saver", true);
        private boolean paused, nap;                           // nap = the light is off only until bars come
        private TextView rest;
        private volatile int hot;                              // what Android says about the heat: 0 fine, 2 warm, 3 hot
        private volatile long seenAt, newAt;                   // last time bars, a code or print was there; last time something new was
        private long turnedAt;
        private long freshAt;                                  // last time the picture became another one
        private boolean fresh;
        private float[] refX, refY;
        private final List<String> known = new ArrayList<>();
        private Object heat;

        // ---- barcode only: like a laser scanner, one red line that a finger can move ----
        private volatile float line = -1, from = 0, to = 1;
        private boolean drags;
        private long lineAt;

        void line(float y, float x1, float x2) {
            if (drags) return;
            if (!(x1 >= 0 && x2 <= 1 && x2 - x1 >= .05f)) { x1 = 0; x2 = 1; }
            y = y >= 0 ? Math.max(.04f, Math.min(.96f, y)) : -1;
            if (y == line && x1 == from && x2 == to) return;
            from = x1;
            to = x2;
            if (line < 0 || y < 0) { want = false; tries = 0; freshAt = SystemClock.elapsedRealtime(); }
            line = y;
            top.line(y, x1, x2);
            aimLine(true);
        }

        private void drag(float py, boolean end) {
            if (line < 0 || vh == 0) return;
            long t = SystemClock.elapsedRealtime();
            line = Math.max(.04f, Math.min(.96f, py / vh));
            top.line(line, from, to);
            if (!end && t - lineAt < 150) return;
            lineAt = t;
            try { told.tell(new JSONObject().put("s", "line").put("y", Math.round(line * 1000) / 1000d).put("end", end)); } catch (JSONException ignored) { }
            if (end) aimLine(true);
        }

        /**
         * The phone's continuous focus and its brightness look at the surroundings of the line only, all the time. now = one extra search at once, because the line has moved.
         * A phone that can't do it keeps its normal focus.
         */
        @OptIn(markerClass = ExperimentalCamera2Interop.class)
        private void aimLine(boolean now) {
            if (cam == null || paused || vw == 0 || vh == 0) return;
            try {
                Camera2CameraControl k = Camera2CameraControl.from(cam.getCameraControl());
                if (line < 0) { k.clearCaptureRequestOptions(); cam.getCameraControl().cancelFocusAndMetering(); heldTill = 0; return; }
                Camera2CameraInfo i = Camera2CameraInfo.from(cam.getCameraInfo());
                Rect a = i.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                Integer af = i.getCameraCharacteristic(CameraCharacteristics.CONTROL_MAX_REGIONS_AF), ae = i.getCameraCharacteristic(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
                if (a != null && view.getWidth() > 0) {
                    // places of the part that the zoom shows: new phones count them in that part, older ones in the whole sensor
                    float z = Build.VERSION.SDK_INT >= 30 && i.getCameraCharacteristic(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null || cam.getCameraInfo().getZoomState().getValue() == null ? 1 : cam.getCameraInfo().getZoomState().getValue().getZoomRatio();
                    int turn = cam.getCameraInfo().getSensorRotationDegrees(getDisplay() == null ? Surface.ROTATION_0 : getDisplay().getRotation());
                    float mid = (from + to) / 2, half = Math.min(.2f, (to - from) / 2);
                    float[] p = place(vw * (mid - half), vh * Math.max(0, line - .06f), turn), q = place(vw * (mid + half), vh * Math.min(1, line + .06f), turn);
                    float aw = a.width() / z, ah = a.height() / z, ox = (a.width() - aw) / 2, oy = (a.height() - ah) / 2;
                    int x0 = at(ox + aw * Math.min(p[0], q[0]), a.width()), x1 = at(ox + aw * Math.max(p[0], q[0]), a.width()), y0 = at(oy + ah * Math.min(p[1], q[1]), a.height()), y1 = at(oy + ah * Math.max(p[1], q[1]), a.height());
                    if (x1 > x0 && y1 > y0) {
                        MeteringRectangle[] m = {new MeteringRectangle(x0, y0, x1 - x0, y1 - y0, MeteringRectangle.METERING_WEIGHT_MAX)};
                        CaptureRequestOptions.Builder o = new CaptureRequestOptions.Builder();
                        if (af != null && af > 0) o.setCaptureRequestOption(CaptureRequest.CONTROL_AF_REGIONS, m);
                        if (ae != null && ae > 0) o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_REGIONS, m);
                        k.setCaptureRequestOptions(o.build());
                        android.util.Log.i("GoWelMart", "line " + line + " focus area " + m[0]);
                    }
                }
                if (now) focus(vw * (from + to) / 2, vh * line, false);
            } catch (RuntimeException | LinkageError e) { android.util.Log.w("GoWelMart", "line: " + e); }
        }

        /** A point of the rectangle as a place in the camera's own 4:3 picture, 0 to 1. */
        private float[] place(float x, float y, int turn) {
            boolean side = turn % 180 != 0;
            float w = side ? 3 : 4, h = side ? 4 : 3, s = Math.max(vw / w, vh / h), u = .5f + (x - vw / 2f) / (w * s), v = .5f + (y - vh / 2f) / (h * s);
            switch (Math.floorMod(turn, 360)) {
                case 90: return new float[]{v, 1 - u};
                case 180: return new float[]{1 - u, 1 - v};
                case 270: return new float[]{1 - v, u};
                default: return new float[]{u, v};
            }
        }

        private int at(float v, int most) { return Math.max(0, Math.min(most - 1, Math.round(v))); }

        void ask() {
            if (line >= 0) { try { told.tell(new JSONObject().put("l", new JSONArray()).put("i", new JSONObject().put("line", line))); } catch (JSONException ignored) { } return; }
            newAt = askAt = SystemClock.elapsedRealtime();
            if (!paused) { want = true; return; }
            try { told.tell(new JSONObject().put("l", new JSONArray()).put("i", new JSONObject().put("pause", true))); } catch (JSONException ignored) { }
        }

        private volatile long askAt = -9999;
        private volatile int whole = -1;                       // what the page says: 1 = all of this box is read, 0 = something is missing, -1 = it never told (pages before app 1.7)

        void done(boolean on) { if (!on && whole == 1) freshAt = SystemClock.elapsedRealtime(); whole = on ? 1 : 0; }

        /** The page still wants something from this box: no rest then. */
        private boolean hungry(long t) { return t - askAt < 2000 && (whole == 0 || whole < 0 && t - freshAt < 15000); }

        void save(boolean on) { saving = on; if (!on && paused) wake(); }

        private void warmth() {
            if (Build.VERSION.SDK_INT < 29) return;
            try {
                PowerManager p = (PowerManager) me.getSystemService(Context.POWER_SERVICE);
                hot = p.getCurrentThermalStatus();
                PowerManager.OnThermalStatusChangedListener l = h -> { hot = h; android.util.Log.i("GoWelMart", "heat " + h); };
                p.addThermalStatusListener(l);
                heat = l;
            } catch (RuntimeException e) { android.util.Log.w("GoWelMart", "heat: " + e); }
        }

        /** Once a second: a long time without a box pauses the camera, one tap goes on. The page hears that it is still there. */
        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (over) return;
                long t = SystemClock.elapsedRealtime();
                if (!paused && up && saving && (t - Math.max(seenAt, touchedAt) > 60000 || t - Math.max(newAt, touchedAt) > 120000)) pause();
                if (up && (paused || hid)) try { told.tell(new JSONObject().put("c", new JSONArray()).put("i", new JSONObject().put(paused ? "pause" : "hid", true))); } catch (JSONException ignored) { }
                if (hot > 2 && lit) { nap = false; asked = true; light(false); }
                postDelayed(this, 1000);
            }
        };
        private long touchedAt;

        private void pause() {
            if (paused || all == null) return;
            paused = true;
            want = false;
            nap |= lit;
            if (lit) { lit = false; lamp.setTextColor(Color.WHITE); tell("light", "on", false); }
            if (rest == null) {
                rest = new TextView(me);
                rest.setText("Paused to save battery\nTap to go on");
                rest.setTextColor(Color.WHITE);
                rest.setTextSize(18);
                rest.setGravity(Gravity.CENTER);
                rest.setBackgroundColor(0xff10141c);
                rest.setOnClickListener(v -> wake());
                in.addView(rest, new LayoutParams(-1, -1));
            }
            rest.setVisibility(VISIBLE);
            rest.bringToFront();
            all.unbindAll();
            android.util.Log.i("GoWelMart", "camera paused");
            tell("pause", null, null);
        }

        private void wake() {
            if (!paused || over) return;
            paused = false;
            rest.setVisibility(GONE);
            touchedAt = seenAt = newAt = SystemClock.elapsedRealtime();
            tell("go", null, null);
            try { bind(mem.getBoolean("calm2", false)); } catch (Exception e) { broke(e); }
        }

        /** How long to wait after the last look. Full speed while something new is in view, few looks when all is read or nothing is there. */
        private long gap(long t) {
            long g = 30;
            if (line >= 0) return Math.max(saving && whole != 0 && t - freshAt > 20000 ? 120 : 0, hot > 2 ? 200 : hot > 1 ? 70 : 0);      // like a laser scanner: every picture
            if (saving && !want && tries == 0 && !hungry(t)) {
                long l = t - freshAt;
                if (l > 2500) g = hits > 0 && opens > 0 ? l > 10000 ? 120 : 30 : hits > 0 || !known.isEmpty() ? 280 : 200;
                else if (hits == 0 && known.isEmpty() && t - someAt > 3000) g = 150;      // the phone moves, but no box is there
            }
            if (text.busy && weak) g = Math.max(g, Math.max(130, 4 * cost));
            // a hot phone rests too, but not while a picture for the print is waited for
            return Math.max(g, want || tries > 0 ? hot > 2 ? 90 : 0 : hot > 2 ? 250 : hot > 1 ? 120 : 0);
        }

        /** Another picture than the one that was there? The same label in an unsteady hand stays below 16 to 19, another one is above 29. */
        private boolean other(ImageProxy q, int cx, int cy, int cw, int ch, int turn) {
            float[][] p = sides(q, cx, cy, cw, ch, turn, 4);
            if (refX != null && off(refX, p[0]) + off(refY, p[1]) < 18) return false;
            refX = p[0];
            refY = p[1];
            return true;
        }

        private float off(float[] a, float[] b) {
            int n = a.length, m = 24;
            float low = Float.MAX_VALUE;
            for (int s = -m; s <= m; s += 2) {
                float u = 0, v = 0, t = 0;
                int x0 = Math.max(0, -s), x1 = Math.min(n, n - s), c = x1 - x0;
                for (int x = x0; x < x1; x++) { u += a[x]; v += b[x + s]; }
                for (int x = x0; x < x1; x++) t += Math.abs(a[x] - u / c - b[x + s] + v / c);
                low = Math.min(low, t / c);
            }
            return low / n;
        }

        Look(int n, Told t) {
            super(me);
            this.n = n;
            told = t;
            setClickable(true);
            setBackgroundColor(Color.BLACK);
            in = new FrameLayout(me);
            view = new PreviewView(me);
            view.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);      // moves together with the page
            view.setScaleType(PreviewView.ScaleType.FILL_CENTER);
            in.addView(view, new LayoutParams(-1, -1));
            in.addView(top = new Top(me), new LayoutParams(-1, -1));
            addView(in, new LayoutParams(-1, -1));
            float d = getResources().getDisplayMetrics().density;
            zoom = round("Zoom", 0, d);
            zoom.setOnClickListener(v -> { near = near < 1.4f ? 1.5f : near < 1.9f ? 2 : near < 2.9f ? 3 : 1; zoom(true); });
            lamp = round("Light", 1, d);
            lamp.setText("\u26A1\uFE0E");
            lamp.setOnClickListener(v -> press(!lit));
            shape = round("Shape", 2, d);
            shape.setText("\u2922");
            shape.setOnClickListener(v -> tell("shape", null, null));
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner); }
            });
            // 0 = not chosen by a person: fits() finds it once the lens is known
            near = mem.getFloat("near2", 0);
            zoom(false);
            touch();
            // the IMEI first: bars of its kind that lie level take a tenth of the time of the search for everything in every direction
            reader = look(true, EnumSet.of(BarcodeReader.Format.EAN_13, BarcodeReader.Format.EAN_8, BarcodeReader.Format.UPC_A, BarcodeReader.Format.CODE_128, BarcodeReader.Format.CODE_39, BarcodeReader.Format.QR_CODE, BarcodeReader.Format.DATA_MATRIX));
            flat = look(false, reader.getOptions().getFormats());
            quick = look(false, EnumSet.of(BarcodeReader.Format.CODE_128));
            life.setCurrentState(Lifecycle.State.CREATED);
        }

        // a round button on the picture, counted from the lower right corner
        private TextView round(String name, int place, float d) {
            TextView b = new TextView(me);
            int s = Math.round(48 * d), gap = Math.round(10 * d);
            b.setTextColor(Color.WHITE);
            b.setTextSize(place == 0 ? 14 : 20);
            b.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0x99000000);
            b.setBackground(g);
            b.setContentDescription(name);
            if (place > 0) b.setVisibility(GONE);
            LayoutParams l = new LayoutParams(s, s, Gravity.BOTTOM | Gravity.RIGHT);
            l.setMargins(0, 0, gap + place * (s + gap), gap);
            addView(b, l);
            return b;
        }

        /** What the page wants to see: rounded corners, and the buttons that it does not draw itself. */
        void looks(float r, boolean light, boolean form) {
            if (r != corner) { corner = r; setClipToOutline(r > 0); invalidateOutline(); }
            hasLamp = light;
            lamp.setVisibility(light && cam != null && cam.getCameraInfo().hasFlashUnit() ? VISIBLE : GONE);
            shape.setVisibility(form ? VISIBLE : GONE);
            ((LayoutParams) shape.getLayoutParams()).gravity = Gravity.TOP | Gravity.RIGHT;
            ((LayoutParams) shape.getLayoutParams()).setMargins(0, Math.round(10 * getResources().getDisplayMetrics().density), Math.round(10 * getResources().getDisplayMetrics().density), 0);
        }

        private BarcodeReader look(boolean all, java.util.Set<? extends BarcodeReader.Format> kinds) {
            BarcodeReader.Options o = new BarcodeReader.Options();
            o.setFormats(kinds);
            o.setTryHarder(true);
            o.setTryRotate(all);
            o.setTryInvert(false);
            o.setTryDownscale(all);
            o.setMinLineCount(3);      // not less: a tilted, blurred product barcode was then read as another one
            o.setMaxNumberOfSymbols(12);
            return new BarcodeReader(o);
        }

        @NonNull
        @Override
        public Lifecycle getLifecycle() { return life; }

        private void tell(String s, String k, Object v) {
            try { JSONObject o = new JSONObject().put("s", s); if (k != null) o.put(k, v); told.tell(o); } catch (JSONException ignored) { }
        }

        void start() {
            life.setCurrentState(Lifecycle.State.RESUMED);
            touchedAt = seenAt = newAt = SystemClock.elapsedRealtime();
            warmth();
            postDelayed(tick, 1000);
            // the page gives up after 4 s and stays on its slow web camera. The app knows better whether the camera is still coming, so it says itself when it does not
            tell("asking", null, null);
            postDelayed(() -> { if (!over && !up) { if (why == null) why = "no picture in 9 s"; end("busy"); } }, 9000);
            ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(me.getApplicationContext());
            f.addListener(() -> {
                if (over) return;
                try { all = f.get(); bind(mem.getBoolean("calm2", false)); } catch (Exception e) { broke(e); }
            }, ContextCompat.getMainExecutor(me));
        }

        private void broke(Exception e) {
            android.util.Log.w("GoWelMart", "camera: " + e);
            why = String.valueOf(e);
            if (up) end("busy"); else once();
        }

        private String why;
        private int binds;
        private boolean soon;

        /**
         * The camera did not open. Mostly somebody is just letting go of it: the page's own camera (Take photo), another app, or the phone has only now come back to this app.
         * Also the state that a new opening hears first can be the error of the last one. So it is asked for again a few times before the page has to take its slow web camera.
         */
        private void once() {
            if (soon || over) return;
            soon = true;
            postDelayed(() -> {
                soon = false;
                if (over || up || paused) return;
                if (++binds > 4 || all == null) { end("busy"); return; }
                android.util.Log.i("GoWelMart", "camera again, " + why);
                try { bind(mem.getBoolean("calm2", false)); } catch (Exception | LinkageError e) { why = String.valueOf(e); once(); }
            }, binds == 0 ? 500 : 1300);
        }

        private ResolutionSelector size(int w, int h) {
            // the whole sensor is 4:3, and the page's rectangle is nearly square: 16:9 would only throw points away
            return new ResolutionSelector.Builder().setAspectRatioStrategy(new AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(new ResolutionStrategy(new Size(w, h), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build();
        }

        // ---- focus: the phone's own continuous focus, and what it says about itself ----
        private volatile int af = -1;
        private volatile float lens;      // 1 / metres, the larger the nearer; 0 = not told
        private float nearest;             // the same for the nearest distance that can be sharp
        private final CameraCaptureSession.CaptureCallback said = new CameraCaptureSession.CaptureCallback() {
            private int mode = -1;
            @Override
            public void onCaptureCompleted(@NonNull CameraCaptureSession s, @NonNull CaptureRequest q, @NonNull TotalCaptureResult o) {
                Integer a = o.get(CaptureResult.CONTROL_AF_STATE), m = o.get(CaptureResult.CONTROL_AF_MODE);
                Float d = o.get(CaptureResult.LENS_FOCUS_DISTANCE);
                af = a == null ? -1 : a;
                lens = d == null ? 0 : d;
                Long e = o.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                shutter = e == null ? 0 : e;
                if (m != null && m != mode) android.util.Log.i("GoWelMart", "focus mode " + (mode = m) + " nearest " + nearest);
            }
        };

        /**
         * The zoom that shows about 13 cm, a whole label, from a distance at which this lens can be sharp.
         * Many main cameras can't focus nearer than 10 cm, those with large sensors not nearer than 20 cm: these need more zoom, so that nobody goes too near.
         */
        @OptIn(markerClass = ExperimentalCamera2Interop.class)
        private float fits(CameraInfo i) {
            try {
                Camera2CameraInfo c = Camera2CameraInfo.from(i);
                Float n = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
                float[] f = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                SizeF s = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                nearest = n == null || n < 2 ? 0 : n;      // less than that is no real answer
                if (nearest <= 0 || f == null || f.length == 0 || s == null) return 1.5f;
                float wide = 1.3f / nearest * Math.min(s.getWidth(), s.getHeight()) / f[0], z = wide / .13f;
                android.util.Log.i("GoWelMart", "nearest " + 100 / nearest + " cm, zoom " + z);
                return z < 1.7f ? 1.5f : 2;      // never 1: people then hold the box too near, and the picture is soft
            } catch (RuntimeException e) { return 1.5f; }
        }

        @OptIn(markerClass = ExperimentalCamera2Interop.class)
        private void listen(Preview.Builder b) { new Camera2Interop.Extender<>(b).setSessionCaptureCallback(said); }

        private long heldTill, tappedAt, blurSince, codeSeen, sharpened;

        /** One focus on a point, held for some seconds; then the continuous focus goes on. */
        private void focus(float x, float y, boolean finger) {
            if (cam == null) return;
            long t = SystemClock.elapsedRealtime();
            heldTill = t + (finger ? 5000 : 2000);
            sharpened = t;
            if (finger) { tappedAt = t; top.aim(x, y); }
            FocusMeteringAction a = new FocusMeteringAction.Builder(view.getMeteringPointFactory().createPoint(x, y), finger ? FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE : FocusMeteringAction.FLAG_AF).setAutoCancelDuration(finger ? 5 : 2, TimeUnit.SECONDS).build();
            ListenableFuture<FocusMeteringResult> f = cam.getCameraControl().startFocusAndMetering(a);
            f.addListener(() -> {
                boolean good = false;
                try { good = f.get().isFocusSuccessful(); } catch (Exception ignored) { }
                if (!over && finger && tappedAt == t) top.aimed(good);
            }, ContextCompat.getMainExecutor(me));
        }

        /** After every picture, on the main thread. */
        private void watch(boolean blurred, boolean code, float x, float y, boolean bars) {
            long t = SystemClock.elapsedRealtime();
            if (code) codeSeen = t;
            if (!blurred || code) { blurSince = 0; top.say(hot > 2 ? "The phone is hot. Scanning slower" : tilt ? "Bright spot. Tilt the box a little" : null); return; }
            if (blurSince == 0) blurSince = t;
            long l = t - blurSince;
            // the box moved after the tap: don't keep a focus that is wrong now
            if (t < heldTill && l > 700 && t - sharpened > 1500) { heldTill = 0; cam.getCameraControl().cancelFocusAndMetering(); }
            // the continuous focus sometimes stays on the wrong distance: one look by itself, never while the phone is searching
            if (l > (bars ? 500 : 900) && t - codeSeen > 900 && t - sharpened > 3500 && af != CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN && af != CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN) focus(x * vw, y * vh, false);
            boolean close = nearest > 0 && lens > .85f * nearest;
            if (l > (close ? 800 : 2500)) top.say(close ? "Too close. Move back a little" : "Not sharp. Move back a little");
        }

        private void bind(boolean calm) throws Exception {
            if (paused) return;
            CameraSelector way = all.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
            CameraInfo i = all.getCameraInfo(way);
            Range<Integer> even = new Range<>(30, 30);
            Preview.Builder b = new Preview.Builder().setResolutionSelector(size(1440, 1080));
            // in a dim shop phones otherwise take slow pictures, which blur with every move of the hand
            if (i.getSupportedFrameRateRanges().contains(even)) b.setTargetFrameRate(even);
            listen(b);
            if (near == 0) near = fits(i); else fits(i);
            Preview p = b.build();
            read = new ImageAnalysis.Builder().setResolutionSelector(calm ? size(1600, 1200) : size(2560, 1920)).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
            count = 0;
            read.setAnalyzer(work, this::picture);
            all.unbindAll();
            p.setSurfaceProvider(view.getSurfaceProvider());
            cam = all.bindToLifecycle(this, way, p, read);
            turned();
            zoom(false);
            if (line >= 0) postDelayed(() -> { if (!over) aimLine(false); }, 300);
            if (hasLamp && cam.getCameraInfo().hasFlashUnit()) lamp.setVisibility(VISIBLE);
            cam.getCameraInfo().getCameraState().observe(this, s -> {
                CameraState.StateError e = s.getError();
                if (e == null || over) return;
                android.util.Log.w("GoWelMart", "camera state " + e.getCode());
                if (up) { end("end"); return; }
                why = "camera state " + e.getCode();
                once();
            });
        }

        private void turned() {
            if (read != null) read.setTargetRotation(me.getWindowManager().getDefaultDisplay() == null ? Surface.ROTATION_0 : me.getWindowManager().getDefaultDisplay().getRotation());
        }

        @Override
        protected void onLayout(boolean c, int l, int t, int r, int b) {
            super.onLayout(c, l, t, r, b);
            vw = in.getWidth();
            vh = in.getHeight();
            if (c && line >= 0) post(() -> { if (!over) aimLine(false); });
            turned();
        }

        private boolean asked, mine;      // asked = the light is no longer switched by itself in this opening, mine = it was
        private boolean tilt;
        private long darkSince, barsSince, litAt;
        private volatile long shutter;

        /** A person pressed the light button: this counts, also at the next opening. */
        void press(boolean on) {
            touchedAt = SystemClock.elapsedRealtime();
            nap = false;
            if (on == lit) return;
            asked = true;
            mine = false;
            mem.edit().putInt("lamp", on ? 1 : 2).apply();
            light(on);
        }

        /**
         * With the light the pictures are shorter and sharper, also in a lit room. It goes on by itself, once: in the dark, when the phone takes long pictures,
         * or when bars are there and no IMEI was read for a second. Too much glare: off again, and it stays off.
         */
        private void lamp(int m, double glare, boolean bars, boolean imei) {
            long t = SystemClock.elapsedRealtime();
            int kept = mem.getInt("lamp", 0);
            if (nap && bars && hot < 3) { nap = false; litAt = t; light(true); return; }
            if (saving && lit && t - Math.max(seenAt, touchedAt) > 12000) { nap = true; light(false); return; }
            if (hot > 2) return;
            if (!asked && kept != 0) { asked = true; if (kept == 1) light(true); return; }
            if (imei || !bars) barsSince = 0; else if (barsSince == 0) barsSince = t;
            if (mine && lit && glare > .12 && barsSince != 0 && t - litAt > 2000 && t - barsSince > 2000) { mine = false; light(false); return; }
            // one bright spot hides a part of the label: another angle moves it away
            tilt = lit && glare > .015 && barsSince != 0 && t - barsSince > 1500;
            if (asked) return;
            if (m >= 50 && shutter < 20000000) darkSince = 0; else if (darkSince == 0) darkSince = t;
            if (darkSince != 0 && t - darkSince > 800 || barsSince != 0 && t - barsSince > 1000) { asked = mine = true; litAt = t; light(true); }
        }

        void light(boolean on) {
            if (cam == null || !cam.getCameraInfo().hasFlashUnit()) return;
            if (paused) { nap = on; return; }
            try {      // half the light where the phone can do it, and a darker picture with it: the bright spot on shiny labels stays small
                CameraInfo c = cam.getCameraInfo();
                if (c.isTorchStrengthSupported()) cam.getCameraControl().setTorchStrengthLevel(Math.max(1, c.getMaxTorchStrengthLevel() / 2));
                androidx.camera.core.ExposureState e = c.getExposureState();
                if (e.isExposureCompensationSupported()) cam.getCameraControl().setExposureCompensationIndex(on ? Math.max(e.getExposureCompensationRange().getLower(), (int) Math.round(-1 / e.getExposureCompensationStep().doubleValue())) : 0);
            } catch (RuntimeException e) { android.util.Log.w("GoWelMart", "light: " + e); }
            ListenableFuture<Void> f = cam.getCameraControl().enableTorch(on);
            f.addListener(() -> { if (over || paused) return; lit = on; lamp.setTextColor(on ? 0xffffe14d : Color.WHITE); tell("light", "on", on); }, ContextCompat.getMainExecutor(me));
        }

        private void zoom(boolean keep) {
            if (near == 0) return;
            near = Math.max(1, Math.min(6, near));
            zoom.setText(String.format(Locale.ROOT, Math.abs(near - Math.round(near)) < .05f ? "%.0fx" : "%.1fx", near));
            if (keep) mem.edit().putFloat("near2", near).apply();
            if (cam == null) return;
            androidx.camera.core.ZoomState z = cam.getCameraInfo().getZoomState().getValue();
            float most = z == null ? near : z.getMaxZoomRatio();
            cam.getCameraControl().setZoomRatio(Math.min(near, most));
            if (line >= 0 && keep) postDelayed(() -> { if (!over) aimLine(true); }, 250);
        }

        @SuppressLint("ClickableViewAccessibility")
        private void touch() {
            ScaleGestureDetector two = new ScaleGestureDetector(me, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(@NonNull ScaleGestureDetector d) { near *= d.getScaleFactor(); zoom(false); return true; }
                @Override
                public void onScaleEnd(@NonNull ScaleGestureDetector d) { zoom(true); }
            });
            GestureDetector one = new GestureDetector(me, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onSingleTapUp(@NonNull MotionEvent e) {
                    if (line >= 0) drag(e.getY(), true); else focus(e.getX(), e.getY(), true);
                    return true;
                }

                @Override
                public boolean onScroll(MotionEvent a, @NonNull MotionEvent b, float x, float y) {
                    if (line < 0) return false;
                    drags = true;
                    drag(b.getY(), false);
                    return true;
                }
            });
            in.setOnTouchListener((v, e) -> { touchedAt = SystemClock.elapsedRealtime(); two.onTouchEvent(e); if (!two.isInProgress()) one.onTouchEvent(e);
                if (drags && (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL)) { drags = false; drag(e.getActionMasked() == MotionEvent.ACTION_UP ? e.getY() : line * vh, true); }
                return true; });
        }

        // ---- every picture, on its own thread ----
        private int reds;

        /** Is the middle of a code over the line? */
        private boolean on(float x, float x1, float x2) { return x >= x1 - .01f && x <= x2 + .01f; }

        /** From where and how high, in points of the upright picture: "half" of its height above and below the line. */
        private int[] belt(float at, float half, int h) {
            int y = Math.max(0, Math.round((at - half) * h)) & ~1;
            return new int[]{y, Math.min(h - y, Math.round((at + half) * h) - y) & ~1};
        }

        /** These rows of the upright picture, over its whole width, in the camera's own one. */
        private Rect part(int cx, int cy, int cw, int ch, int turn, int y, int h) {
            switch (Math.floorMod(turn, 360)) {
                case 90: return new Rect(cx + y, cy, cx + y + h, cy + ch);
                case 180: return new Rect(cx, cy + ch - y - h, cx + cw, cy + ch - y);
                case 270: return new Rect(cx + cw - y - h, cy, cx + cw - y, cy + ch);
                default: return new Rect(cx, cy + y, cx + cw, cy + y + h);
            }
        }

        private long last, cost, glance;
        private boolean rests;
        private int count, seq;
        private long tiltAt = -9999, someAt;
        private final long[] took = new long[10];

        private void picture(ImageProxy p) {
            try (ImageProxy q = p) {
                long t0 = SystemClock.elapsedRealtime();
                if (over || vw == 0 || hid && up || t0 - glance < (rests ? 60 : 20)) return;      // at rest every second picture is enough
                glance = t0;
                // only the part that is seen in the rectangle
                int w = q.getWidth(), h = q.getHeight(), turn = q.getImageInfo().getRotationDegrees();
                boolean side = turn % 180 != 0;
                float a = side ? vh : vw, b = side ? vw : vh, s = Math.max(a / w, b / h);
                int cw = Math.min(w, Math.round(a / s)) & ~1, ch = Math.min(h, Math.round(b / s)) & ~1, cx = (w - cw) / 2 & ~1, cy = (h - ch) / 2 & ~1;
                q.setCropRect(new Rect(cx, cy, cx + cw, cy + ch));
                if (someAt == 0) someAt = freshAt = t0;
                // every picture is compared with the last one: this costs next to nothing, reading it does
                if (other(q, cx, cy, cw, ch, turn)) { freshAt = t0; fresh = true; turnedAt = t0; }
                else if (turnedAt > 0 && t0 - turnedAt > 500) { turnedAt = 0; freshAt = t0; fresh = true; }      // and once more when it has come to rest: only now print can be read
                long wait = gap(t0);
                rests = wait > 60;
                if (t0 - last < wait) {
                    if (hot > 1 || text.busy && weak || hits > 0 || !known.isEmpty() || t0 - last < 60 || how(q, cx, cy, cw, ch, turn).optInt("st") < 1) return;
                    freshAt = t0;      // bars have just come into view
                }
                last = t0;
                // in turn: everything in every direction, the quick one, everything level, the quick one
                int step = seq++ % 4;
                float pw = side ? ch : cw, ph = side ? cw : ch, at = line, x1 = from, x2 = to;
                boolean red = at >= 0, all = !red && (step == 0 || step == 2 && t0 - tiltAt < 2000);
                List<BarcodeReader.Result> l;
                int down = 0, down2 = 0, strip = 0;      // results of the strips around the line lie this much lower in the picture
                Rect belt = null;
                if (red) {
                    int uh = (int) ph;
                    if (every == null) { every = look(true, ANY); level = look(false, ANY); }
                    int[] y = belt(at, .11f, uh);
                    q.setCropRect(belt = part(cx, cy, cw, ch, turn, y[0], y[1]));
                    l = new ArrayList<>(level.read(q));
                    down = y[0];
                    strip = l.size();
                    boolean hit = false;
                    for (BarcodeReader.Result x : l) hit |= x.getPosition().getTopLeft().y + down <= at * uh + 2 && x.getPosition().getBottomLeft().y + down >= at * uh - 2 && on((x.getPosition().getTopLeft().x + x.getPosition().getBottomRight().x) / 2f / pw, x1, x2);
                    // upright ones and tall codes: a higher part in every direction, in every third picture
                    if (!hit && reds++ % 3 == 0) {
                        y = belt(at, .3f, uh);
                        q.setCropRect(part(cx, cy, cw, ch, turn, y[0], y[1]));
                        l.addAll(every.read(q));
                        down2 = y[0];
                    }
                    q.setCropRect(new Rect(cx, cy, cx + cw, cy + ch));
                } else l = (all ? reader : step == 2 ? flat : quick).read(q);
                JSONArray c = new JSONArray();
                List<float[]> lines = new ArrayList<>();
                List<String> keys = new ArrayList<>();
                List<JSONArray> far = new ArrayList<>();
                int no = 0;
                for (BarcodeReader.Result r : l) {
                    String k = kind(r.getFormat().name()), x = r.getText();
                    int dy = no++ < strip ? down : down2;
                    if (k == null || x == null || x.isEmpty() || red && keys.contains(x)) continue;
                    BarcodeReader.Position o = r.getPosition();
                    Point tl = o.getTopLeft(), tr = o.getTopRight(), br = o.getBottomRight(), bl = o.getBottomLeft();
                    if (dy > 0) for (Point y : new Point[]{tl, tr, br, bl}) y.y += dy;
                    JSONArray one = new JSONArray().put(x).put(k).put((tl.x + br.x) / 2f / pw).put((tl.y + br.y) / 2f / ph).put(Math.round(Math.toDegrees(Math.atan2(tr.y - tl.y, tr.x - tl.x)))).put(corners(tl.x / pw, tl.y / ph, tr.x / pw, tr.y / ph, br.x / pw, br.y / ph, bl.x / pw, bl.y / ph));
                    if (red && (Math.min(Math.min(tl.y, tr.y), Math.min(bl.y, br.y)) > at * ph + 2 || Math.max(Math.max(tl.y, tr.y), Math.max(bl.y, br.y)) < at * ph - 2 || !on((tl.x + br.x) / 2f / pw, x1, x2))) { far.add(one); continue; }
                    c.put(one);
                    angle = Math.round(Math.toDegrees(Math.atan2(tr.y - tl.y, tr.x - tl.x)));
                    keys.add(x);
                    if (Math.abs(angle) > 30 && Math.abs(angle) < 150) tiltAt = t0;
                    lines.add(new float[]{tl.x / pw, tl.y / ph, tr.x / pw, tr.y / ph, br.x / pw, br.y / ph, bl.x / pw, bl.y / ph});
                }
                boolean code = c.length() > 0;      // with the line: one that it crosses
                for (JSONArray x : far) c.put(x);
                long first = SystemClock.elapsedRealtime() - t0;
                JSONObject i = how(q, cx, cy, cw, ch, turn);
                moved(q, cx, cy, cw, ch, turn);
                long tl = SystemClock.elapsedRealtime();
                // a strong phone looks as often as fits into 70 ms, at other places and in other ways
                if (red) { vain = 0; opens = 0; i.put("line", at); }
                else for (int k = weak ? 1 : hot > 2 ? 1 : hot > 1 ? 2 : 6, v = -1; k > 0 && v != vain && (k > 4 || SystemClock.elapsedRealtime() - tl < 70); k--) { v = vain; again(quick, q, cx, cy, cw, ch, turn, c, lines, keys); }

                if (hits > 0 || !keys.isEmpty()) { someAt = t0; seenAt = t0; }
                for (String k : keys) if (!known.contains(k)) { freshAt = newAt = t0; known.add(k); fineMiss = 0; }
                if (keys.isEmpty() && hits == 0) { if (t0 - someAt > 1500) known.clear(); } else if (known.size() > 40) known.clear();
                i.put("fresh", fresh).put("hot", hot).put("saver", saving);
                fresh = false;

                long ms = cost = SystemClock.elapsedRealtime() - t0;      // while print is read, a weak phone looks for barcodes less often: both would only wait for each other
                i.put("ms", ms).put("read", first).put("all", all).put("w", Math.round(pw)).put("h", Math.round(ph));
                code |= !red && c.length() > 0;
                blur = (!code || vain > (weak ? 3 : 12)) && (red ? blurred(q, belt.left, belt.top, belt.width(), belt.height(), turn) : blurred(q, cx, cy, cw, ch, turn));
                // bars can often still be read where small print can't: after two looks that found no print the focus is looked after as if there was no code
                boolean dull = !red && code && blanks > 1 && blurred(q, cx, cy, cw, ch, turn);
                boolean soft = blur || dull, missing = dull || vain > (weak ? 3 : 12);
                // how long a code takes from the moment its bars are sharp in view
                if (code) codeAt = t0;
                if (i.optInt("st") > 1) { gone = 0; if (barsAt == 0 && (code || !blurred(q, cx, cy, cw, ch, turn))) barsAt = t0; }
                else if (barsAt > 0 && !code && ++gone > 8) { barsAt = 0; gone = 0; }
                i.put("sharp", barsAt > 0 ? SystemClock.elapsedRealtime() - barsAt : -1);
                int n = 0;
                for (String k : keys) if (imei(k)) n++;
                if (n > 1) bothAt = t0;
                boolean sure = n > 0;
                i.put("af", af).put("blur", blur);
                JSONObject m = new JSONObject().put("c", c).put("i", i);
                if (all && count < took.length) took[count] = first;
                if (all) count++;
                boolean slow = all && count == took.length && w > 1600 && mid() > 260;
                boolean good = code;
                me.runOnUiThread(() -> {
                    if (over) return;
                    if (!up) { up = true; why = null; mem.edit().remove(BAD).apply(); postDelayed(() -> { if (!over) ready(); }, weak ? 1800 : 300); tell("up", "light", cam != null && cam.getCameraInfo().hasFlashUnit()); }
                    told.tell(m);
                    top.go(goX, goY);
                    top.show(lines, keys, SystemClock.uptimeMillis() - (SystemClock.elapsedRealtime() - t0));
                    lamp(i.optInt("m", 255), i.optDouble("g"), i.optInt("st") > 1, red ? good : sure);
                    watch(soft, good && !missing, red ? (x1 + x2) / 2 : (float) i.optDouble("ax", .5), red ? at : (float) i.optDouble("ay", .5), i.optInt("st") > 1);
                    // a phone that needs long for so many points reads smaller pictures from now on
                    if (slow && !paused) { mem.edit().putBoolean("calm2", true).apply(); try { bind(true); } catch (Exception e) { broke(e); } }
                });
                if (!red && (want || tries > 0)) pick(q, cx, cy, cw, ch, turn);
                wrong = 0;
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                android.util.Log.w("GoWelMart", "picture: " + e);
                if (++wrong == 5) me.runOnUiThread(() -> { why = String.valueOf(e); end("busy"); });
            }
        }

        // ---- printed text: the sharper of two pictures, on a thread of its own ----
        private float angle;
        private int wrong, tries, pw, ph, pt, texts, ox, oy, fw, fh;
        private long asks, taken;
        private long best;
        private byte[] pic;

        private volatile long lookAt = -99999, labelAt = -9999;      // since when a look at print is at work (-99999 = none), last time a label was read
        private volatile int blanks;                                  // looks at the whole label in a row that found no print: then the sharpest of more pictures is taken
        private volatile int fineMiss;                                // close looks for the storage that found none

        private void pick(ImageProxy q, int cx, int cy, int cw, int ch, int turn) {
            long now = SystemClock.elapsedRealtime();
            // one look after the other: a second one would only stand in the queue, and its picture would be old
            if (tries == 0 && now - lookAt < 15000) return;
            // sharp bars without a number yet: print waits a moment, so that the whole phone works for the number
            if (want && tries == 0 && barsAt > 0 && now - codeAt > 3000 && now - barsAt < 300) return;
            if (want) { want = false; tinyNow = tinyAt; tinyAt = null; tries = barsAt > 0 ? blanks > 0 && !weak ? 4 : 2 : 1; best = -1; pic = null; waited = 0; asks = SystemClock.elapsedRealtime(); texts++; }
            if (blur && ++waited < 10 && now - asks < 400) return;      // a moment for the focus, never long: with glare or on a hot phone ten pictures took seconds
            int wx = cx, wy = cy, ww = cw, wh = ch;
            boolean lies = turn % 180 != 0;
            int uw = lies ? ch : cw, uh = lies ? cw : ch, ux = 0, uy = 0;
            // the label was read and bars are there, but not both IMEIs: every third look is a quick one at just these lines, because the digits are printed there too
            boolean strip = texts % 3 == 1 && barsAt > 0 && opens > 0 && now - bothAt > 2500 && now - labelAt < (weak ? 30000 : 6000);
            // the label was read but not its storage: once more only the lines around the colour, enlarged
            float[] tz = tinyNow;
            boolean fine = tz != null && asks - tinyMs < 3000 && (fineMiss < 2 || texts % 4 == 0);
            if (fine) strip = false;
            float[] z = fine ? new float[]{within(tz[0] + goX - tz[4]), within(tz[1] + goY - tz[5]), within(tz[2] + goX - tz[4]), within(tz[3] + goY - tz[5])} : strip ? lines(uw, uh) : area;
            fine &= z[2] - z[0] > .05f && z[3] - z[1] > .02f;
            // big names have few edges and can lie outside of it
            if (z != null && (fine || strip || texts % 2 == 1) && (z[2] - z[0]) * (z[3] - z[1]) < .75f) {
                int ex = Math.round(z[2] * uw), ey = Math.round(z[3] * uh);
                ux = Math.round(z[0] * uw); uy = Math.round(z[1] * uh);
                int sw = ex - ux & ~1, sh = ey - uy & ~1, kx, ky;
                switch (Math.floorMod(turn, 360)) {
                    case 90: kx = uy; ky = uw - ux - sw; break;
                    case 180: kx = uw - ux - sw; ky = uh - uy - sh; break;
                    case 270: kx = uh - uy - sh; ky = ux; break;
                    default: kx = ux; ky = uy;
                }
                cx += Math.max(0, kx); cy += Math.max(0, ky); cw = lies ? sh : sw; ch = lies ? sw : sh;
            }
            ImageProxy.PlaneProxy y = q.getPlanes()[0];
            ByteBuffer d = y.getBuffer();
            int row = y.getRowStride();
            long s = 0;
            for (int r = ch / 8; r < ch * 7 / 8; r += 9) for (int x = cw / 8, k = (cy + r) * row + cx; x < cw * 7 / 8; x += 3) { int v = (d.get(k + x) & 255) - (d.get(k + x + 1) & 255); s += v * v; }
            if (s > best) {
                best = s;
                taken = last;      // when this picture came, not when its barcodes were done: the page compares it with the bars before and after
                ox = ux; oy = uy; fw = uw; fh = uh; atX = goX; atY = goY;
                if (pic == null || pw != cw || ph != ch) { pic = new byte[cw * ch * 3 / 2]; Arrays.fill(pic, cw * ch, pic.length, (byte) 128); }
                pw = cw;
                ph = ch;
                pt = turn;
                for (int r = 0; r < ch; r++) { d.position((cy + r) * row + cx); d.get(pic, r * cw, cw); }
                d.rewind();
                shrink(d, row, wx, wy, ww, wh);
            }
            if (--tries > 0) return;
            byte[] b = pic;
            long t1 = SystemClock.elapsedRealtime(), t2 = asks, t3 = taken;
            pic = null;
            int w = fw, h = fh, mx = ox, my = oy, a = pw, c = ph, e = pt, smw = sw, smh = sh;
            byte[] sb = small;
            small = null;
            float ax = atX, ay = atY;
            boolean isStrip = strip, isFine = fine;
            java.util.concurrent.atomic.AtomicBoolean said = new java.util.concurrent.atomic.AtomicBoolean();
            // the lines belong to the picture turned by "lean" degrees; the frames on the screen are turned back
            Say say = (l, lean, ms, quick) -> {
                if (!said.compareAndSet(false, true)) return;
                me.runOnUiThread(() -> {
                    if (over) return;
                    boolean flat = lean % 180 != 0;
                    if (l != null) try { top.print(upright(l, lean, w, h), w, h, ax, ay); } catch (JSONException ignored) { }
                    try { told.tell(new JSONObject().put("l", l == null ? JSONObject.NULL : l).put("i", new JSONObject().put("w", flat ? h : w).put("h", flat ? w : h).put("turn", lean).put("imei", printed(l)).put("strip", isStrip).put("fine", isFine).put("small", quick).put("ms", ms).put("wait", t1 - t2).put("age", SystemClock.elapsedRealtime() - t3).put("part", mx > 0 || my > 0))); } catch (JSONException ignored) { }
                });
            };
            // no answer in time: the page may ask again
            me.runOnUiThread(() -> postDelayed(() -> say.say(null, 0, 0, false), weak ? 15000 : 6000));
            // the way that codes or print stood last comes first
            int seen = SystemClock.elapsedRealtime() - labelAt < 4000 ? face : SystemClock.elapsedRealtime() - codeAt < 3000 ? Math.floorMod(Math.round(angle / 90f) * 90, 360) : face;
            // a label with bars has no big letters, and when the small copy has just given them, the small print is next
            boolean skip = strip || fine || barsAt > 0 || SystemClock.elapsedRealtime() - bigAt < 1500 && seen == face;
            lookAt = t1;
            new Once(b, a, c, e, sb, smw, smh, w, h, mx, my, t1, ax, ay, fine, strip, blur, (l, lean, ms, quick) -> { lookAt = -99999; say.say(l, lean, ms, quick); }).go(seen, skip);
        }

        private volatile long bothAt = -9999;  // both IMEIs were read from bars
        private float atX, atY;
        private float[] wasX, wasY;

        /** The part with the bars that were seen, and the print right above and below them. */
        private float[] lines(int w, int h) {
            int x0 = w, y0 = h, x1 = 0, y1 = 0;
            for (int k = 0; k < opens; k++) { int i = open[k]; x0 = Math.min(x0, hx[i]); x1 = Math.max(x1, hx[i]); y0 = Math.min(y0, hy[i]); y1 = Math.max(y1, hy[i]); }
            float u = h * .045f;
            return new float[]{Math.max(0, x0 / (float) w - .12f), Math.max(0, (y0 - u) / h), Math.min(1, x1 / (float) w + .5f), Math.min(1, (y1 + u) / h)};
        }

        /** The picture's movement from one to the next, from its brightness by columns and by rows: frames around print that was read half a second ago go along with it. */
        private void moved(ImageProxy q, int cx, int cy, int cw, int ch, int turn) {
            float[][] p = sides(q, cx, cy, cw, ch, turn, 1);
            if (wasX != null) { goX += slide(wasX, p[0]) / N; goY += slide(wasY, p[1]) / N; }
            wasX = p[0];
            wasY = p[1];
        }

        private static final int N = 160;

        private float[][] sides(ImageProxy q, int cx, int cy, int cw, int ch, int turn, int step) {
            ByteBuffer d = q.getPlanes()[0].getBuffer();
            int[] to = ways(q.getPlanes()[0].getRowStride(), cx, cy, cw, ch, turn);
            boolean side = turn % 180 != 0;
            int w = side ? ch : cw, h = side ? cw : ch;
            float[] a = new float[N], b = new float[N];
            for (int y = step / 2; y < N; y += step) for (int x = 0, k = to[0] + y * h / N * to[2]; x < N; x++) a[x] += step * (d.get(k + x * w / N * to[1]) & 255);
            for (int y = 0; y < N; y++) for (int x = step / 2, k = to[0] + y * h / N * to[2]; x < N; x += step) b[y] += step * (d.get(k + x * w / N * to[1]) & 255);
            return new float[][]{a, b};
        }

        private float slide(float[] a, float[] b) {
            int n = a.length, m = 24, at = 0;
            float[] e = new float[2 * m + 1];
            float low = Float.MAX_VALUE;
            for (int s = -m; s <= m; s++) {
                float u = 0, v = 0, t = 0;
                int x0 = Math.max(0, -s), x1 = Math.min(n, n - s), c = x1 - x0;
                for (int x = x0; x < x1; x++) { u += a[x]; v += b[x + s]; }
                for (int x = x0; x < x1; x++) t += Math.abs(a[x] - u / c - b[x + s] + v / c);
                e[s + m] = t / c;
                if (e[s + m] < low) { low = e[s + m]; at = s; }
            }
            if (low > e[m] * .8f || Math.abs(at) == m) return 0;      // not clear: nothing has moved
            float l = e[at + m - 1], r = e[at + m + 1], c = l + r - 2 * low;
            return at + (c > 0 ? (l - r) / 2 / c : 0);
        }

        private volatile float[] tinyAt;       // x0 y0 x1 y1 and where the picture had moved to
        private float[] tinyNow;               // the same for the look that is being taken, maybe from two pictures
        private volatile long tinyMs;

        private float within(float v) { return Math.max(0, Math.min(1, v)); }

        private volatile int face;             // how the print stood the last time, 0 90 180 270
        private volatile long bigAt = -9999;
        private int spin, gone, miss;
        private volatile long barsAt, codeAt;  // since when sharp bars are in view (0 = none), last code

        /** One answer about print: big letters from a small copy at once, else all print of the full picture, in the direction in which it can be read. */
        private final class Once {
            final byte[] b, sb; final int a, c, e, smw, smh, w, h, mx, my; final long t0; final float ax, ay; final boolean fine, strip, soft; final Say say;
            JSONArray tiny; int best = -1, good;

            Once(byte[] b, int a, int c, int e, byte[] sb, int smw, int smh, int w, int h, int mx, int my, long t0, float ax, float ay, boolean fine, boolean strip, boolean soft, Say say) {
                this.b = b; this.a = a; this.c = c; this.e = e; this.sb = sb; this.smw = smw; this.smh = smh; this.w = w; this.h = h; this.mx = mx; this.my = my; this.t0 = t0; this.ax = ax; this.ay = ay; this.fine = fine; this.strip = strip; this.soft = soft; this.say = say;
            }

            long ms() { return SystemClock.elapsedRealtime() - t0; }

            void go(int first, boolean skip) {
                if (fine) { close(first); return; }
                if (skip || sb == null) { bigAt = -9999; full(first); return; }
                // a weak phone tries one other direction in each look, in turn
                int[] ways = weak ? new int[]{first, (first + 90 * (1 + spin++ % 3)) % 360} : new int[]{first, (first + 90) % 360, (first + 270) % 360, (first + 180) % 360};
                best = first;
                small(ways, 0);
            }

            void small(int[] ways, int i) {
                if (over) return;
                if (i == ways.length || i > 0 && area == null) { full(best); return; }
                Eye.this.print(sb, smw, smh, (e + 360 - ways[i]) % 360, (l, ms) -> {
                    int g = worth(l);
                    if (g > good) { good = g; best = ways[i]; tiny = l; }
                    if (g < 4) { small(ways, i + 1); return; }
                    JSONArray q = big(l, ways[i]);
                    if (q == null) { full(ways[i]); return; }
                    face = ways[i];
                    bigAt = seenAt = SystemClock.elapsedRealtime();
                    say.say(q, ways[i], ms(), true);
                });
            }

            /** Tiny print: twice as large, once as it is and once sharpened. Storage counts only when both say the same. */
            void close(int lean) {
                byte[] x = twice(b, a, c);
                Eye.this.print(x, a * 2, c * 2, (e + 360 - lean) % 360, (l, ms) -> {
                    if (over) return;
                    sharper(x, a * 2, c * 2);
                    Eye.this.print(x, a * 2, c * 2, (e + 360 - lean) % 360, (m, t) -> {
                        JSONArray out = l == null ? null : new JSONArray();
                        try {
                            boolean same = sizes(l).equals(sizes(m));
                            for (int k = 0; l != null && k < l.length(); k++) {
                                JSONArray o = l.getJSONArray(k);
                                for (int j = 2; j < 6; j++) o.put(j, o.getInt(j) / 2);
                                if (!SIZE.matcher(o.getString(0)).find() || same && clear(o.getString(0))) out.put(o);
                            }
                            if (out != null) shift(out, lean);
                        } catch (JSONException ignored) { }
                        boolean any = false;
                        for (int k = 0; out != null && k < out.length(); k++) any |= clear(out.optJSONArray(k).optString(0));
                        fineMiss = any ? 0 : fineMiss + 1;
                        say.say(out, lean, ms(), false);
                    });
                });
            }

            /** Where tiny print with the storage should be when a label was read without it: around the colour, else above the IMEIs. */
            void missing(JSONArray l, int lean) {
                if (lean != 0 || l == null) return;      // places are only kept for a label that stands upright in the picture
                JSONArray at = null;
                for (int k = 0; k < l.length(); k++) {
                    JSONArray o = l.optJSONArray(k);
                    if (o == null || o.optInt(4) < o.optInt(5)) continue;
                    String s = o.optString(0);
                    if (clear(s) && o.optInt(1) >= 70) return;
                    if (COLOUR.matcher(s).find()) at = o; else if (at == null && IMEI.matcher(s).find()) at = o;
                }
                if (at == null) {
                    // no such line could be read, but bars are there: the storage mostly stands above the first one
                    int x0 = w, y0 = h;
                    for (int k = 0; k < hits; k++) { x0 = Math.min(x0, hx[k]); y0 = Math.min(y0, hy[k]); }
                    if (hits < 3 || barsAt == 0) return;
                    tinyMs = SystemClock.elapsedRealtime();
                    tinyAt = new float[]{x0 / (float) w - .12f, y0 / (float) h - .2f, x0 / (float) w + .6f, y0 / (float) h, ax, ay};
                    return;
                }
                float u = at.optInt(5), x = at.optInt(2), y = at.optInt(3);
                boolean colour = COLOUR.matcher(at.optString(0)).find();
                tinyMs = SystemClock.elapsedRealtime();
                tinyAt = new float[]{(x - 5 * u) / w, (y - (colour ? 4 : 7) * u) / h, (x + Math.max(at.optInt(4), 16 * u) + 2 * u) / w, (y + (colour ? 5 : 1) * u) / h, ax, ay};
            }

            /**
             * All print of the full picture. Bars can lie another way than the print (a label on its side, two stickers), so when nothing can be read that way,
             * the same picture is read in the other directions at once: one without print takes only about a tenth of a second.
             */
            void full(int lean) {
                if (strip || soft || area == null || weak && texts % 2 == 1) { full(new int[]{lean}, 0, null, 0, 0); return; }
                // ML Kit itself reads most print that stands on its side or head, so one other direction is enough
                full(new int[]{lean, lean == 0 ? spin++ % 2 == 0 ? 90 : 270 : 0}, 0, null, 0, 0);
            }

            void full(int[] ways, int i, JSONArray had, int most, int at) {
                if (over) return;
                int lean = ways[i];
                Eye.this.print(b, a, c, (e + 360 - lean) % 360, (l, ms) -> {
                    int g = worth(l);
                    if (l != null) try { shift(l, lean); } catch (JSONException ignored) { }
                    if (l != null && tiny != null && lean == best) join(l, tiny, scale(), lean % 180 != 0 ? w : h);
                    if (g > 3) {
                        seenAt = SystemClock.elapsedRealtime();
                        face = lean;
                        blanks = 0;
                        if (!strip) { labelAt = seenAt; missing(l, lean); }
                        say.say(l, lean, ms(), false);
                        return;
                    }
                    android.util.Log.i("GoWelMart", "no print, lean " + lean + " worth " + g + " ms " + ms + (strip ? " strip" : "") + (soft ? " soft" : ""));
                    boolean more = had == null || g > most;
                    JSONArray k = more ? l : had;
                    int z = more ? lean : at;
                    if (i + 1 < ways.length) { full(ways, i + 1, k, Math.max(g, most), z); return; }
                    if (area != null && !strip) blanks++;
                    if (area != null && !strip) face = miss++ % 2 == 1 ? 0 : new int[]{90, 270, 180}[miss / 2 % 3];      // small print on its side: another direction next time
                    say.say(k, z, ms(), false);
                });
            }

            float scale() { return Math.max(w, h) / (float) Math.max(smw, smh); }

            // places inside the cut out part become places of the whole seen picture, both turned the same way
            void shift(JSONArray l, int lean) throws JSONException {
                boolean side = e % 180 != 0;
                int uw = side ? c : a, uh = side ? a : c, dx, dy;
                switch (lean) { case 90: dx = my; dy = w - mx - uw; break; case 180: dx = w - mx - uw; dy = h - my - uh; break; case 270: dx = h - my - uh; dy = mx; break; default: dx = mx; dy = my; }
                for (int k = 0; k < l.length(); k++) { JSONArray o = l.getJSONArray(k); o.put(2, o.getInt(2) + dx).put(3, o.getInt(3) + dy); }
            }

            // the lines that are large enough to be trusted in the small copy, when one of them is a really big one
            JSONArray big(JSONArray l, int lean) {
                JSONArray out = new JSONArray();
                boolean any = false;
                float k = scale();
                int tall = lean % 180 != 0 ? w : h;
                try {
                    for (int i = 0; i < l.length(); i++) {
                        JSONArray o = l.getJSONArray(i);
                        if (o.getInt(5) < 14 || o.getInt(1) < 50) continue;
                        if (o.getInt(5) * k > tall / 12f) any = true;
                        out.put(new JSONArray().put(o.getString(0)).put(o.getInt(1)).put(Math.round(o.getInt(2) * k)).put(Math.round(o.getInt(3) * k)).put(Math.round(o.getInt(4) * k)).put(Math.round(o.getInt(5) * k)));
                    }
                } catch (JSONException ignored) { }
                return any ? out : null;
            }
        }

        // the big lines of the small copy go into the answer, in place of pieces of the same line
        private void join(JSONArray l, JSONArray m, float k, int h) {
            try {
                for (int i = 0; i < m.length(); i++) {
                    JSONArray q = m.getJSONArray(i);
                    float x = q.getInt(2) * k, y = q.getInt(3) * k, w = q.getInt(4) * k, f = q.getInt(5) * k;
                    if (f < h / 12f) continue;
                    boolean better = true;
                    for (int j = l.length() - 1; j >= 0; j--) {
                        JSONArray o = l.getJSONArray(j);
                        float ix = Math.min(x + w, o.getInt(2) + o.getInt(4)) - Math.max(x, o.getInt(2)), iy = Math.min(y + f, o.getInt(3) + o.getInt(5)) - Math.max(y, o.getInt(3));
                        if (ix <= 0 || iy <= 0 || ix * iy < .5f * Math.min(w * f, o.getInt(4) * (float) o.getInt(5))) continue;
                        if (o.getInt(5) < f / 2) continue;      // small print beside the big letters
                        if (o.getString(0).length() >= q.getString(0).length()) { better = false; break; }
                        l.remove(j);
                    }
                    if (!better) continue;
                    l.put(new JSONArray().put(q.getString(0)).put(q.getInt(1)).put(Math.round(x)).put(Math.round(y)).put(Math.round(w)).put(Math.round(f)));
                }
            } catch (JSONException ignored) { }
        }

        private byte[] small;
        private int sw, sh;

        /** The whole seen part at about 560 points, every point the middle of a small square, in the camera's own direction. */
        private void shrink(ByteBuffer d, int row, int cx, int cy, int cw, int ch) {
            int k = Math.max(1, Math.round(Math.max(cw, ch) / 560f)), w = cw / k & ~1, h = ch / k & ~1, f = Math.max(1, k / 2);
            sw = w;
            sh = h;
            small = new byte[w * h * 3 / 2];
            Arrays.fill(small, w * h, small.length, (byte) 128);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int o = (cy + y * k) * row + cx + x * k;
                small[y * w + x] = (byte) (((d.get(o) & 255) + (d.get(o + f) & 255) + (d.get(o + f * row) & 255) + (d.get(o + f * row + f) & 255)) / 4);
            }
        }

        private boolean blur;
        private int waited;

        /** Edges that are spread over many points: fine steps are small beside coarse ones, whatever the contrast is. An empty or plain picture is not called blurred. */
        private boolean blurred(ImageProxy q, int cx, int cy, int cw, int ch, int turn) {
            ImageProxy.PlaneProxy y = q.getPlanes()[0];
            ByteBuffer d = y.getBuffer();
            int[] to = ways(y.getRowStride(), cx, cy, cw, ch, turn);
            int w = turn % 180 != 0 ? ch : cw, h = turn % 180 != 0 ? cw : ch, n = 0;
            long fine = 0, wide = 0;
            for (int r = h / 6; r < h * 5 / 6; r += 12) for (int x = w / 6; x < w * 5 / 6 - 16; x += 5) {
                int k = to[0] + x * to[1] + r * to[2], v = d.get(k) & 255, a = v - (d.get(k + 2 * to[1]) & 255), b = v - (d.get(k + 16 * to[1]) & 255);
                if (b > 30 || b < -30) { n++; wide += b * b; fine += a * a; }
            }
            return n > 400 && fine < wide * .035;
        }

        private void ready() { work.execute(() -> print(null, 0, 0, 0, (l, ms) -> { })); }

        private long mid() { long[] t = took.clone(); Arrays.sort(t); return t[t.length / 2]; }

        /** why = what the page is told, null = it asked for the end itself. */
        void end(String state) {
            if (over) return;
            over = true;
            if (state != null) tell(state, "busy".equals(state) && why != null ? "why" : null, why);
            if (now == this) now = null;
            removeCallbacks(tick);
            if (Build.VERSION.SDK_INT >= 29 && heat != null) try { ((PowerManager) me.getSystemService(Context.POWER_SERVICE)).removeThermalStatusListener((PowerManager.OnThermalStatusChangedListener) heat); } catch (RuntimeException ignored) { }
            if (all != null) all.unbindAll();
            life.setCurrentState(Lifecycle.State.DESTROYED);
            work.shutdown();
            mem.edit().remove(BAD).apply();
            root.removeView(this);
        }
    }

    private static final EnumSet<BarcodeReader.Format> ANY = EnumSet.of(BarcodeReader.Format.EAN_13, BarcodeReader.Format.EAN_8, BarcodeReader.Format.UPC_A, BarcodeReader.Format.UPC_E, BarcodeReader.Format.CODE_128, BarcodeReader.Format.CODE_39, BarcodeReader.Format.CODE_93,
            BarcodeReader.Format.ITF, BarcodeReader.Format.CODABAR, BarcodeReader.Format.QR_CODE, BarcodeReader.Format.DATA_MATRIX, BarcodeReader.Format.PDF_417, BarcodeReader.Format.AZTEC);

    private static JSONArray corners(float... v) throws JSONException {
        JSONArray a = new JSONArray();
        for (float x : v) a.put(Math.round(x * 10000) / 10000d);
        return a;
    }

    private static String kind(String f) {
        switch (f) {
            case "UPC_E": return "UPCE";
            case "CODE_93": return "Code93";
            case "CODABAR": return "Codabar";
            case "ITF": case "ITF_14": return "ITF";
            case "PDF_417": case "COMPACT_PDF_417": return "PDF417";
            case "AZTEC": case "AZTEC_CODE": return "Aztec";
            case "EAN_13": case "ISBN": return "EAN13";
            case "EAN_8": return "EAN8";
            case "UPC_A": return "UPCA";
            case "CODE_128": return "Code128";
            case "DATA_MATRIX": return "DataMatrix";
            default: return f.startsWith("CODE_39") ? "Code39" : f.startsWith("QR_CODE") ? "QRCode" : null;
        }
    }

    private final int[] hx = new int[40], hy = new int[40];      // where how() saw bars
    private int hits, vain, opens;
    private int[] open;          // those of them that no code was read from, by number
    private final java.util.Random any = new java.util.Random();
    private static final int[][] WAYS = {{1, 10}, {3, 6}, {3, 10}, {9, 6}, {1, 3}, {3, 3}};      // rows, twice the sharpening
    private float[] wv, ws, wsum, wo;
    private int[] wp;
    private float[] area;      // the part of the picture with print and bars, x0 y0 x1 y1 from 0 to 1

    /** Where the point x, y of the upright picture lies in the camera's own one: at[0] + x * at[1] + y * at[2]. */
    private static int[] ways(int row, int cx, int cy, int cw, int ch, int turn) {
        switch (Math.floorMod(turn, 360)) {
            case 90: return new int[]{(cy + ch - 1) * row + cx, -row, 1};
            case 180: return new int[]{(cy + ch - 1) * row + cx + cw - 1, -1, -row};
            case 270: return new int[]{cy * row + cx + cw - 1, row, -1};
            default: return new int[]{cy * row + cx, 1, row};
        }
    }

    private static final java.util.regex.Pattern IMEI = java.util.regex.Pattern.compile("IME[I1l|]\\s*([12])?\\s*[).:;]*\\s*((?:\\d\\s?){15})(?!\\d)", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** IMEIs printed beside the word IMEI whose last digit is right: [[15 digits, 1 or 2, 0 = not said], ...]. */
    private static JSONArray printed(JSONArray l) {
        JSONArray out = new JSONArray();
        for (int i = 0; l != null && i < l.length(); i++) {
            JSONArray a = l.optJSONArray(i);
            if (a == null) continue;
            // "IMEI 1:" and its number can come as two lines
            String t = a.optString(0);
            JSONArray b = l.optJSONArray(i + 1);
            if (b != null && ALONE.matcher(t).matches()) t += " " + b.optString(0);
            java.util.regex.Matcher m = IMEI.matcher(t);
            while (m.find()) { String n = m.group(2).replaceAll("\\s", ""); if (luhn(n)) out.put(new JSONArray().put(n).put(m.group(1) == null ? 0 : m.group(1).charAt(0) - '0')); }
        }
        return out;
    }

    private static final java.util.regex.Pattern ALONE = java.util.regex.Pattern.compile("\\W*IME[I1l|]\\s*[12]?\\s*[).:;]*\\s*", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.regex.Pattern SIZE = java.util.regex.Pattern.compile("\\d\\s*[GT][B8]\\b|\\d\\s*[+/]\\s*(64|128|256|512)|(64|128|256|512)\\s*[+/]\\s*\\d", java.util.regex.Pattern.CASE_INSENSITIVE),
            COLOUR = java.util.regex.Pattern.compile("\\bCOLOU?R", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Storage that makes sense: 8+128GB, 8GB/128GB or 12GB, and not 8128GB or 8-120GB. */
    private static boolean clear(String s) {
        java.util.regex.Matcher m = NUMBER.matcher(s), p = PAIR.matcher(s);
        boolean any = p.find();
        while (m.find()) { if (!SIZES.contains(m.group(2)) || "-".equals(m.group(1))) return false; any = true; }
        return any;
    }

    private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("(-?)\\s*(\\d+)\\s*[GT]B", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern PAIR = java.util.regex.Pattern.compile("(?<![\\d+/])((1|2|3|4|6|8|12|16|24)\\s*[+/]\\s*(64|128|256|512)|(64|128|256|512)\\s*[+/]\\s*(1|2|3|4|6|8|12|16|24))(?![\\d+/])");      // "128+4 H", without GB
    private static final List<String> SIZES = Arrays.asList("1", "2", "3", "4", "6", "8", "10", "12", "16", "18", "24", "32", "64", "128", "256", "512");

    /** The numbers of all storage lines, to compare two readings. */
    private static String sizes(JSONArray l) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; l != null && i < l.length(); i++) {
            String s = l.optJSONArray(i) == null ? "" : l.optJSONArray(i).optString(0);
            if (SIZE.matcher(s).find()) b.append(s.toUpperCase().replaceAll("G8\\b", "GB").replaceAll("[^0-9]+", " ").trim()).append('|');
        }
        return b.toString();
    }

    /** An NV21 picture twice as wide and high, only its brightness. */
    private static byte[] twice(byte[] b, int w, int h) {
        int W = w * 2;
        byte[] o = new byte[W * h * 3];
        Arrays.fill(o, W * h * 2, o.length, (byte) 128);
        for (int y = 0; y < h * 2; y++) {
            int y0 = y / 2, y1 = Math.min(h - 1, y0 + (y & 1));
            for (int x = 0; x < W; x++) {
                int x0 = x / 2, x1 = Math.min(w - 1, x0 + (x & 1));
                o[y * W + x] = (byte) (((b[y0 * w + x0] & 255) + (b[y0 * w + x1] & 255) + (b[y1 * w + x0] & 255) + (b[y1 * w + x1] & 255) + 2) / 4);
            }
        }
        return o;
    }

    /** Edges get stronger: every point minus the middle of its surroundings, 7 points wide and high. */
    private static void sharper(byte[] b, int w, int h) {
        int[] s = new int[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) { int z = 0; for (int x = 0; x < w; x++) { z += b[y * w + x] & 255; s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + z; } }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int x0 = Math.max(0, x - 3), x1 = Math.min(w, x + 4), y0 = Math.max(0, y - 3), y1 = Math.min(h, y + 4), v = b[y * w + x] & 255;
            int m = (s[y1 * (w + 1) + x1] - s[y0 * (w + 1) + x1] - s[y1 * (w + 1) + x0] + s[y0 * (w + 1) + x0]) / ((x1 - x0) * (y1 - y0));
            b[y * w + x] = (byte) Math.max(0, Math.min(255, v + v - m));
        }
    }

    private interface Say { void say(JSONArray l, int lean, long ms, boolean quick); }

    /** How much of it is real print: letters and digits of the lines the reader is sure of. Print that stands on its side or its head gives few of them. */
    private static int worth(JSONArray l) {
        int good = 0, all = 0;
        if (l != null) try {
            for (int i = 0; i < l.length(); i++) {
                int n = 0;
                String s = l.getJSONArray(i).getString(0);
                for (int k = 0; k < s.length(); k++) if (Character.isLetterOrDigit(s.charAt(k))) n++;
                all += n;
                if (n > 1 && l.getJSONArray(i).getInt(1) >= 60) good += n;
            }
        } catch (JSONException ignored) { }
        return good * 5 < all * 2 ? Math.min(good, 3) : good;
    }

    /** Lines of a picture that was turned by "lean" degrees, as places in the upright picture of w x h. */
    private static JSONArray upright(JSONArray l, int lean, int w, int h) throws JSONException {
        if (lean == 0) return l;
        JSONArray out = new JSONArray();
        for (int i = 0; i < l.length(); i++) {
            JSONArray o = l.getJSONArray(i);
            int x = o.getInt(2), y = o.getInt(3), a = o.getInt(4), b = o.getInt(5);
            JSONArray n = new JSONArray().put(o.getString(0)).put(o.getInt(1));
            if (lean == 90) n.put(w - y - b).put(x).put(b).put(a);
            else if (lean == 270) n.put(y).put(h - x - a).put(b).put(a);
            else n.put(w - x - a).put(h - y - b).put(a).put(b);
            out.put(n);
        }
        return out;
    }

    private static boolean luhn(String s) {
        int n = 0;
        for (int i = 0; i < 15; i++) { int v = s.charAt(i) - '0'; if (v < 0 || v > 9) return false; if (i % 2 == 1) v = v * 2 > 9 ? v * 2 - 9 : v * 2; n += v; }
        return n % 10 == 0;
    }

    private static boolean imei(String s) { return s.length() >= 15 && luhn(s); }

    /**
     * The IMEI has the finest bars of a label, so a slightly soft picture shows everything but the IMEI. While it is missing, one place with bars that were not read
     * is looked at again: twice as wide, the rows a little smoothed, the edges sharpened, the contrast stretched. Only a right IMEI is taken from it.
     */
    private void again(BarcodeReader reader, ImageProxy q, int cx, int cy, int cw, int ch, int turn, JSONArray c, List<float[]> lines, List<String> keys) throws JSONException {
        int have = 0;
        for (int i = 0; i < c.length(); i++) if (imei(c.getJSONArray(i).getString(0))) have++;
        if (have > 1) { vain = 0; opens = 0; return; }
        boolean side = turn % 180 != 0;
        int w = side ? ch : cw, h = side ? cw : ch, free = 0;
        int[] left = new int[hits];
        for (int i = 0; i < hits; i++) {
            float x = hx[i] / (float) w, y = hy[i] / (float) h;
            boolean known = false;
            for (float[] l : lines) known |= x > Math.min(l[0], l[6]) - .02f && x < Math.max(l[2], l[4]) + .02f && y > Math.min(l[1], l[3]) - .02f && y < Math.max(l[5], l[7]) + .02f;
            if (!known) left[free++] = i;
        }
        open = left;
        opens = free;
        if (free == 0 || vain > (Runtime.getRuntime().availableProcessors() <= 4 ? 14 : 40) && vain++ % 3 != 0) return;
        // worn or soft bars show in one way of looking and not in the other: rows taken together, and how much the edges are sharpened
        int[] way = WAYS[vain % WAYS.length];
        int round = way[0] / 2, at = hy[left[any.nextInt(free)]], y0 = Math.max(2, at - 64), y1 = Math.min(h - 2, at + 64), rows = y1 - y0, W = w * 2;
        vain++;
        if (rows < 20) return;
        ImageProxy.PlaneProxy p = q.getPlanes()[0];
        ByteBuffer d = p.getBuffer();
        int[] to = ways(p.getRowStride(), cx, cy, cw, ch, turn);
        if (wv == null || wv.length != w) { wv = new float[w]; ws = new float[W]; wsum = new float[W + 1]; wo = new float[W * 128]; wp = new int[W * 128]; }
        float[] v = wv, s = ws, sum = wsum, o = wo;
        if (W < 320) return;
        for (int r = 0; r < rows; r++) {
            for (int x = 0; x < w; x++) {
                int a = 0;
                for (int k = -round; k <= round; k++) { int y = Math.max(0, Math.min(h - 1, y0 + r + k)); a += d.get(to[0] + x * to[1] + y * to[2]) & 255; }
                v[x] = a / (float) way[0];
            }
            for (int x = 0; x < w; x++) { s[2 * x] = v[x]; s[2 * x + 1] = x > 0 && x < w - 2 ? (9 * (v[x] + v[x + 1]) - v[x - 1] - v[x + 2]) / 16 : v[x]; }
            for (int x = 0; x < W; x++) sum[x + 1] = sum[x] + s[x];
            for (int x = 0; x < W; x++) {
                int a = Math.max(0, x - 6), b = Math.min(W, x + 7);
                o[r * W + x] = s[x] + way[1] / 2f * (s[x] - (sum[b] - sum[a]) / (b - a));
            }
        }
        // the contrast is stretched piece by piece: a stain or a shadow lies only on a part of the bars
        int B = 80, m = W / B;
        float[] lo = new float[m], hi = new float[m];
        int[] px = wp;
        for (int r = 0; r < rows; r++) {
            int q0 = r * W;
            for (int k = 0; k < m; k++) {
                float a = 9999, z = -9999;
                for (int x = Math.max(0, (k - 1) * B), e = Math.min(W, (k + 2) * B); x < e; x++) { float f = o[q0 + x]; if (f < a) a = f; if (f > z) z = f; }
                lo[k] = a;
                hi[k] = z;
            }
            for (int x = 0; x < W; x++) {
                float f = Math.max(0, Math.min(m - 1, (x - B / 2f) / B));
                int k = Math.min(m - 2, (int) f);
                f -= k;
                float a = lo[k] + f * (lo[k + 1] - lo[k]), z = hi[k] + f * (hi[k + 1] - hi[k]);
                int g = Math.max(0, Math.min(255, Math.round((o[q0 + x] - a) * 255 / Math.max(12, z - a))));
                px[q0 + x] = 0xff000000 | g * 0x10101;
            }
        }
        Bitmap b = Bitmap.createBitmap(px, 0, W, W, rows, Bitmap.Config.ARGB_8888);
        for (BarcodeReader.Result x : reader.read(b, new Rect(0, 0, W, rows), 0)) {
            String k = kind(x.getFormat().name()), n = x.getText();
            if (!"Code128".equals(k) || n == null || n.length() != 15 || keys.contains(n)) continue;
            BarcodeReader.Position g = x.getPosition();
            Point tl = g.getTopLeft(), tr = g.getTopRight(), br = g.getBottomRight(), bl = g.getBottomLeft();
            float fw = W, fh = h;
            if (!trusted(n, (tl.x + br.x) / 2f / fw, (y0 + (tl.y + br.y) / 2f) / fh)) continue;
            c.put(new JSONArray().put(n).put(k).put((tl.x + br.x) / 2f / fw).put((y0 + (tl.y + br.y) / 2f) / fh).put(Math.round(Math.toDegrees(Math.atan2(tr.y - tl.y, (tr.x - tl.x) / 2f)))).put(corners(tl.x / fw, (y0 + tl.y) / fh, tr.x / fw, (y0 + tr.y) / fh, br.x / fw, (y0 + br.y) / fh, bl.x / fw, (y0 + bl.y) / fh)));
            lines.add(new float[]{tl.x / fw, (y0 + tl.y) / fh, tr.x / fw, (y0 + tr.y) / fh, br.x / fw, (y0 + br.y) / fh, bl.x / fw, (y0 + bl.y) / fh});
            keys.add(n);
            vain = 0;
        }
        b.recycle();
    }

    private static final class Vote { String n; int c; float x, y; long at; }
    private final List<Vote> votes = new ArrayList<>();
    private volatile float goX, goY;       // how far the picture has moved since the start, in widths and heights

    /** Sharpened small bars are now and then read wrong with both check digits right, a few times among many right ones. So a number counts only after some equal readings, and when hardly any other was read at its place. */
    private boolean trusted(String n, float x, float y) {
        long t = SystemClock.elapsedRealtime();
        x -= goX;
        y -= goY;
        Vote me = null;
        int other = 0;
        for (int i = votes.size() - 1; i >= 0; i--) {
            Vote v = votes.get(i);
            if (t - v.at > 4000) { votes.remove(i); continue; }
            if (v.n.equals(n)) me = v;
            else if (Math.abs(v.x - x) < .2f && Math.abs(v.y - y) < .035f) other = Math.max(other, v.c);
        }
        if (me == null) { me = new Vote(); me.n = n; votes.add(me); }
        me.c++;
        me.x = x;
        me.y = y;
        me.at = t;
        return imei(n) && me.c >= (Runtime.getRuntime().availableProcessors() <= 4 ? 3 : 4) && me.c >= 3 * other;
    }

    /** How the picture is, for the page's advice, counted like lib/scan/reader.js: m = brightness, g = share of pure white, st = rows that look like a barcode. */
    private JSONObject how(ImageProxy q, int cx, int cy, int cw, int ch, int turn) throws JSONException {
        boolean side = turn % 180 != 0;
        ImageProxy.PlaneProxy y = q.getPlanes()[0];
        ByteBuffer d = y.getBuffer();
        int[] to = ways(y.getRowStride(), cx, cy, cw, ch, turn);
        int w = side ? ch : cw, h = side ? cw : ch, n = 0, st = 0;
        long sum = 0, white = 0;
        int dy = Math.max(14, Math.round(h / 90f));
        hits = 0;
        int[] T = new int[w / 2 + 1], cell = new int[49];
        float bx = 0, by = 0;
        for (int r = Math.round(h * .12f); r < h * .88f; r += Math.max(6, Math.round(h / 60f))) {
            int p = -1, up = 0, turns = 0;
            for (int x = Math.round(w * .05f); x < w * .95f; x += 2) {
                int v = d.get(to[0] + x * to[1] + r * to[2]) & 255;
                n++;
                sum += v;
                if (v > 250) white++;
                if (p >= 0) {
                    int k = v - p > 28 ? 1 : p - v > 28 ? -1 : 0;
                    if (k != 0 && k != up) { up = k; T[turns++] = x; cell[r * 7 / h * 7 + x * 7 / w]++; }
                }
                p = v;
            }
            for (int z = 0; z + 14 < turns; z += 5) if (T[z + 14] - T[z] < 180 && bars(d, to, w, h, r, dy, T[z]) && bars(d, to, w, h, r + dy, dy, T[z])) { st++; bx += T[z] + 90; by += r; if (hits < hx.length) { hx[hits] = T[z] + 90; hy[hits++] = r + dy; } break; }
        }
        n = Math.max(1, n);
        // what the focus goes to: bars, also when they can't be read yet, else the densest print, else the middle
        double[] at = {.5, .5};
        if (st > 1) { at[0] = bx / st / w; at[1] = by / st / h; }
        else {
            int m = 24;
            for (int k = 0; k < 49; k++) if (cell[k] > m) { m = cell[k]; at[0] = (k % 7 + .5) / 7; at[1] = (k / 7 + .5) / 7; }
        }
        int top = 24;
        for (int k : cell) top = Math.max(top, k);
        int x0 = 7, y0 = 7, x1 = -1, y1 = -1;
        for (int k = 0; k < 49; k++) if (cell[k] * 6 > top) { x0 = Math.min(x0, k % 7); x1 = Math.max(x1, k % 7); y0 = Math.min(y0, k / 7); y1 = Math.max(y1, k / 7); }
        area = x1 < 0 ? null : new float[]{Math.max(0, (x0 - .6f) / 7), Math.max(0, (y0 - .6f) / 7), Math.min(1, (x1 + 1.6f) / 7), Math.min(1, (y1 + 1.6f) / 7)};
        return new JSONObject().put("m", sum / n).put("g", Math.round(1000d * white / n) / 1000d).put("st", st).put("ax", at[0]).put("ay", at[1]);
    }

    /** A barcode looks the same a little further down (moved a bit sideways when it is tilted), print does not. Same as bars() of lib/scan/reader.js. */
    private static boolean bars(ByteBuffer d, int[] to, int w, int h, int y, int dy, int x0) {
        final int n = 90;
        if (y + dy >= h || x0 + n * 2 > w) return false;
        for (int s = -14; s <= 14; s += 2) {
            if (x0 + s < 0 || x0 + s + n * 2 >= w) continue;
            double a = 0, b = 0, ab = 0, aa = 0, bb = 0;
            for (int i = 0; i < n; i++) {
                int u = x0 + i * 2, v = d.get(to[0] + u * to[1] + y * to[2]) & 255;
                u += s;
                int q = d.get(to[0] + u * to[1] + (y + dy) * to[2]) & 255;
                a += v; b += q; ab += v * q; aa += v * v; bb += q * q;
            }
            ab -= a * b / n; aa -= a * a / n; bb -= b * b / n;
            if (aa > n * 900 && bb > n * 900 && ab / Math.sqrt(aa * bb) > .72) return true;
        }
        return false;
    }

    // ---- what is drawn on the picture: the codes that were read, where it was tapped, and the page's colour ----
    private static final class Top extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private long aimAt = -9999, markEnd;
        private int ring = Color.WHITE;
        private String words;
        private float ax, ay;
        private int colour;

        Top(Context c) {
            super(c);
            d = getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        private final HashMap<String, Object[]> was = new java.util.HashMap<>();

        /** at = when the picture came. The reading takes a moment, so every frame is moved on the way its code was going. */
        void show(List<float[]> l, List<String> k, long at) {
            long t = SystemClock.uptimeMillis();
            if (l.isEmpty()) return;      // onDraw lets the old ones go
            HashMap<String, Object[]> keep = new HashMap<>();
            for (int i = 0; i < l.size(); i++) keep.put(k.get(i), new Object[]{l.get(i), at});
            for (String s : keep.keySet()) {
                Object[] n = keep.get(s), o = was.get(s);
                float[] q = (float[]) n[0];
                float[] b = {q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], 0, 0};
                if (o != null) {
                    float[] f = (float[]) o[0];
                    float ms = at - (long) o[1];
                    if (ms > 0 && ms < 400) { b[8] = (q[0] + q[4] - f[0] - f[4]) / 2 / ms; b[9] = (q[1] + q[5] - f[1] - f[5]) / 2 / ms; }
                }
                was.put(s, new Object[]{b, at});
            }
            postInvalidateOnAnimation();
        }

        private static final java.util.regex.Pattern LABEL = java.util.regex.Pattern.compile("IME[I1l].{0,4}\\d{6}|\\d\\s*(GB|TB)\\b|\\d/(64|128|256|512)\\b|\\b(SAMSUNG|GALAXY|REDMI|POCO|XIAOMI|REALME|VIVO|OPPO|IQOO|MOTOROLA|MOTO|NOTHING|ONEPLUS|INFINIX|TECNO|LAVA|NOKIA|ITEL|HONOR|IPHONE|AI\\+|TESTPHONE"
                + "|BLACK|WHITE|BLUE|GREEN|GR[AE]Y|SILVER|GOLD|GOLDEN|PURPLE|RED|PINK|VIOLET|LAVENDER|TITANIUM|BRONZE|ORANGE|YELLOW|CYAN|MINT|BROWN|MAROON|COPPER|BEIGE)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
        private static final java.util.regex.Pattern OTHER = java.util.regex.Pattern.compile("@|www|\\.(com|in|net)\\b|\\b(LTD|LIMITED|PVT|INDIA|TECHNOLOGY|ROAD|FLOOR|COMMUNITY|MOBILE PHONE|CAMERA|DISPLAY|BATTERY)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
        private final List<float[]> words2 = new ArrayList<>();
        private long printAt = -9999;

        private float goX, goY, atX, atY;

        void go(float x, float y) { if (x == goX && y == goY) return; goX = x; goY = y; if (!words2.isEmpty()) invalidate(); }

        /** x, y = where the picture had moved to when it was taken, like go(). */
        void print(JSONArray l, int w, int h, float x, float y) {
            atX = x;
            atY = y;
            words2.clear();
            for (int i = 0; i < l.length(); i++) {
                JSONArray a = l.optJSONArray(i);
                if (a == null || a.optString(0).length() > 40 || !LABEL.matcher(a.optString(0)).find() || OTHER.matcher(a.optString(0)).find()) continue;
                words2.add(new float[]{(float) a.optDouble(2) / w, (float) a.optDouble(3) / h, (float) (a.optDouble(2) + a.optDouble(4)) / w, (float) (a.optDouble(3) + a.optDouble(5)) / h});
            }
            printAt = SystemClock.uptimeMillis();
            invalidate();
            postInvalidateDelayed(920);
        }

        private float red = -1, x1 = 0, x2 = 1;

        void line(float y, float a, float b) { red = y; x1 = a; x2 = b; if (y >= 0) { words2.clear(); aimAt = -9999; } invalidate(); }

        void aim(float x, float y) { ax = x; ay = y; ring = Color.WHITE; aimAt = SystemClock.uptimeMillis(); invalidate(); postInvalidateDelayed(2520); }

        void aimed(boolean good) { ring = good ? 0xff4ade80 : 0xffffb020; aimAt = Math.max(aimAt, SystemClock.uptimeMillis() - 1000); invalidate(); postInvalidateDelayed(2520); }

        void say(String s) { if (java.util.Objects.equals(s, words)) return; words = s; setContentDescription(s); invalidate(); }

        void mark(int c, int ms) { colour = c; markEnd = SystemClock.uptimeMillis() + ms; invalidate(); postInvalidateDelayed(ms + 20); }

        @Override
        protected void onDraw(@NonNull Canvas c) {
            long t = SystemClock.uptimeMillis();
            float w = getWidth(), h = getHeight();
            if (!was.isEmpty()) {
                p.setColor(0xffffe14d);
                p.setStrokeWidth(3 * d);
                boolean goes = false;
                for (java.util.Iterator<Object[]> i = was.values().iterator(); i.hasNext(); ) {
                    Object[] n = i.next();
                    long old = t - (long) n[1];
                    if (old > 450) { i.remove(); continue; }
                    float[] q = (float[]) n[0];
                    float mx = q[8] * Math.min(300, old), my = q[9] * Math.min(300, old);
                    goes |= Math.abs(q[8]) * w > .02f || Math.abs(q[9]) * h > .02f;
                    Path o = new Path();
                    o.moveTo((q[0] + mx) * w, (q[1] + my) * h);
                    for (int j = 2; j < 8; j += 2) o.lineTo((q[j] + mx) * w, (q[j + 1] + my) * h);
                    o.close();
                    c.drawPath(o, p);
                }
                if (goes) postInvalidateOnAnimation(); else postInvalidateDelayed(100);      // a frame that stays needs no new drawing for every screen picture
            }
            if (t - printAt < 900) {
                p.setColor(0xff4ade80);
                p.setStrokeWidth(3 * d);
                float gx = (goX - atX) * w, gy = (goY - atY) * h;
                for (float[] q : words2) c.drawRoundRect(q[0] * w + gx - 3 * d, q[1] * h + gy - 3 * d, q[2] * w + gx + 3 * d, q[3] * h + gy + 3 * d, 4 * d, 4 * d, p);
            }
            if (red >= 0) {
                float y = red * h, a = x1 * w, b = x2 * w;
                p.setColor(0x55ff2d2d);
                p.setStrokeWidth(9 * d);
                c.drawLine(a, y, b, y, p);
                p.setColor(0xffff2d2d);
                p.setStrokeWidth(2.5f * d);
                c.drawLine(a, y, b, y, p);
                // two handles show that it can be moved
                p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(a - 6 * d, y - 16 * d, a + (a > 0 ? 6 : 12) * d, y + 16 * d, 6 * d, 6 * d, p);
                c.drawRoundRect(b - (b < w ? 6 : 12) * d, y - 16 * d, b + 6 * d, y + 16 * d, 6 * d, 6 * d, p);
                p.setStyle(Paint.Style.STROKE);
            }
            if (t - aimAt < 2500) { p.setColor(ring); p.setStrokeWidth(3 * d); c.drawCircle(ax, ay, 28 * d, p); }
            if (words != null) {
                p.setStyle(Paint.Style.FILL);
                p.setTextSize(17 * d);
                p.setTextAlign(Paint.Align.CENTER);
                float half = p.measureText(words) / 2 + 12 * d;
                p.setColor(0xd0000000);
                c.drawRoundRect(w / 2 - half, 10 * d, w / 2 + half, 46 * d, 10 * d, 10 * d, p);
                p.setColor(0xffffe14d);
                c.drawText(words, w / 2, 34 * d, p);
                p.setStyle(Paint.Style.STROKE);
            }
            if (t < markEnd) { p.setColor(colour); p.setStrokeWidth(20 * d); c.drawRect(0, 0, w, h, p); }
        }
    }
}
