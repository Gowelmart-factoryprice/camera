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
    static final String HOST = "gowelmart-factoryprice.github.io", ORIGIN = "https://" + HOST, HOME = ORIGIN + BuildConfig.PAGE;
    static final String SIGNAL = "org.thoughtcrime.securesms";
    static final boolean SITE = "s".equals(BuildConfig.TEAM), TEAM = !BuildConfig.TEAM.isEmpty() && !SITE;      // SITE = the main stock site, TEAM = a page with a private link
    static final int CAM = 7, PICK = 8;
    static final String[] PLACE = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};

    private FrameLayout root;
    private WebView web;
    private View note, full;
    private Page page;
    private WebChromeClient.CustomViewCallback fullEnd;
    private ValueCallback<Uri[]> picked;
    private File shot;
    private boolean failed;
    private long touched = -99999, settingsAt = -99999;
    private int files;
    private Update update;
    private Eye eye;
    private final ExecutorService disk = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));
        setContentView(root);
        tint();
        // newer Android draws apps under its bars: keep the page between them and above the keyboard
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, i) -> {
            Insets s = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return WindowInsets.CONSUMED;
        });
        disk.execute(this::clean);
        update = new Update(this, root);
        eye = new Eye(this, root);
        if (!make()) return;
        // both questions once at the start, before the page asks for them at the same moment
        if (SITE) {
            // the page that was open when Android closed the app; only its address is kept, the numbers are always read anew
            String u = b == null ? null : b.getString("at");
            first = u != null && inside(Uri.parse(u)) ? u : HOME;
            again();
        } else if (!TEAM) need(join(PLACE, Manifest.permission.CAMERA), ok -> { if (web != null) web.loadUrl(HOME); });
        else {
            // the photo that was taken when Android closed this app to make room for the phone's camera
            if (b != null && b.getString("shot") != null) shot = new File(b.getString("shot"));
            if (b != null || !came(getIntent())) home();
        }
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
        s.setUserAgentString(s.getUserAgentString() + (SITE ? " GoWelMartStock/" : " GoWelMartCamera/") + BuildConfig.VERSION_NAME);
        web.setBackgroundColor(colour());
        if (SITE) {      // "Desktop view" and zooming with two fingers, as in Chrome
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
            s.setBuiltInZoomControls(true);
            s.setDisplayZoomControls(false);
        }
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        WebViewCompat.addWebMessageListener(web, "GWNative", Collections.singleton(ORIGIN), (v, m, from, main, reply) -> {
            if (main) act(m.getData(), t -> runOnUiThread(() -> reply.postMessage(t)));
        });
        WebViewCompat.addDocumentStartJavaScript(web, "window.GWTEAM='" + BuildConfig.TEAM + "';window.GWEYE=" + Eye.HERE + ";\n" + asset("bridge.js"), Collections.singleton(ORIGIN));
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
                    String name = o.getString("name").replaceAll("[^A-Za-z0-9._ -]", "_");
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
                    Runnable go = () -> work(r, n, () -> { File x = file(f); save(x); if (SITE || x.getName().endsWith(".csv")) runOnUiThread(() -> say("Saved in Downloads")); return new JSONObject(); });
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
                        if (x.getName().matches(".*\\.(mp4|webm)")) vid = true; else pic = true;
                        u.add(FileProvider.getUriForFile(this, getPackageName() + ".files", x));
                    }
                    share(u, pic && vid ? "*/*" : pic ? "image/*" : vid ? "video/*" : "text/plain", o.optString("text"), o.optString("title"));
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
                // the page's question whether the location is allowed; a WebView answers that wrongly or not at all
                case "place":
                    done(r, n, new JSONObject().put("state", has(PLACE[0]) || has(PLACE[1]) ? "granted" : "prompt"));
                    break;
                // the Sheet refused the private link, or it belongs to the other team
                case "link": {
                    String w = o.getString("why");
                    done(r, n, new JSONObject());
                    if (TEAM && "bad".equals(w)) ask("This link has stopped", "It does not work any more. Ask for a new one, then scan its QR code or paste it.");
                    else if (TEAM && "device".equals(w)) ask("Not approved yet", "This link works only on the owner's approved devices. Make a fresh link in the purchase Sheet (Purchase sync, then Phone page link), then scan its QR code here within 15 minutes.");
                    else if (TEAM && "team".equals(w)) { keep(null); ask("Link of the other team", "This app is for the " + TEAMNAME + " team, and that link is for the other one. Scan or paste the right one."); }
                    break;
                }
                // a photo that another app shared, in pieces
                case "give": {
                    int k = o.getInt("k");
                    long at = o.getLong("at");
                    List<File> l = handed;
                    work(r, n, () -> {
                        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(l.get(k), "r")) {
                            byte[] b = new byte[(int) Math.min(768 * 1024, f.length() - at)];
                            f.seek(at);
                            f.readFully(b);
                            return new JSONObject().put("d", Base64.encodeToString(b, Base64.NO_WRAP));
                        }
                    });
                    break;
                }
                // the page's own colour, light or dark, goes behind the phone's bars and between two pages
                case "bar": {
                    int c = Color.parseColor(o.getString("c"));
                    if (SITE || TEAM) { mem().edit().putInt("bar", c).apply(); tint(); web.setBackgroundColor(c); }
                    done(r, n, new JSONObject());
                    break;
                }
                case "print":
                    if (SITE) print(o.optString("html"), o.optString("title", "GoWelMart"));
                    done(r, n, new JSONObject());
                    break;
                case "say":
                    say(o.getString("text"));
                    done(r, n, new JSONObject());
                    break;
                // Scan QC: the phone's own camera on top of the page (Eye.java)
                case "eye": {
                    int k = o.getInt("n");
                    String w = o.getString("go");
                    runOnUiThread(() -> eye(k, w, o, r));
                    done(r, n, new JSONObject());
                    break;
                }
                default:
                    bad(r, n, "unknown");
            }
        } catch (Exception e) {
            bad(r, id, String.valueOf(e.getMessage()));
        }
    }

    private int eyes;      // the page's last opening that is still wanted

    private void eye(int k, String w, JSONObject o, Reply r) {
        if (web == null || eye == null) return;
        Eye.Told t = m -> { try { r.send(m.put("eye", k).toString()); } catch (org.json.JSONException ignored) { } };
        switch (w) {
            case "open":
                eyes = k;
                if (!has(Manifest.permission.CAMERA)) try { t.tell(new JSONObject().put("s", "asking")); } catch (org.json.JSONException ignored) { }
                need(new String[]{Manifest.permission.CAMERA}, ok -> {
                    if (eyes != k || web == null) return;
                    if (ok) eye.open(k, web, where == null || where.optInt("n") != k ? o : where, t);
                    else try { t.tell(new JSONObject().put("s", "denied")); } catch (org.json.JSONException ignored) { }
                });
                break;
            case "place": where = o; eye.place(k, o); break;
            case "text": eye.text(k); break;
            case "light": eye.light(k, o.optBoolean("on")); break;
            case "saver": eye.saver(o.optBoolean("on")); break;
            case "line": eye.line(k, (float) o.optDouble("y", -1), (float) o.optDouble("x1", 0), (float) o.optDouble("x2", 1)); break;
            case "done": eye.done(o.optBoolean("on")); break;
            case "mark": try { eye.mark(Color.parseColor(o.optString("c")), Math.max(50, Math.min(3000, o.optInt("ms", 600)))); } catch (IllegalArgumentException ignored) { } break;
            case "close": if (eyes == k) eyes = 0; eye.close(k); break;
        }
    }

    private JSONObject where;

    // another page, or the app goes to the back
    private void shutEye(String why) { eyes = 0; where = null; if (eye != null) eye.stop(why); }

    private int colour() { return (SITE || TEAM) && mem().contains("bar") ? mem().getInt("bar", 0) : getColor(R.color.bg); }

    // the app's own screens (asking for the link, no internet) follow the phone's light or dark, the page has a switch of its own
    private void tint() {
        if (!mem().contains("bar") || !SITE && !TEAM) return;
        bar(TEAM && note != null ? getColor(R.color.bg) : colour());
    }

    @SuppressWarnings("deprecation")
    private void bar(int c) {
        boolean light = Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c) > 1400;
        root.setBackgroundColor(c);
        getWindow().setStatusBarColor(c);
        if (Build.VERSION.SDK_INT >= 26 || !light) getWindow().setNavigationBarColor(c);
        View v = getWindow().getDecorView();
        int f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        v.setSystemUiVisibility(light ? v.getSystemUiVisibility() | f : v.getSystemUiVisibility() & ~f);
        if (Build.VERSION.SDK_INT >= 30 && v.getWindowInsetsController() != null) {
            int a = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            v.getWindowInsetsController().setSystemBarsAppearance(light ? a : 0, a);
        }
    }

    // the phone's print window, which can also save a PDF. The paper is a page of its own that stays until the next one
    private WebView paper;

    private void print(String html, String title) {
        android.print.PrintManager m = getSystemService(android.print.PrintManager.class);
        if (m == null) { say("This phone cannot print"); return; }
        if (html.isEmpty()) { m.print(title, web.createPrintDocumentAdapter(title), null); return; }
        if (paper != null) paper.destroy();
        paper = new WebView(this);
        paper.setWebViewClient(new WebViewClient() {
            private boolean out;
            @Override
            public void onPageFinished(WebView v, String u) { if (!out) try { out = true; m.print(title, v.createPrintDocumentAdapter(title), null); } catch (RuntimeException e) { say("The print window did not open"); } }
        });
        paper.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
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
        for (String n : new String[]{"pick", "come"}) wipe(new File(getCacheDir(), n), System.currentTimeMillis() - 86400000L);
        long old = System.currentTimeMillis() - 86400000L;
        File[] l = out().listFiles();
        if (l != null) for (File d : l) if (d.lastModified() < old) {
            File[] in = d.listFiles();
            if (in != null) for (File x : in) x.delete();
            d.delete();
        }
    }

    private static void wipe(File d, long before) {
        File[] l = d.listFiles();
        if (l != null) for (File x : l) if (x.lastModified() < before && !x.isDirectory() || x.isDirectory() && x.lastModified() < before) {
            File[] in = x.listFiles();
            if (in != null) for (File y : in) y.delete();
            x.delete();
        }
    }

    private static String kind(String n) {
        String t = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(n.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT));
        return t == null ? "application/octet-stream" : t;
    }

    private void save(File f) throws IOException {
        String type = f.getName().endsWith(".jpg") ? "image/jpeg" : f.getName().endsWith(".mp4") ? "video/mp4" : f.getName().endsWith(".csv") ? "text/csv" : f.getName().endsWith(".png") ? "image/png" : f.getName().endsWith(".webm") ? "video/webm"
                : kind(f.getName());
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
            if (SITE || !f.isCaptureEnabled()) {
                // for CSV and Excel every file is offered: phones name their kinds differently, and the page checks the file itself
                Intent g = new Intent(Intent.ACTION_GET_CONTENT).setType(SITE ? "*/*" : "image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, f.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(g, PICK); }
                catch (ActivityNotFoundException e) { picked = null; cb.onReceiveValue(null); say(SITE ? "No app for files on this phone" : "No app for photos on this phone"); }
                return true;
            }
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
            if (SITE) bars(false);
        }

        @Override
        public void onHideCustomView() {
            if (SITE) bars(true);
            if (full != null) root.removeView(full);
            full = null;
            fullEnd = null;
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == PICK) {
            List<Uri> u = result == RESULT_OK && data != null ? uris(data) : new ArrayList<>();
            ValueCallback<Uri[]> c = picked;
            picked = null;
            if (c == null) return;
            if (u.isEmpty()) { c.onReceiveValue(null); return; }
            fetch(u, "pick", l -> {
                Uri[] a = new Uri[l.size()];
                for (int i = 0; i < a.length; i++) a[i] = Uri.fromFile(l.get(i));
                c.onReceiveValue(a.length == 0 ? null : a);
            });
            return;
        }
        if (code != CAM) return;
        boolean ok = result == RESULT_OK && shot != null && shot.length() > 0;
        if (picked == null) {      // this app was closed meanwhile: the photo comes in like a shared one, so it is not lost
            if (TEAM && ok) { come = Collections.singletonList(shot); give(); }
            return;
        }
        picked.onReceiveValue(ok ? new Uri[]{Uri.fromFile(shot)} : null);
        picked = null;
    }

    // Full screen of the site hides the phone's own bars, too; a swipe from the edge shows them for a moment
    @SuppressWarnings("deprecation")
    private void bars(boolean on) {
        View v = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = v.getWindowInsetsController();
            if (c == null) return;
            c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (on) c.show(WindowInsets.Type.systemBars()); else c.hide(WindowInsets.Type.systemBars());
        } else {
            int f = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            v.setSystemUiVisibility(on ? v.getSystemUiVisibility() & ~f : v.getSystemUiVisibility() | f);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (SITE && web != null) b.putString("at", web.getUrl());
        if (TEAM && picked != null && shot != null) b.putString("shot", shot.getPath());
    }

    // ---- photos of other apps: copied here with their name and time, because the page takes the photo's time from the file ----
    interface Files { void go(List<File> l); }

    @SuppressWarnings("deprecation")
    private static List<Uri> uris(Intent i) {
        List<Uri> l = new ArrayList<>();
        ClipData c = i.getClipData();
        if (c != null) for (int k = 0; k < c.getItemCount(); k++) if (c.getItemAt(k).getUri() != null) l.add(c.getItemAt(k).getUri());
        if (l.isEmpty() && Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            ArrayList<Uri> e = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (e != null) l.addAll(e);
        }
        if (l.isEmpty() && Intent.ACTION_SEND.equals(i.getAction())) { Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM); if (u != null) l.add(u); }
        if (l.isEmpty() && i.getData() != null) l.add(i.getData());
        return l.size() > (SITE ? 50 : 10) ? l.subList(0, SITE ? 50 : 10) : l;
    }

    private void fetch(List<Uri> u, String dir, Files then) {
        disk.execute(() -> {
            List<File> l = new ArrayList<>();
            for (int k = 0; k < u.size(); k++) try {
                // only what another app hands over, never a file of this app itself
                if (!"content".equals(u.get(k).getScheme()) || (getPackageName() + ".files").equals(u.get(k).getAuthority())) continue;
                String name = "photo.jpg";
                long at = 0;
                try (android.database.Cursor c = getContentResolver().query(u.get(k), null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int n = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME), m = c.getColumnIndex("last_modified"), d = c.getColumnIndex("date_modified");
                        if (n >= 0 && c.getString(n) != null) name = c.getString(n).replaceAll(SITE ? "[/\\\\\\p{Cntrl}]" : "[^A-Za-z0-9._ -]", "_");
                        if (m >= 0) at = c.getLong(m);
                        if (at == 0 && d >= 0) at = c.getLong(d) * 1000;
                    }
                } catch (RuntimeException ignored) { }      // some apps answer nothing about their files
                File d = new File(new File(getCacheDir(), dir), System.currentTimeMillis() + "-" + (++files));
                if (!d.mkdirs()) continue;
                File f = new File(d, name.isEmpty() ? "photo.jpg" : name);
                try (InputStream i = getContentResolver().openInputStream(u.get(k)); OutputStream o = new FileOutputStream(f)) { copy(i, o); }
                if (at > 0) f.setLastModified(at);
                l.add(f);
            } catch (IOException | RuntimeException e) { android.util.Log.w("GoWelMart", "photo not read: " + e.getClass().getSimpleName()); }
            runOnUiThread(() -> { if (l.size() < u.size()) say(SITE ? "The file could not be read" : l.isEmpty() ? "The photo could not be read" : "Not all photos could be read"); then.go(l); });
        });
    }

    // ---- the private link of the Purchase and the Warehouse app. It is never in the app itself: each phone gets it once ----
    private static final java.util.regex.Pattern LINK = java.util.regex.Pattern.compile("(?:^|[#/\\s])([\\w-]{20,}\\.[0-9a-f]{20,}(?:\\.[0-9a-f]{32})?)(?=$|[\\s?&\"'<>)])");
    private static final String TEAMNAME = "p".equals(BuildConfig.TEAM) ? "Purchase" : "Warehouse";
    private List<File> come = Collections.emptyList(), handed = come;
    private boolean ready, fresh, linking;

    private android.content.SharedPreferences mem() { return getSharedPreferences("app", MODE_PRIVATE); }

    private void keep(String l) { if (l == null) mem().edit().remove("link").apply(); else mem().edit().putString("link", l).apply(); }

    private static String linkIn(CharSequence t) {
        java.util.regex.Matcher m = LINK.matcher(t == null ? "" : t.length() > 4000 ? t.subSequence(0, 4000) : t);
        return m.find() ? m.group(1) : null;
    }

    private void home() {
        String l = mem().getString("link", null);
        if (l == null) ask("Open your link once", "Scan the QR code of the " + TEAMNAME + " link. Or copy the link that you got (press and hold it, then Copy) and press Paste the link. After that this app opens by itself.");
        else go(l);
    }

    private void go(String l) {
        unnote();
        unscan();
        if (web == null) { old(); return; }
        ready = false;
        // the page would not start again for a change behind the # only
        String now = web.getUrl();
        fresh = now != null && now.startsWith(HOME);
        web.loadUrl(HOME + (fresh ? "?a=" + System.currentTimeMillis() : "") + "#" + l);
    }

    private void ask(String head, String text) {
        note(head, text, "Scan QR code", this::scan);
        page.more("Paste the link", () -> {
            ClipData c = getSystemService(ClipboardManager.class).getPrimaryClip();
            String l = c == null || c.getItemCount() == 0 ? null : linkIn(c.getItemAt(0).coerceToText(this));
            if (l == null) say("No GoWelMart link was copied. Copy it first, then press here again."); else take(l);
        });
        linking = true;
        if (mem().getString("link", null) != null) page.second("Back", this::home);
    }

    // the QR code that the purchase Sheet shows under Phone page link. It holds the same link, so it goes the same way as a pasted one
    private Scan scan;
    private long told = -9999;

    private void scan() {
        need(new String[]{Manifest.permission.CAMERA}, ok -> {
            if (scan != null || !asking()) return;
            if (!ok) { say("Allow the camera to scan, or press Paste the link"); return; }
            scan = new Scan(this, t -> {
                String l = linkIn(t);
                if (scan == null) return false;
                if (l == null) {
                    if (SystemClock.elapsedRealtime() - told > 4000) { told = SystemClock.elapsedRealtime(); say("That is not a GoWelMart link"); }
                    return false;
                }
                unscan();
                take(l);
                return true;
            }, this::unscan, () -> { unscan(); say("The camera did not open. Close other camera apps and try again, or press Paste the link"); });
            root.addView(scan, update.showing() ? root.getChildCount() - 1 : -1, new FrameLayout.LayoutParams(-1, -1));
        });
    }

    private void unscan() {
        if (scan == null) return;
        Scan s = scan;
        scan = null;
        s.close();
        root.removeView(s);
    }

    // the third part of an owner's link is good once: it is used now and not kept
    private void take(String l) {
        String[] p = l.split("\\.");
        keep(p[0] + "." + p[1]);
        go(l);
    }

    // what another app or the download page sent. true = this shows something by itself
    private boolean came(Intent i) {
        if (!TEAM || i == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return false;
        String a = i.getAction();
        if ("in.gowelmart.CHANGE_LINK".equals(a)) { ask("Change the link", "Scan the QR code of the new " + TEAMNAME + " link, or copy the link and press Paste the link."); return true; }
        boolean send = Intent.ACTION_SEND.equals(a) || Intent.ACTION_SEND_MULTIPLE.equals(a);
        if (send && i.getType() != null && i.getType().startsWith("image/")) {
            fetch(uris(i), "come", l -> { if (!l.isEmpty()) { come = l; give(); } });
            return false;
        }
        String l = Intent.ACTION_VIEW.equals(a) ? linkIn(i.getDataString()) : send ? linkIn(i.getStringExtra(Intent.EXTRA_TEXT)) : null, now = mem().getString("link", null);
        if (l == null) { if (send) say("No GoWelMart link in it"); return false; }
        if (now == null) take(l);
        else if ((l + ".").startsWith(now + ".") && l.length() == now.length()) return false;
        else {      // any web page could send one: never change a working link without asking
            note("Change to another link?", "This app already has a link. Change it only if you were given a new one.", "Use the new link", () -> take(l));
            linking = true;
            page.second("Keep the old one", this::home);
        }
        return true;
    }

    @Override
    protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); came(i); }

    // hands shared photos to the page, once it is there
    private void give() {
        if (come.isEmpty() || !ready || web == null) return;
        try {
            JSONArray a = new JSONArray();
            for (File f : come) a.put(new JSONObject().put("n", f.getName()).put("s", f.length()).put("t", f.lastModified()));
            handed = come;
            come = Collections.emptyList();
            ready = false;      // the page starts anew with them
            web.evaluateJavascript("window.GWShared&&GWShared(" + a + ")", null);
        } catch (org.json.JSONException ignored) { }
    }

    // the phone page with the private links lies in the main site's folder, but is an app of its own
    private static boolean inside(Uri u) { return ours(u) && u.getPath() != null && u.getPath().startsWith(BuildConfig.PAGE) && !(SITE && u.getPath().startsWith(BuildConfig.PAGE + "qc/")); }

    private final class Client extends WebViewClient {
        // only the camera page itself stays in the app
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
            Uri u = q.getUrl();
            if (!q.isForMainFrame() || inside(u)) return false;
            if ("https".equals(u.getScheme()) || "http".equals(u.getScheme())) try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) { }
            return true;
        }

        @Override
        public void onPageStarted(WebView v, String url, Bitmap i) { failed = false; shutEye(null); }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest q, WebResourceError e) {
            if (!q.isForMainFrame()) return;
            failed = true;
            note("No internet", "" + (SITE ? "The stock numbers always come fresh from the site." : TEAM ? "This app needs it." : "The camera needs it the first time.") + " It goes on by itself when the internet is there.", "Try again", Main.this::again);
            // the internet often comes a moment later: goes on by itself
            View n = note;
            n.postDelayed(() -> { if (note == n && web != null) again(); }, 4000);
        }

        @Override
        public void onPageFinished(WebView v, String url) {
            if (!ours(Uri.parse(url))) return;
            if (!failed && (!TEAM || !asking())) unnote();
            if (!failed && TEAM) { ready = true; if (fresh) web.clearHistory(); fresh = false; give(); if (has(Manifest.permission.CAMERA)) root.postDelayed(() -> { if (eye != null && !isDestroyed()) eye.warm(); }, 2500); }
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            shutEye(null);
            root.removeView(v);
            v.destroy();
            web = null;
            recreate();
            return true;
        }
    }

    private void again() {
        if (TEAM) home();
        else if (!SITE) web.loadUrl(HOME);
        else if (!net()) offline();      // the browser part could still have the page of a moment ago: old stock is never shown as if it were new
        else if (web.getUrl() != null) web.reload();
        else web.loadUrl(first);
    }

    private void offline() {
        note("No internet", "The stock numbers always come fresh from the site. It goes on by itself when the internet is there.", "Try again", this::again);
        View n = note;
        n.postDelayed(() -> { if (note == n && web != null) again(); }, 4000);
    }

    // ---- the stock site: is there a connection? Lost while a page is open: a line at the bottom says that the numbers can be old ----
    private String first = HOME;
    private android.widget.TextView lost;
    private android.net.ConnectivityManager.NetworkCallback line;

    @SuppressLint("MissingPermission")      // only the stock app asks, and has the permission
    private boolean net() { return getSystemService(android.net.ConnectivityManager.class).getActiveNetwork() != null; }

    private void lost() {
        boolean show = !net() && note == null && web != null;
        if (show == (lost != null)) return;
        if (!show) { root.removeView(lost); lost = null; return; }
        int p = Math.round(12 * getResources().getDisplayMetrics().density);
        lost = new android.widget.TextView(this);
        lost.setText("No internet. These numbers can be old.");
        lost.setTextSize(15);
        lost.setTextColor(0xff422006);
        lost.setBackgroundColor(0xfffcd34d);
        lost.setGravity(android.view.Gravity.CENTER);
        lost.setPadding(p, p, p, p);
        root.addView(lost, 1, new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM));
    }

    @SuppressLint("MissingPermission")
    private void watch(boolean on) {
        android.net.ConnectivityManager m = getSystemService(android.net.ConnectivityManager.class);
        try {
            if (!on) { if (line != null) m.unregisterNetworkCallback(line); line = null; return; }
            // changing from Wi-Fi to mobile data has a short gap: that is not told
            root.postDelayed(this::lost, 1500);
            if (line != null) return;
            m.registerDefaultNetworkCallback(line = new android.net.ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(android.net.Network n) { root.postDelayed(Main.this::lost, 300); }
                @Override
                public void onLost(android.net.Network n) { root.postDelayed(Main.this::lost, 2500); }
            });
        } catch (RuntimeException e) { line = null; }
    }

    // a page about the link stays in front of the web page behind it
    private boolean asking() { return note != null && linking; }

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
        unscan();
        linking = false;
        page = new Page(this, head, text, press, go);
        root.addView(note = page.view, update == null || !update.showing() ? -1 : root.getChildCount() - 1, new FrameLayout.LayoutParams(-1, -1));
        if (TEAM) tint();
    }

    private void unnote() { if (note == null) return; root.removeView(note); note = null; if (TEAM) tint(); }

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
        if (scan != null && !update.showing()) { unscan(); return; }
        if (full != null) { if (fullEnd != null) fullEnd.onCustomViewHidden(); return; }
        if (web != null && note == null && !update.showing() && web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    // the page itself stops camera and GPS when it is hidden
    @Override
    protected void onStart() { super.onStart(); if (web != null) web.onResume(); update.look(); if (SITE) watch(true); }

    @Override
    protected void onStop() { unscan(); shutEye("end"); if (SITE) watch(false); if (web != null) web.onPause(); super.onStop(); }

    @Override
    protected void onDestroy() {
        unscan();
        shutEye(null);
        if (paper != null) paper.destroy();
        if (web != null) { root.removeView(web); web.destroy(); web = null; }
        disk.shutdown();
        update.close();
        super.onDestroy();
    }
}
