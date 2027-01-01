package com.goallx.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String HOME = "file:///android_asset/index.html";
    private static final String ACTION_INSTALL = "com.goallx.app.INSTALL_STATUS";
    private static final int DEFAULT_LIMIT_MB = 100;

    private FrameLayout root;
    private WebView web;
    private View fullScreenView;
    private WebChromeClient.CustomViewCallback fullScreenCallback;
    private SharedPreferences prefs;
    private boolean updateDialogShown;
    private boolean waitingForPermission;

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
            } else if (status != PackageInstaller.STATUS_SUCCESS
                    && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                toast("Update not installed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("goallx", MODE_PRIVATE);
        getWindow().setStatusBarColor(Color.parseColor("#071321"));
        getWindow().setNavigationBarColor(Color.parseColor("#071321"));

        root = new FrameLayout(this);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#071321"));
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme();
                if (scheme.equals("goallx")) {
                    String current = view.getUrl();
                    if (current != null && current.startsWith(HOME)) showSettings();
                    return true;
                }
                if (scheme.equals("http") || scheme.equals("https") || scheme.equals("file")) return false;
                openOutside(uri);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url.startsWith(HOME)) addSettingsButton();
                autoClear();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                fullScreenView = view;
                fullScreenCallback = callback;
                root.addView(view, new FrameLayout.LayoutParams(-1, -1));
                web.setVisibility(View.GONE);
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }

            @Override
            public void onHideCustomView() {
                leaveFullScreen();
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String agent, String disposition, String type, long length) {
                openOutside(Uri.parse(url));
            }
        });

        IntentFilter filter = new IntentFilter(ACTION_INSTALL);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, filter);
        }

        if (state == null) removeLeftoverUpdate();
        autoClear();
        web.loadUrl(HOME);
        checkForUpdate(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingForPermission && canInstall()) {
            waitingForPermission = false;
            downloadAndInstall();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        autoClear();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(installReceiver);
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (fullScreenView != null) leaveFullScreen();
        else if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private void leaveFullScreen() {
        if (fullScreenView == null) return;
        root.removeView(fullScreenView);
        fullScreenView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        fullScreenCallback.onCustomViewHidden();
    }

    private void openOutside(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            toast("Could not open the link");
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void addSettingsButton() {
        web.evaluateJavascript("(function(){if(document.getElementById('gx-set'))return;"
                + "var a=document.createElement('a');a.id='gx-set';a.href='goallx://settings';"
                + "a.textContent='\\u2699';a.setAttribute('aria-label','App settings');"
                + "a.style.cssText='position:fixed;right:16px;bottom:16px;z-index:9999;width:48px;height:48px;"
                + "border-radius:24px;background:#e11d2e;color:#fff;font-size:26px;line-height:48px;"
                + "text-align:center;text-decoration:none;box-shadow:0 4px 14px rgba(0,0,0,.4)';"
                + "document.body.appendChild(a);})()", null);
    }

    // ---------- cache ----------

    private File serviceWorkerDir() {
        return new File(getApplicationInfo().dataDir, "app_webview/Default/Service Worker");
    }

    private long sizeOf(File f) {
        if (f.isFile()) return f.length();
        long total = 0;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) total += sizeOf(c);
        return total;
    }

    private long cacheBytes() {
        long update = new File(getCacheDir(), "update.apk").length();
        return sizeOf(getCacheDir()) - update + sizeOf(serviceWorkerDir());
    }

    private void delete(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) delete(c);
        f.delete();
    }

    private void clearAppCache() {
        web.clearCache(true);
        delete(serviceWorkerDir());
        File[] files = getCacheDir().listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.getName().equals("WebView") && !f.getName().equals("update.apk")) delete(f);
            }
        }
    }

    private void autoClear() {
        if (!prefs.getBoolean("auto_clear", true)) return;
        long limit = prefs.getInt("limit_mb", DEFAULT_LIMIT_MB) * 1024L * 1024L;
        if (cacheBytes() >= limit) clearAppCache();
    }

    // ---------- settings ----------

    private void showSettings() {
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        final TextView size = new TextView(this);
        size.setText(sizeText());
        final CheckBox auto = new CheckBox(this);
        auto.setText("Auto clear cache");
        auto.setChecked(prefs.getBoolean("auto_clear", true));
        TextView label = new TextView(this);
        label.setText("Clear when cache reaches (MB):");
        final EditText limit = new EditText(this);
        limit.setInputType(InputType.TYPE_CLASS_NUMBER);
        limit.setText(String.valueOf(prefs.getInt("limit_mb", DEFAULT_LIMIT_MB)));

        box.addView(size);
        box.addView(auto);
        box.addView(label);
        box.addView(limit, new ViewGroup.LayoutParams(-1, -2));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Goall X Settings (version " + Config.VERSION_NAME + ")")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    int mb = DEFAULT_LIMIT_MB;
                    try {
                        mb = Integer.parseInt(limit.getText().toString().trim());
                    } catch (NumberFormatException ignored) {
                    }
                    mb = Math.max(10, Math.min(mb, 2000));
                    prefs.edit().putBoolean("auto_clear", auto.isChecked()).putInt("limit_mb", mb).apply();
                    autoClear();
                    toast("Saved: " + mb + " MB");
                })
                .setNeutralButton("Clear now", (d, w) -> {
                    clearAppCache();
                    toast("Cache cleared");
                })
                .setNegativeButton("Check update", (d, w) -> checkForUpdate(true))
                .create();
        dialog.show();
    }

    private String sizeText() {
        return String.format(java.util.Locale.US, "Current cache: %.1f MB", cacheBytes() / 1048576.0);
    }

    // ---------- update ----------

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setUseCaches(false);
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        return c;
    }

    private void checkForUpdate(final boolean manual) {
        new Thread(() -> {
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = open(Config.BASE_URL + "version.json").getInputStream()) {
                    copy(in, out);
                }
                JSONObject json = new JSONObject(out.toString("UTF-8"));
                final int latest = json.getInt("versionCode");
                final String name = json.getString("versionName");
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (latest <= Config.VERSION_CODE) {
                        if (manual) toast("You have the latest version");
                    } else if (manual || !updateDialogShown) {
                        updateDialogShown = true;
                        new AlertDialog.Builder(this)
                                .setTitle("New update available")
                                .setMessage("Goall X " + name + " is now available.")
                                .setPositiveButton("Update", (d, w) -> startUpdate())
                                .setNegativeButton("Later", null)
                                .show();
                    }
                });
            } catch (Exception e) {
                if (manual) runOnUiThread(() -> toast("Could not check for updates"));
            }
        }).start();
    }

    private void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    private void startUpdate() {
        if (canInstall()) {
            downloadAndInstall();
            return;
        }
        waitingForPermission = true;
        toast("Turn on 'Install unknown apps' for Goall X, then come back");
        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName())));
    }

    private void downloadAndInstall() {
        final ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Downloading update...");
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            try {
                File apk = new File(getCacheDir(), "update.apk");
                try (InputStream in = open(Config.BASE_URL + "GoallX.apk").getInputStream();
                     OutputStream out = new FileOutputStream(apk)) {
                    copy(in, out);
                }
                install(apk);
                runOnUiThread(progress::dismiss);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    toast("Update failed, please try again");
                });
            } finally {
                // the installer has its own copy by now, so ours is never needed again
                new File(getCacheDir(), "update.apk").delete();
            }
        }).start();
    }

    // leftovers from a download or install that was interrupted or never confirmed
    private void removeLeftoverUpdate() {
        new File(getCacheDir(), "update.apk").delete();
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo info : installer.getMySessions()) {
            try {
                installer.abandonSession(info.getSessionId());
            } catch (Exception ignored) {
            }
        }
    }

    private void install(File apk) throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("goallx", 0, apk.length())) {
                copy(in, out);
                session.fsync(out);
            }
            Intent result = new Intent(ACTION_INSTALL).setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pending = PendingIntent.getBroadcast(this, id, result, flags);
            session.commit(pending.getIntentSender());
        }
    }
}
