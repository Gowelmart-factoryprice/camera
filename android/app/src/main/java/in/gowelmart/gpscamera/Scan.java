package in.gowelmart.gpscamera;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.List;

/** The camera, looking for a QR code. Nothing is saved or sent: every picture is only read here. The old camera interface is used because it works alike on all phones from Android 7. */
@SuppressWarnings("deprecation")
@SuppressLint("ViewConstructor")
final class Scan extends FrameLayout implements TextureView.SurfaceTextureListener {
    /** true = this was the right code, stop. */
    interface Found { boolean code(String text); }

    private final Activity me;
    private final Found found;
    private final Runnable broken;
    private final TextureView look;
    private final HandlerThread line = new HandlerThread("scan");
    private final Handler work;
    private Camera cam;                 // only touched on the scan line
    private int count;
    private volatile int turn;
    private volatile boolean closed;
    private int pw, ph;

    Scan(Activity a, Found f, Runnable close, Runnable broken) {
        super(a);
        me = a;
        found = f;
        this.broken = broken;
        line.start();
        work = new Handler(line.getLooper());
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        look = new TextureView(a);
        look.setSurfaceTextureListener(this);
        addView(look, new LayoutParams(-1, -1, Gravity.CENTER));
        addView(new Frame(a), new LayoutParams(-1, -1));
        int p = Math.round(16 * getResources().getDisplayMetrics().density);
        TextView t = new TextView(a);
        t.setText("Point the camera at the QR code");
        t.setTextSize(18);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundColor(0x99000000);
        t.setPadding(p, p, p, p);
        addView(t, new LayoutParams(-1, -2, Gravity.TOP));
        Button b = Page.button(a, "Cancel", a.getColor(R.color.second), close);
        LayoutParams l = new LayoutParams(-1, p * 7 / 2, Gravity.BOTTOM);
        l.setMargins(p, p, p, p);
        addView(b, l);
    }

    private static final class Frame extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Frame(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(Color.WHITE);
            p.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) * .36f, x = getWidth() / 2f, y = getHeight() / 2f, r = s / 9;
            c.drawRoundRect(x - s, y - s, x + s, y + s, r, r, p);
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
        int way = me.getWindowManager().getDefaultDisplay().getRotation();
        work.post(() -> open(t, way));
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture t) { }

    // the screen was turned
    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        int way = me.getWindowManager().getDefaultDisplay().getRotation();
        if (ow > 0) work.post(() -> { if (cam != null && !closed) try { cam.setDisplayOrientation(angle(way)); } catch (RuntimeException ignored) { } });
        post(this::fit);
    }

    private int id;

    private int angle(int way) {
        Camera.CameraInfo i = new Camera.CameraInfo();
        Camera.getCameraInfo(id, i);
        int d = way == Surface.ROTATION_90 ? 90 : way == Surface.ROTATION_180 ? 180 : way == Surface.ROTATION_270 ? 270 : 0;
        return turn = i.facing == Camera.CameraInfo.CAMERA_FACING_FRONT ? (360 - (i.orientation + d) % 360) % 360 : (i.orientation - d + 360) % 360;
    }

    private void open(SurfaceTexture t, int way) {
        if (closed) return;
        try {
            Camera.CameraInfo i = new Camera.CameraInfo();
            for (int k = Camera.getNumberOfCameras() - 1; k >= 0; k--) { Camera.getCameraInfo(k, i); if (i.facing == Camera.CameraInfo.CAMERA_FACING_BACK) id = k; }
            cam = Camera.open(id);
            Camera.Parameters p = cam.getParameters();
            Camera.Size best = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) if (best == null || far(s) < far(best)) best = s;
            p.setPreviewSize(best.width, best.height);
            List<String> f = p.getSupportedFocusModes();
            boolean self = f != null && f.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE), auto = !self && f != null && f.contains(Camera.Parameters.FOCUS_MODE_AUTO);
            if (self) p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE); else if (auto) p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            cam.setParameters(p);
            cam.setDisplayOrientation(angle(way));
            cam.setPreviewTexture(t);
            int w = best.width, h = best.height;
            post(() -> { pw = w; ph = h; fit(); });
            cam.addCallbackBuffer(new byte[w * h * 3 / 2 + 64]);
            cam.setPreviewCallbackWithBuffer((d, c) -> {
                if (closed) return;
                String s = Code.read(d, w, h, count++);
                if (s != null) post(() -> { if (!closed && found.code(s)) { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } });
                c.addCallbackBuffer(d);
            });
            cam.startPreview();
            if (auto) focus();
        } catch (Exception e) {      // another app holds the camera, or there is none
            android.util.Log.w("GoWelMart", "scan: " + e);
            shut();
            post(() -> { if (!closed) broken.run(); });
        }
    }

    private void focus() {
        if (closed || cam == null) return;
        try { cam.autoFocus((ok, c) -> { }); } catch (RuntimeException ignored) { }
        work.postDelayed(this::focus, 2000);
    }

    private static int far(Camera.Size s) { return Math.abs(s.width - 1920) + Math.abs(s.height - 1080); }

    // fills the screen without stretching the picture
    private void fit() {
        int w = getWidth(), h = getHeight();
        if (pw == 0 || w == 0) return;
        boolean up = turn % 180 != 0;
        float a = up ? ph : pw, b = up ? pw : ph, z = Math.max(w / a, h / b);
        LayoutParams l = (LayoutParams) look.getLayoutParams();
        l.width = Math.round(a * z);
        l.height = Math.round(b * z);
        look.setLayoutParams(l);
    }

    private void shut() {
        if (cam == null) return;
        try { cam.setPreviewCallbackWithBuffer(null); cam.stopPreview(); } catch (RuntimeException ignored) { }
        cam.release();
        cam = null;
    }

    void close() {
        if (closed) return;
        closed = true;
        work.post(this::shut);
        line.quitSafely();
    }
}
