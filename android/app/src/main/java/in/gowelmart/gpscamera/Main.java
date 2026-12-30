package in.gowelmart.gpscamera;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.location.LocationManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The live camera page in its own app. The page stays the only thing to maintain; here is only what a WebView cannot do by itself. */
public class Main extends Activity {
    static final String HOST = "gowelmart-factoryprice.github.io", ORIGIN = "https://" + HOST, HOME = ORIGIN + "/camera/";
    static final String SIGNAL = "org.thoughtcrime.securesms";
    static final int CAM = 7;
    static final String[] PLACE = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};

    private FrameLayout root;
    private WebView web;
    private View note, full;
    private WebChromeClient.CustomViewCallback fullEnd;
    private ValueCallback<Uri[]> picked;
    private File shot;
    private boolean failed;
    private long touched = -99999, settingsAt = -99999;
    private int files;
    private Update update;
    private final ExecutorService disk = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));
        setContentView(root);
        // newer Android draws apps under its bars: keep the page between them and above the keyboard
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, i) -> {
            Insets s = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return WindowInsets.CONSUMED;
        });
        disk.execute(this::clean);
        update = new Update(this, root);
        if (!make()) return;
        // both questions once at the start, before the page asks for them at the same moment
        need(join(PLACE, Manifest.permission.CAMERA), ok -> { if (web != null) web.loadUrl(HOME); });
    }

    @SuppressLint({"SetJavaScriptEnabled", "RequiresFeature"})
    private boolean make() {
        try {
            web = new WebView(this);
        } catch (RuntimeException e) {      // the phone has no working WebView
            old();
            return false;
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            web.destroy();
            web = null;
            old();
            return false;
        }
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        s.setUserAgentString(s.getUserAgentString() + " GoWelMartCamera/" + BuildConfig.VERSION_NAME);
        web.setBackgroundColor(getColor(R.color.bg));
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        WebViewCompat.addWebMessageListener(web, "GWNative", Collections.singleton(ORIGIN), (v, m, from, main, reply) -> {
            if (main) act(m.getData(), t -> runOnUiThread(() -> reply.postMessage(t)));
        });
        WebViewCompat.addDocumentStartJavaScript(web, asset("bridge.js"), Collections.singleton(ORIGIN));
        root.addView(web, 0, new FrameLayout.LayoutParams(-1, -1));
        return true;
    }

    // ---- what the page asks for (assets/bridge.js) ----
    interface Reply { void send(String t); }

    private void act(String data, Reply r) {
        int id = 0;
        try {
            JSONObject o = new JSONObject(data);
            final int n = id = o.getInt("id");
            switch (o.getString("do")) {
                case "new": {
                    String f = SystemClock.elapsedRealtime() + "-" + (++files);
                    String name = o.getString("name").replaceAll("[^A-Za-z0-9._-]", "_");
                    work(r, n, () -> {
                        File d = new File(out(), f);
                        if (!d.mkdirs() || !new File(d, name).createNewFile()) throw new IOException("new");
                        return new JSONObject().put("f", f);
                    });
                    break;
                }
                case "part": {
                    String f = o.getString("f"), d = o.getString("d");
                    work(r, n, () -> {
                        try (OutputStream w = new FileOutputStream(file(f), true)) { w.write(Base64.decode(d, Base64.DEFAULT)); }
                        return new JSONObject();
                    });
                    break;
                }
                case "save": {
                    String f = o.getString("f");
                    Runnable go = () -> work(r, n, () -> { save(file(f)); return new JSONObject(); });
                    if (Build.VERSION.SDK_INT >= 29) go.run();
                    else need(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, ok -> go.run());
                    break;
                }
                case "share": {
                    JSONArray a = o.getJSONArray("files");
                    ArrayList<Uri> u = new ArrayList<>();
                    boolean pic = false, vid = false;
                    for (int i = 0; i < a.length(); i++) {
                        File x = file(a.getString(i));
                        if (x.getName().endsWith(".jpg")) pic = true; else vid = true;
                        u.add(FileProvider.getUriForFile(this, getPackageName() + ".files", x));
                    }
                    share(u, pic && vid ? "*/*" : pic ? "image/jpeg" : vid ? "video/*" : "text/plain", o.optString("text"), o.optString("title"));
                    done(r, n, new JSONObject());
                    break;
                }
                case "copy":
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", o.getString("text")));
                    done(r, n, new JSONObject());
                    break;
                case "awake":
                    if (o.getBoolean("on")) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    done(r, n, new JSONObject());
                    break;
                case "say":
                    say(o.getString("text"));
                    done(r, n, new JSONObject());
                    break;
                default:
                    bad(r, n, "unknown");
            }
        } catch (Exception e) {
            bad(r, id, String.valueOf(e.getMessage()));
        }
    }

    interface Job { JSONObject run() throws Exception; }

    private void work(Reply r, int id, Job j) {
        disk.execute(() -> { try { done(r, id, j.run()); } catch (Exception e) { bad(r, id, String.valueOf(e.getMessage())); } });
    }

    private void done(Reply r, int id, JSONObject o) throws org.json.JSONException { r.send(o.put("id", id).put("ok", true).toString()); }

    private void bad(Reply r, int id, String why) {
        try { r.send(new JSONObject().put("id", id).put("ok", false).put("error", why).toString()); } catch (org.json.JSONException ignored) { }
    }

    // ---- files: cache/out/<number>/<name>, kept for a day because Signal reads them later ----
    private File out() { return new File(getCacheDir(), "out"); }

    private File file(String f) throws IOException {
        if (!f.matches("[0-9]+-[0-9]+")) throw new IOException("file");
        File[] l = new File(out(), f).listFiles();
        if (l == null || l.length != 1) throw new IOException("file");
        return l[0];
    }

    private void clean() {
        long old = System.currentTimeMillis() - 86400000L;
        File[] l = out().listFiles();
        if (l != null) for (File d : l) if (d.lastModified() < old) {
            File[] in = d.listFiles();
            if (in != null) for (File x : in) x.delete();
            d.delete();
        }
    }

    private void save(File f) throws IOException {
        String type = f.getName().endsWith(".jpg") ? "image/jpeg" : f.getName().endsWith(".mp4") ? "video/mp4" : "video/webm";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
            v.put(MediaStore.MediaColumns.MIME_TYPE, type);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new IOException("insert");
            try (InputStream i = new FileInputStream(f); OutputStream o = getContentResolver().openOutputStream(u)) {
                copy(i, o);
            } catch (IOException | RuntimeException e) {
                getContentResolver().delete(u, null, null);
                throw e;
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(u, v, null, null);
        } else {
            File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), t = new File(d, f.getName());
            d.mkdirs();
            String n = f.getName(), a = n.substring(0, n.lastIndexOf('.')), z = n.substring(n.lastIndexOf('.'));
            for (int k = 1; t.exists(); k++) t = new File(d, a + " (" + k + ")" + z);
            try (InputStream i = new FileInputStream(f); OutputStream o = new FileOutputStream(t)) { copy(i, o); }
            MediaScannerConnection.scanFile(this, new String[]{t.getPath()}, new String[]{type}, null);
        }
        File d = f.getParentFile();
        f.delete();
        if (d != null) d.delete();
    }

    private static void copy(InputStream i, OutputStream o) throws IOException {
        byte[] b = new byte[65536];
        for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
    }

    // photos and videos go straight to Signal; without Signal, and for the link of the app, the phone's share menu opens
    private void share(ArrayList<Uri> u, String type, String text, String title) {
        Intent i = new Intent(u.size() > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND).setType(type);
        if (!text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
        if (!title.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title);
        if (!u.isEmpty()) {
            if (u.size() > 1) i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, u); else i.putExtra(Intent.EXTRA_STREAM, u.get(0));
            ClipData c = ClipData.newRawUri("", u.get(0));
            for (int k = 1; k < u.size(); k++) c.addItem(new ClipData.Item(u.get(k)));
            i.setClipData(c);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent s = new Intent(i).setPackage(SIGNAL);
            if (s.resolveActivity(getPackageManager()) != null) try { startActivity(s); return; } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        startActivity(Intent.createChooser(i, null));
    }

    // ---- permissions, one question at a time ----
    interface Then { void go(boolean ok); }

    private static final class Ask { String[] p; Then t; long at; }

    private final ArrayDeque<Ask> asks = new ArrayDeque<>();

    private static String[] join(String[] a, String b) { String[] r = java.util.Arrays.copyOf(a, a.length + 1); r[a.length] = b; return r; }

    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void need(String[] p, Then t) {
        boolean all = true;
        for (String x : p) all &= has(x);
        if (all) { t.go(true); return; }
        Ask a = new Ask();
        a.p = p;
        a.t = t;
        asks.add(a);
        if (asks.size() == 1) ask();
    }

    private boolean all(String[] p) { boolean r = true; for (String x : p) r &= has(x); return r; }

    private void ask() {
        Ask a = asks.peek();
        if (a == null) return;
        if (all(a.p)) { asks.poll(); a.t.go(true); ask(); return; }
        a.at = SystemClock.elapsedRealtime();
        requestPermissions(a.p, 1);
    }

    // no answer at all: Android was still showing the question of this app's earlier start (the screen was made anew meanwhile). Then it is looked at again when the question is gone
    private int cut;

    @Override
    protected void onResume() {
        super.onResume();
        if (cut > 0) root.postDelayed(this::ask, 400);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (g.length == 0 && asks.peek() != null && ++cut < 5) {
            root.postDelayed(() -> { if (hasWindowFocus() && cut > 0) ask(); }, 1500);
            return;
        }
        cut = 0;
        Ask a = asks.poll();
        if (a == null) return;
        boolean all = all(a.p);
        // refused for good: Android shows no question any more. After a tap on "Try again" the right settings page opens instead
        long now = SystemClock.elapsedRealtime();
        if (!all && now - a.at < 500 && now - touched < 2500 && !(a.p == PLACE && has(PLACE[1])))
            settings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)),
                    "Tap Permissions and allow " + (a.p == PLACE ? "Location" : a.p[0].equals(Manifest.permission.CAMERA) ? "Camera" : "it"));
        a.t.go(all);
        ask();
    }

    private void settings(Intent i, String say) {
        long now = SystemClock.elapsedRealtime();
        if (now - settingsAt < 4000) return;
        settingsAt = now;
        try { startActivity(i); say(say); } catch (ActivityNotFoundException ignored) { }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        touched = SystemClock.elapsedRealtime();
        return super.dispatchTouchEvent(e);
    }

    private static boolean ours(Uri u) { return u != null && "https".equals(u.getScheme()) && HOST.equals(u.getHost()); }

    private final class Chrome extends WebChromeClient {
        @Override
        public void onPermissionRequest(PermissionRequest q) {
            List<String> p = new ArrayList<>();
            for (String r : q.getResources()) {
                if (r.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) p.add(0, Manifest.permission.CAMERA);
                else if (r.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) p.add(Manifest.permission.RECORD_AUDIO);
                else { q.deny(); return; }
            }
            if (!ours(q.getOrigin())) { q.deny(); return; }
            need(p.toArray(new String[0]), ok -> { if (ok) q.grant(q.getResources()); else q.deny(); });
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback c) {
            if (!ours(Uri.parse(origin))) { c.invoke(origin, false, false); return; }
            need(PLACE, ok -> {
                // a WebView does not notice that the phone's location is switched off, it only finds nothing. So it is told "no": the page then shows its card,
                // and a tap on "Turn on location" there opens the phone's switch
                LocationManager m = getSystemService(LocationManager.class);
                boolean on = m.isProviderEnabled(LocationManager.GPS_PROVIDER) || m.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
                c.invoke(origin, on && (ok || has(PLACE[1])), false);
                if (!on && SystemClock.elapsedRealtime() - touched < 1500) settings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "Switch on Location, then come back");
            });
        }

        // "Use the phone's own camera"
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams f) {
            if (picked != null) picked.onReceiveValue(null);
            picked = cb;
            need(new String[]{Manifest.permission.CAMERA}, ok -> {
                try {
                    if (!ok) throw new IOException("camera");
                    File d = new File(getCacheDir(), "cam");
                    d.mkdirs();
                    File[] l = d.listFiles();
                    if (l != null) for (File x : l) if (x.lastModified() < System.currentTimeMillis() - 600000) x.delete();
                    shot = new File(d, System.currentTimeMillis() + ".jpg");
                    Uri u = FileProvider.getUriForFile(Main.this, getPackageName() + ".files", shot);
                    Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    i.setClipData(ClipData.newRawUri("", u));
                    startActivityForResult(i, CAM);
                } catch (IOException | ActivityNotFoundException | SecurityException e) {
                    say("The phone's camera did not open");
                    if (picked != null) picked.onReceiveValue(null);
                    picked = null;
                }
            });
            return true;
        }

        @Override
        public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }

        @Override
        public void onShowCustomView(View v, CustomViewCallback c) {
            if (full != null) { c.onCustomViewHidden(); return; }
            full = v;
            fullEnd = c;
            v.setBackgroundColor(Color.BLACK);
            root.addView(v, new FrameLayout.LayoutParams(-1, -1));
        }

        @Override
        public void onHideCustomView() {
            if (full != null) root.removeView(full);
            full = null;
            fullEnd = null;
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != CAM || picked == null) return;
        picked.onReceiveValue(result == RESULT_OK && shot != null && shot.length() > 0 ? new Uri[]{Uri.fromFile(shot)} : null);
        picked = null;
    }

    private final class Client extends WebViewClient {
        // only the camera page itself stays in the app
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
            Uri u = q.getUrl();
            if (!q.isForMainFrame() || ours(u) && u.getPath() != null && u.getPath().startsWith("/camera/")) return false;
            if ("https".equals(u.getScheme()) || "http".equals(u.getScheme())) try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) { }
            return true;
        }

        @Override
        public void onPageStarted(WebView v, String url, Bitmap i) { failed = false; }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest q, WebResourceError e) {
            if (!q.isForMainFrame()) return;
            failed = true;
            note("No internet", "The camera needs it the first time. It goes on by itself when the internet is there.", "Try again", () -> web.loadUrl(HOME));
            // the internet often comes a moment later: goes on by itself
            View n = note;
            n.postDelayed(() -> { if (note == n && web != null) web.loadUrl(HOME); }, 4000);
        }

        @Override
        public void onPageFinished(WebView v, String url) { if (!failed) unnote(); }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            root.removeView(v);
            v.destroy();
            web = null;
            recreate();
            return true;
        }
    }

    // ---- a full page with one button ----
    private void old() {
        // on Android 7 to 9 Chrome itself usually does this work, later "Android System WebView"
        android.content.pm.PackageInfo w = WebViewCompat.getCurrentWebViewPackage(this);
        String p = w == null ? "com.google.android.webview" : w.packageName, n = p.equals("com.android.chrome") ? "Chrome" : "Android System WebView";
        note("One update is needed", "\"" + n + "\" on this phone is " + (w == null ? "missing or switched off" : "too old") + ". Update it in the Play Store, then close this app and open it again.", "Open Play Store", () -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + p))); } catch (ActivityNotFoundException ignored) { }
        });
    }

    private void note(String head, String text, String press, Runnable go) {
        unnote();
        Page p = new Page(this, head, text, press, go);
        root.addView(note = p.view, update == null || !update.showing() ? -1 : root.getChildCount() - 1, new FrameLayout.LayoutParams(-1, -1));
    }

    private void unnote() { if (note != null) root.removeView(note); note = null; }

    private void say(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }

    private String asset(String n) {
        try (InputStream i = getAssets().open(n)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            copy(i, o);
            return o.toString("UTF-8");
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    // ---- back closes the photo or the menu first; from the camera itself it leaves the app ----
    @Override
    public void onBackPressed() {
        if (full != null) { if (fullEnd != null) fullEnd.onCustomViewHidden(); return; }
        if (web != null && note == null && !update.showing() && web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    // the page itself stops camera and GPS when it is hidden
    @Override
    protected void onStart() { super.onStart(); if (web != null) web.onResume(); update.look(); }

    @Override
    protected void onStop() { if (web != null) web.onPause(); super.onStop(); }

    @Override
    protected void onDestroy() {
        if (web != null) { root.removeView(web); web.destroy(); web = null; }
        disk.shutdown();
        update.close();
        super.onDestroy();
    }
}
