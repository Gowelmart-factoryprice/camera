package in.gowelmart.gpscamera;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The app updates itself. version.json beside the file on the site: code = newest version, min = oldest one that may still be used, sha256 = the file's checksum.
 * Below min the app is covered until the update is in; between min and code it is only offered, once a day.
 * No answer, no internet or a fault while updating never locks anyone out: then the app can be used and the question comes again later.
 * Android itself refuses a file that is not signed with our key.
 * The file goes to the phone's own installer, the same as a file downloaded in Chrome, so that every question of the phone ("Install anyway") is on the screen.
 * The quiet way (PackageInstaller) hung on a real Xiaomi phone without any question; it is only the second try. While installing there is always a way out.
 */
final class Update {
    private static final String DONE = BuildConfig.APPLICATION_ID + ".INSTALLED";
    private static final long AGAIN = 30 * 60000L;

    private static final String SITE = BuildConfig.DEBUG ? "http://10.0.2.2:8000/" : BuildConfig.UPDATES;
    private final Activity me;
    private final FrameLayout root;
    private final ExecutorService line = Executors.newSingleThreadExecutor();
    private Page page;
    private JSONObject next;
    private boolean must, allow, busy, closed, quietly;
    private volatile int session = -1;      // answers about an older try are ignored
    private long looked = -AGAIN, quiet = -AGAIN;

    private final BroadcastReceiver answer = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) { installed(i); }
    };

    @SuppressLint("UnspecifiedRegisterReceiverFlag")      // the flag exists only since Android 13
    Update(Activity a, FrameLayout r) {
        me = a;
        root = r;
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(answer, new IntentFilter(DONE), Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(answer, new IntentFilter(DONE), BuildConfig.APPLICATION_ID + ".own", null);
    }

    boolean showing() { return page != null; }

    void close() {
        closed = true;
        me.unregisterReceiver(answer);
        line.shutdownNow();
    }

    /** Called whenever the app comes to the screen. */
    void look() {
        // back from the phone's setting "Allow from this source"
        if (allow) { allow = false; me.getPreferences(Context.MODE_PRIVATE).edit().remove("switch").apply(); if (page != null && may()) start(); return; }
        long now = SystemClock.elapsedRealtime();
        if (page != null || now - looked < AGAIN || now - quiet < AGAIN) return;
        looked = now;
        line.execute(() -> {
            try {
                JSONObject o = new JSONObject(new String(read(SITE + "version.json?" + System.currentTimeMillis()), "UTF-8"));
                int code = o.getInt("code"), min = o.getInt("min");
                if (code <= BuildConfig.VERSION_CODE) return;
                ui(() -> offer(o, min > BuildConfig.VERSION_CODE));
            } catch (Exception e) {      // no internet or a fault on the site: the camera simply works on, and the next opening asks again
                ui(() -> looked = -AGAIN);
            }
        });
    }

    private void offer(JSONObject o, boolean now) {
        String day = String.valueOf(System.currentTimeMillis() / 86400000L);
        if (!now && day.equals(me.getPreferences(Context.MODE_PRIVATE).getString("later", ""))) return;
        next = o;
        must = now;
        show(now ? "Update needed" : "New version", "Version " + o.optString("v", o.optString("name")) + " is ready." + (now ? " It is needed to go on." : "") + " " + (BuildConfig.TEAM.isEmpty() ? "Your photos and settings stay." : Main.SITE ? "Your settings stay." : "You stay signed in.") + "", "Update now", this::start);
        long left = System.currentTimeMillis() - me.getPreferences(Context.MODE_PRIVATE).getLong("switch", 0);
        if (left >= 0 && left < 600000) {      // the app was closed at the switch: go on where it was
            me.getPreferences(Context.MODE_PRIVATE).edit().remove("switch").apply();
            if (may()) { start(); return; }
        }
        if (!now) page.second("Later", () -> { me.getPreferences(Context.MODE_PRIVATE).edit().putString("later", day).apply(); hide(); });
    }

    private void show(String head, String text, String press, Runnable go) {
        hide();
        page = new Page(me, head, text, press, go);
        root.addView(page.view, new FrameLayout.LayoutParams(-1, -1));
    }

    private void hide() { if (page != null) root.removeView(page.view); page = null; }

    private void ui(Runnable r) { me.runOnUiThread(() -> { if (!closed) r.run(); }); }

    private void say(String t) { ui(() -> { if (page != null) page.text.setText(t); }); }

    private boolean may() { return Build.VERSION.SDK_INT < 26 || me.getPackageManager().canRequestPackageInstalls(); }

    private void start() {
        if (busy) return;
        if (!may()) {
            show("One switch first", "On the next screen switch on \"Allow from this source\", then go back. Some phones close the app at this: then open it again. This is asked only once.", "Open the switch", () -> {
                allow = true;
                me.getPreferences(Context.MODE_PRIVATE).edit().putLong("switch", System.currentTimeMillis()).commit();      // Android may end the app when the switch is turned
                try { me.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", me.getPackageName(), null))); }
                catch (ActivityNotFoundException e) { fail("The phone did not open its settings."); }
            });
            return;
        }
        busy = true;
        boolean second = quietly;
        show("Updating", "Downloading...", "Update now", this::start);
        page.go.setVisibility(View.GONE);
        JSONObject o = next;
        line.execute(() -> {
            try { File f = load(o); quietly = !second; if (second) install(f);      // "Try again" after a download takes the other way
                 else ui(() -> hand(f)); }
            catch (Exception e) { ui(() -> fail(e instanceof Wrong ? "The downloaded file is not right." : "The download did not work. Is the internet on?")); }
        });
    }

    private static final class Wrong extends IOException { }

    private static HttpURLConnection open(String u) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        if (c.getResponseCode() != 200) { c.disconnect(); throw new IOException("answer " + c.getResponseCode()); }
        return c;
    }

    private static byte[] read(String u) throws IOException {
        HttpURLConnection c = open(u);
        try (InputStream i = c.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = i.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 20000) throw new IOException("too long"); }
            return o.toByteArray();
        } finally { c.disconnect(); }
    }

    private File load(JSONObject o) throws Exception {
        File f = new File(me.getCacheDir(), "up/update.apk");
        f.getParentFile().mkdirs();
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        // the checksum in the address: never an older copy kept on the way
        HttpURLConnection c = open(SITE + o.getString("apk") + "?" + o.getString("sha256").substring(0, 12));
        try (InputStream i = c.getInputStream(); OutputStream w = new FileOutputStream(f)) {
            byte[] b = new byte[32768];
            long all = c.getContentLength(), sum = 0;
            for (int n; (n = i.read(b)) > 0; ) { w.write(b, 0, n); d.update(b, 0, n); sum += n; if (all > 0) say("Downloading... " + sum * 100 / all + "%"); }
        } finally { c.disconnect(); }
        StringBuilder h = new StringBuilder();
        for (byte x : d.digest()) h.append(String.format("%02x", x));
        PackageInfo p = me.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        if (!h.toString().equalsIgnoreCase(o.getString("sha256")) || p == null || !me.getPackageName().equals(p.packageName) || p.versionCode <= BuildConfig.VERSION_CODE) throw new Wrong();
        return f;
    }

    // the phone's own installer; it gives no answer, so the buttons are ready below it
    private void hand(File f) {
        busy = false;
        Uri u = androidx.core.content.FileProvider.getUriForFile(me, BuildConfig.APPLICATION_ID + ".files", f);
        for (String a : new String[]{Intent.ACTION_VIEW, "android.intent.action.INSTALL_PACKAGE"}) {
            try {
                me.startActivity(new Intent(a).setDataAndType(u, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                waiting();
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        start();
    }

    private void waiting() {
        show("Installing", "Press Update when the phone asks. If it warns, press \"More details\" and then \"Install anyway\". The app closes: then open it again.\n\nNothing happens?", "Try again", () -> { busy = false; start(); });
        page.more("Download in Chrome", this::chrome);
        page.second("Go on without it for now", this::later);
    }

    private void chrome() {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.UPDATES));
        try { me.startActivity(new Intent(i).setPackage("com.android.chrome")); }
        catch (ActivityNotFoundException | SecurityException e) { try { me.startActivity(i); } catch (ActivityNotFoundException x) { fail("No browser was found."); } }
    }

    private void later() { busy = false; quiet = SystemClock.elapsedRealtime(); hide(); }

    private void install(File f) throws IOException {
        ui(this::waiting);
        PackageInstaller in = me.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(me.getPackageName());
        for (PackageInstaller.SessionInfo o : in.getMySessions()) try { in.abandonSession(o.getSessionId()); } catch (RuntimeException ignored) { }
        session = in.createSession(p);
        try (PackageInstaller.Session s = in.openSession(session)) {
            try (InputStream i = new FileInputStream(f); OutputStream o = s.openWrite("app", 0, f.length())) {
                byte[] b = new byte[65536];
                for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
                s.fsync(o);
            }
            s.commit(result());
        }
    }

    private IntentSender result() {
        // Android fills in the answer, so the intent has to be changeable; it names our own package
        return PendingIntent.getBroadcast(me, 1, new Intent(DONE).setPackage(me.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender();
    }

    @SuppressWarnings("deprecation")
    private void installed(Intent i) {
        if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != session || page == null) return;
        int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (s == PackageInstaller.STATUS_SUCCESS) return;
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent q = i.getParcelableExtra(Intent.EXTRA_INTENT);
            try { if (q != null) { me.startActivity(q); return; } } catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        if (s == PackageInstaller.STATUS_FAILURE_ABORTED && next != null) { busy = false; offer(next, must); return; }      // Cancel was pressed: ask again
        fail("The phone did not install it.");
    }

    // a fault must not stop the work: the camera can be used, and the question comes back at the next opening or after half an hour
    private void fail(String why) {
        busy = false;
        show("The update did not work", why, "Try again", this::start);
        page.more("Download in Chrome", this::chrome);
        page.second("Go on without it for now", this::later);
    }
}
