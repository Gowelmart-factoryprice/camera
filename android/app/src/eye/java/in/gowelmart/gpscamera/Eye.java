package in.gowelmart.gpscamera;

import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.util.SizeF;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.FocusMeteringResult;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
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
        if (mem.getInt(BAD, 0) < 2) try { ProcessCameraProvider.getInstance(me.getApplicationContext()); } catch (RuntimeException | LinkageError e) { android.util.Log.w("GoWelMart", "warm: " + e); }
    }

    // the app was closed twice while print was read: it is left out on this phone
    private void print(byte[] b, int w, int h, int turn, Read.Out out) {
        int bad = mem.getInt(BAD + "t", 0);
        if (bad >= 2) { out.lines(null, 0); return; }
        mem.edit().putInt(BAD + "t", bad + 1).commit();
        Read.Out o = (l, ms) -> { mem.edit().remove(BAD + "t").apply(); out.lines(l, ms); };
        if (b == null) text.warm(o); else text.read(b, w, h, turn, o);
    }

    private static void no(Told t) { try { t.tell(new JSONObject().put("s", "busy")); } catch (JSONException ignored) { } }

    // ---- what the page asks for, all on the main thread. n = the page's number of this opening ----
    void open(int n, View web, JSONObject at, Told t) {
        if (now != null) now.end(null);
        this.web = web;
        // the app was closed twice in the middle of opening this camera: on this phone the page goes on with the web camera
        int bad = mem.getInt(BAD, 0);
        if (bad >= 2) { no(t); return; }
        mem.edit().putInt(BAD, bad + 1).commit();
        try { now = new Look(n, t); } catch (RuntimeException | LinkageError e) { android.util.Log.w("GoWelMart", "eye: " + e); no(t); return; }
        root.addView(now, root.indexOfChild(web) + 1, new FrameLayout.LayoutParams(0, 0));
        place(n, at);
        now.start();
    }

    /** x, y, w, h in the page's own units; vw = how many of them the page is wide. */
    void place(int n, JSONObject at) {
        if (now == null || now.n != n) return;
        double k = web.getWidth() / Math.max(1, at.optDouble("vw", 1));
        int x = (int) Math.round(at.optDouble("x") * k), y = (int) Math.round(at.optDouble("y") * k), w = (int) Math.round(at.optDouble("w") * k), h = (int) Math.round(at.optDouble("h") * k);
        Rect r = new Rect(x, y, x + w, y + h);
        boolean seen = w > 0 && h > 0 && r.intersect(0, 0, web.getWidth(), web.getHeight());
        now.setVisibility(seen ? View.VISIBLE : View.INVISIBLE);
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
    void text(int n) { if (now != null && now.n == n) now.want = true; }

    void light(int n, boolean on) { if (now != null && now.n == n) now.light(on); }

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
        private final TextView zoom;
        private final LifecycleRegistry life = new LifecycleRegistry(this);
        private final ExecutorService line = Executors.newSingleThreadExecutor();
        private final BarcodeReader reader;
        private ProcessCameraProvider all;
        private Camera cam;
        private ImageAnalysis read;
        private boolean up;
        volatile boolean want;
        private float near;
        private volatile boolean over;
        private volatile int vw, vh;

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
            zoom = new TextView(me);
            zoom.setTextColor(Color.WHITE);
            zoom.setTextSize(16);
            zoom.setGravity(Gravity.CENTER);
            zoom.setMinWidth(Math.round(58 * d));
            zoom.setMinHeight(Math.round(44 * d));
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xb0000000);
            g.setCornerRadius(10 * d);
            zoom.setBackground(g);
            zoom.setContentDescription("Zoom");
            zoom.setOnClickListener(v -> { near = near < 1.4f ? 1.5f : near < 1.9f ? 2 : near < 2.9f ? 3 : 1; zoom(true); });
            LayoutParams l = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
            l.setMargins(0, 0, Math.round(10 * d), Math.round(10 * d));
            addView(zoom, l);
            // 0 = not chosen by a person: fits() finds it once the lens is known
            near = mem.getFloat("near2", 0);
            zoom(false);
            touch();
            BarcodeReader.Options o = new BarcodeReader.Options();
            o.setFormats(EnumSet.of(BarcodeReader.Format.EAN_13, BarcodeReader.Format.EAN_8, BarcodeReader.Format.UPC_A, BarcodeReader.Format.CODE_128, BarcodeReader.Format.CODE_39, BarcodeReader.Format.QR_CODE, BarcodeReader.Format.DATA_MATRIX));
            o.setTryHarder(true);
            o.setTryRotate(true);
            o.setTryInvert(false);
            o.setTryDownscale(true);
            o.setMinLineCount(3);      // not less: a tilted, blurred product barcode was then read as another one
            o.setMaxNumberOfSymbols(12);
            reader = new BarcodeReader(o);
            life.setCurrentState(Lifecycle.State.CREATED);
        }

        @NonNull
        @Override
        public Lifecycle getLifecycle() { return life; }

        private void tell(String s, String k, Object v) {
            try { JSONObject o = new JSONObject().put("s", s); if (k != null) o.put(k, v); told.tell(o); } catch (JSONException ignored) { }
        }

        void start() {
            life.setCurrentState(Lifecycle.State.RESUMED);
            ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(me.getApplicationContext());
            f.addListener(() -> {
                if (over) return;
                try { all = f.get(); bind(mem.getBoolean("calm", false)); } catch (Exception e) { broke(e); }
            }, ContextCompat.getMainExecutor(me));
        }

        private void broke(Exception e) {
            android.util.Log.w("GoWelMart", "camera: " + e);
            end("busy");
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
                nearest = n == null ? 0 : n;
                if (nearest <= 0 || f == null || f.length == 0 || s == null) return 1;
                float wide = 1.3f / nearest * Math.min(s.getWidth(), s.getHeight()) / f[0], z = wide / .13f;
                android.util.Log.i("GoWelMart", "nearest " + 100 / nearest + " cm, zoom " + z);
                return z < 1.3f ? 1 : z < 1.8f ? 1.5f : 2;
            } catch (RuntimeException e) { return 1; }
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
            if (!blurred || code) { blurSince = 0; top.say(null); return; }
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
            read.setAnalyzer(line, this::picture);
            all.unbindAll();
            p.setSurfaceProvider(view.getSurfaceProvider());
            cam = all.bindToLifecycle(this, way, p, read);
            turned();
            zoom(false);
            cam.getCameraInfo().getCameraState().observe(this, s -> {
                CameraState.StateError e = s.getError();
                if (e == null || over) return;
                android.util.Log.w("GoWelMart", "camera state " + e.getCode());
                // CameraX tries again by itself; the page is told at once, it can use the web camera
                end(up ? "end" : "busy");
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
            turned();
        }

        void light(boolean on) {
            if (cam == null || !cam.getCameraInfo().hasFlashUnit()) return;
            ListenableFuture<Void> f = cam.getCameraControl().enableTorch(on);
            f.addListener(() -> { if (!over) tell("light", "on", on); }, ContextCompat.getMainExecutor(me));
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
                    focus(e.getX(), e.getY(), true);
                    return true;
                }
            });
            in.setOnTouchListener((v, e) -> { two.onTouchEvent(e); if (!two.isInProgress()) one.onTouchEvent(e); return true; });
        }

        // ---- every picture, on its own thread ----
        private long last, cost;
        private int count;
        private final long[] took = new long[10];

        private void picture(ImageProxy p) {
            try (ImageProxy q = p) {
                long t0 = SystemClock.elapsedRealtime();
                if (over || vw == 0 || t0 - last < (text.busy ? Math.max(130, 4 * cost) : 55)) return;
                last = t0;
                // only the part that is seen in the rectangle
                int w = q.getWidth(), h = q.getHeight(), turn = q.getImageInfo().getRotationDegrees();
                boolean side = turn % 180 != 0;
                float a = side ? vh : vw, b = side ? vw : vh, s = Math.max(a / w, b / h);
                int cw = Math.min(w, Math.round(a / s)) & ~1, ch = Math.min(h, Math.round(b / s)) & ~1, cx = (w - cw) / 2 & ~1, cy = (h - ch) / 2 & ~1;
                q.setCropRect(new Rect(cx, cy, cx + cw, cy + ch));
                List<BarcodeReader.Result> l = reader.read(q);
                float pw = side ? ch : cw, ph = side ? cw : ch;
                JSONArray c = new JSONArray();
                List<float[]> lines = new ArrayList<>();
                for (BarcodeReader.Result r : l) {
                    String k = kind(r.getFormat().name()), x = r.getText();
                    if (k == null || x == null || x.isEmpty()) continue;
                    BarcodeReader.Position o = r.getPosition();
                    Point tl = o.getTopLeft(), tr = o.getTopRight(), br = o.getBottomRight(), bl = o.getBottomLeft();
                    c.put(new JSONArray().put(x).put(k).put((tl.x + br.x) / 2f / pw).put((tl.y + br.y) / 2f / ph).put(Math.round(Math.toDegrees(Math.atan2(tr.y - tl.y, tr.x - tl.x)))));
                    angle = Math.round(Math.toDegrees(Math.atan2(tr.y - tl.y, tr.x - tl.x)));
                    lines.add(new float[]{tl.x / pw, tl.y / ph, tr.x / pw, tr.y / ph, br.x / pw, br.y / ph, bl.x / pw, bl.y / ph});
                }
                long ms = cost = SystemClock.elapsedRealtime() - t0;      // while print is read, a weak phone looks for barcodes less often: both would only wait for each other
                JSONObject i = how(q, cx, cy, cw, ch, side).put("ms", ms).put("w", Math.round(pw)).put("h", Math.round(ph));
                boolean code = c.length() > 0;
                blur = !code && blurred(q, cx, cy, cw, ch);
                boolean soft = blur;
                i.put("af", af).put("blur", soft);
                JSONObject m = new JSONObject().put("c", c).put("i", i);
                if (count < took.length) took[count] = ms;
                boolean slow = ++count == took.length && w > 1600 && mid() > 130;
                me.runOnUiThread(() -> {
                    if (over) return;
                    if (!up) { up = true; mem.edit().remove(BAD).apply(); postDelayed(() -> { if (!over) ready(); }, 1800); tell("up", "light", cam != null && cam.getCameraInfo().hasFlashUnit()); }
                    told.tell(m);
                    top.show(lines);
                    watch(soft, code, (float) i.optDouble("ax", .5), (float) i.optDouble("ay", .5), i.optInt("st") > 1);
                    // a phone that needs long for so many points reads smaller pictures from now on
                    if (slow) { mem.edit().putBoolean("calm", true).apply(); try { bind(true); } catch (Exception e) { broke(e); } }
                });
                if (want || tries > 0) pick(q, cx, cy, cw, ch, turn);
                wrong = 0;
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                android.util.Log.w("GoWelMart", "picture: " + e);
                if (++wrong == 5) me.runOnUiThread(() -> end("busy"));
            }
        }

        // ---- printed text: the sharper of two pictures, on a thread of its own ----
        private float angle;
        private int wrong, tries, pw, ph, pt;
        private long best;
        private byte[] pic;

        private void pick(ImageProxy q, int cx, int cy, int cw, int ch, int turn) {
            if (want) { want = false; tries = 2; best = -1; pic = null; waited = 0; }
            if (blur && ++waited < 10) return;      // a moment for the focus
            ImageProxy.PlaneProxy y = q.getPlanes()[0];
            ByteBuffer d = y.getBuffer();
            int row = y.getRowStride();
            long s = 0;
            for (int r = ch / 8; r < ch * 7 / 8; r += 9) for (int x = cw / 8, k = (cy + r) * row + cx; x < cw * 7 / 8; x += 3) { int v = (d.get(k + x) & 255) - (d.get(k + x + 1) & 255); s += v * v; }
            if (s > best) {
                best = s;
                if (pic == null || pw != cw || ph != ch) { pic = new byte[cw * ch * 3 / 2]; Arrays.fill(pic, cw * ch, pic.length, (byte) 128); }
                pw = cw;
                ph = ch;
                pt = turn;
                for (int r = 0; r < ch; r++) { d.position((cy + r) * row + cx); d.get(pic, r * cw, cw); }
                d.rewind();
            }
            if (--tries > 0) return;
            byte[] b = pic;
            pic = null;
            boolean side = pt % 180 != 0;
            int w = side ? ph : pw, h = side ? pw : ph, lean = Math.floorMod(Math.round(angle / 90f) * 90, 360), a = pw, c = ph, e = pt;
            Read.Out out = (l, ms) -> me.runOnUiThread(() -> {
                if (!over && l != null && !turnedText) top.print(l, w, h);
                if (!over) try { told.tell(new JSONObject().put("l", l == null ? JSONObject.NULL : l).put("i", new JSONObject().put("w", w).put("h", h).put("ms", ms))); } catch (JSONException ignored) { }
            });
            // nothing in an upright box: once more, turned the way the barcodes lie
            turnedText = false;
            print(b, a, c, e, (l, ms) -> {
                if (over || lean == 0 || l == null || l.length() > 1) { out.lines(l, ms); return; }
                print(b, a, c, (e + 360 - lean) % 360, (m, t) -> { turnedText = m != null && m.length() > 0; out.lines(turnedText ? m : l, ms + t); });
            });
        }

        private boolean blur;
        private int waited;
        private volatile boolean turnedText;      // its places belong to a turned picture

        /** Edges that are spread over many points: fine steps are small beside coarse ones, whatever the contrast is. An empty or plain picture is not called blurred. */
        private boolean blurred(ImageProxy q, int cx, int cy, int cw, int ch) {
            ImageProxy.PlaneProxy y = q.getPlanes()[0];
            ByteBuffer d = y.getBuffer();
            int row = y.getRowStride(), n = 0;
            long fine = 0, wide = 0;
            for (int r = ch / 6; r < ch * 5 / 6; r += 12) for (int x = cw / 6, k = (cy + r) * row + cx; x < cw * 5 / 6 - 16; x += 5) {
                int v = d.get(k + x) & 255, a = v - (d.get(k + x + 2) & 255), b = v - (d.get(k + x + 16) & 255);
                if (b > 30 || b < -30) { n++; wide += b * b; fine += a * a; }
            }
            return n > 400 && fine < wide * .035;
        }

        private void ready() { line.execute(() -> print(null, 0, 0, 0, (l, ms) -> { })); }

        private long mid() { long[] t = took.clone(); Arrays.sort(t); return t[t.length / 2]; }

        /** why = what the page is told, null = it asked for the end itself. */
        void end(String why) {
            if (over) return;
            over = true;
            if (why != null) tell(why, null, null);
            if (now == this) now = null;
            if (all != null) all.unbindAll();
            life.setCurrentState(Lifecycle.State.DESTROYED);
            line.shutdown();
            mem.edit().remove(BAD).apply();
            root.removeView(this);
        }
    }

    private static String kind(String f) {
        switch (f) {
            case "EAN_13": case "ISBN": return "EAN13";
            case "EAN_8": return "EAN8";
            case "UPC_A": return "UPCA";
            case "CODE_128": return "Code128";
            case "DATA_MATRIX": return "DataMatrix";
            default: return f.startsWith("CODE_39") ? "Code39" : f.startsWith("QR_CODE") ? "QRCode" : null;
        }
    }

    /** How the picture is, for the page's advice, counted like lib/scan/reader.js: m = brightness, g = share of pure white, st = rows that look like a barcode. */
    private static JSONObject how(ImageProxy q, int cx, int cy, int cw, int ch, boolean side) throws JSONException {
        ImageProxy.PlaneProxy y = q.getPlanes()[0];
        ByteBuffer d = y.getBuffer();
        int row = y.getRowStride(), w = side ? ch : cw, h = side ? cw : ch, n = 0, st = 0;
        long sum = 0, white = 0;
        int dy = Math.max(14, Math.round(h / 90f));
        int[] T = new int[w / 2 + 1], cell = new int[49];
        float bx = 0, by = 0;
        for (int r = Math.round(h * .12f); r < h * .88f; r += Math.max(6, Math.round(h / 60f))) {
            int p = -1, up = 0, turns = 0;
            for (int x = Math.round(w * .05f); x < w * .95f; x += 2) {
                int v = d.get(side ? (cy + x) * row + cx + r : (cy + r) * row + cx + x) & 255;
                n++;
                sum += v;
                if (v > 250) white++;
                if (p >= 0) {
                    int k = v - p > 28 ? 1 : p - v > 28 ? -1 : 0;
                    if (k != 0 && k != up) { up = k; T[turns++] = x; cell[r * 7 / h * 7 + x * 7 / w]++; }
                }
                p = v;
            }
            for (int z = 0; z + 14 < turns; z += 5) if (T[z + 14] - T[z] < 180 && bars(d, row, cx, cy, w, h, side, r, dy, T[z]) && bars(d, row, cx, cy, w, h, side, r + dy, dy, T[z])) { st++; bx += T[z] + 90; by += r; break; }
        }
        n = Math.max(1, n);
        // what the focus goes to: bars, also when they can't be read yet, else the densest print, else the middle
        double[] at = {.5, .5};
        if (st > 1) { at[0] = bx / st / w; at[1] = by / st / h; }
        else {
            int m = 24;
            for (int k = 0; k < 49; k++) if (cell[k] > m) { m = cell[k]; at[0] = (k % 7 + .5) / 7; at[1] = (k / 7 + .5) / 7; }
        }
        return new JSONObject().put("m", sum / n).put("g", Math.round(1000d * white / n) / 1000d).put("st", st).put("ax", at[0]).put("ay", at[1]);
    }

    /** A barcode looks the same a little further down (moved a bit sideways when it is tilted), print does not. Same as bars() of lib/scan/reader.js. */
    private static boolean bars(ByteBuffer d, int row, int cx, int cy, int w, int h, boolean side, int y, int dy, int x0) {
        final int n = 90;
        if (y + dy >= h || x0 + n * 2 > w) return false;
        for (int s = -14; s <= 14; s += 2) {
            if (x0 + s < 0 || x0 + s + n * 2 >= w) continue;
            double a = 0, b = 0, ab = 0, aa = 0, bb = 0;
            for (int i = 0; i < n; i++) {
                int u = x0 + i * 2, v = d.get(side ? (cy + u) * row + cx + y : (cy + y) * row + cx + u) & 255;
                u += s;
                int q = d.get(side ? (cy + u) * row + cx + y + dy : (cy + y + dy) * row + cx + u) & 255;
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
        private List<float[]> codes = new ArrayList<>();
        private long codesAt, aimAt = -9999, markEnd;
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

        void show(List<float[]> l) {
            long t = SystemClock.uptimeMillis();
            if (!l.isEmpty()) { codes = l; codesAt = t; postInvalidateDelayed(260); } else if (codes.isEmpty() || t - codesAt < 250) return; else codes = l;
            invalidate();
        }

        private static final java.util.regex.Pattern LABEL = java.util.regex.Pattern.compile("\\d\\s*(GB|TB)\\b|\\d/(64|128|256|512)\\b|\\b(SAMSUNG|GALAXY|REDMI|POCO|XIAOMI|REALME|VIVO|OPPO|IQOO|MOTOROLA|MOTO|NOTHING|ONEPLUS|INFINIX|TECNO|LAVA|NOKIA|ITEL|HONOR|IPHONE|AI\\+|TESTPHONE"
                + "|BLACK|WHITE|BLUE|GREEN|GR[AE]Y|SILVER|GOLD|GOLDEN|PURPLE|RED|PINK|VIOLET|LAVENDER|TITANIUM|BRONZE|ORANGE|YELLOW|CYAN|MINT|BROWN|MAROON|COPPER|BEIGE)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
        private final List<float[]> words2 = new ArrayList<>();
        private long printAt = -9999;

        /** A frame on the lines that look like the name, the storage or the colour. Only for the eye: what they mean is decided by the page. */
        void print(JSONArray l, int w, int h) {
            words2.clear();
            for (int i = 0; i < l.length(); i++) {
                JSONArray a = l.optJSONArray(i);
                if (a == null || a.optString(0).length() > 40 || !LABEL.matcher(a.optString(0)).find()) continue;
                words2.add(new float[]{(float) a.optDouble(2) / w, (float) a.optDouble(3) / h, (float) (a.optDouble(2) + a.optDouble(4)) / w, (float) (a.optDouble(3) + a.optDouble(5)) / h});
            }
            printAt = SystemClock.uptimeMillis();
            invalidate();
            postInvalidateDelayed(920);
        }

        void aim(float x, float y) { ax = x; ay = y; ring = Color.WHITE; aimAt = SystemClock.uptimeMillis(); invalidate(); postInvalidateDelayed(2520); }

        void aimed(boolean good) { ring = good ? 0xff4ade80 : 0xffffb020; aimAt = Math.max(aimAt, SystemClock.uptimeMillis() - 1000); invalidate(); postInvalidateDelayed(2520); }

        void say(String s) { if (java.util.Objects.equals(s, words)) return; words = s; setContentDescription(s); invalidate(); }

        void mark(int c, int ms) { colour = c; markEnd = SystemClock.uptimeMillis() + ms; invalidate(); postInvalidateDelayed(ms + 20); }

        @Override
        protected void onDraw(@NonNull Canvas c) {
            long t = SystemClock.uptimeMillis();
            float w = getWidth(), h = getHeight();
            if (t - codesAt < 250) {
                p.setColor(0xffffe14d);
                p.setStrokeWidth(3 * d);
                for (float[] q : codes) {
                    Path o = new Path();
                    o.moveTo(q[0] * w, q[1] * h);
                    for (int i = 2; i < 8; i += 2) o.lineTo(q[i] * w, q[i + 1] * h);
                    o.close();
                    c.drawPath(o, p);
                }
            }
            if (t - printAt < 900) {
                p.setColor(0xff4ade80);
                p.setStrokeWidth(3 * d);
                for (float[] q : words2) c.drawRoundRect(q[0] * w - 3 * d, q[1] * h - 3 * d, q[2] * w + 3 * d, q[3] * h + 3 * d, 4 * d, 4 * d, p);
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
