package app.island.mobile;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import android.widget.Toast;
import android.widget.FrameLayout;

import java.io.*;


public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;
    private SharedPreferences prefs;
    private boolean requesting;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("island", MODE_PRIVATE);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(245, 251, 255));
        FrameLayout frame = new FrameLayout(this);
        frame.addView(web);
        setContentView(frame);
        if (Build.VERSION.SDK_INT >= 35) {
            frame.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (!HOST.equals(url.getHost())) return null;
                String file = url.getPath().substring(1);
                try {
                    if (file.contains("..")) throw new IOException();
                    String ext = MimeTypeMap.getFileExtensionFromUrl(url.toString());
                    String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                    if ("js".equals(ext)) mime = "application/javascript";
                    if ("svg".equals(ext)) mime = "image/svg+xml";
                    return new WebResourceResponse(mime, "UTF-8", getAssets().open("web/" + file));
                } catch (IOException e) {
                    return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                            null, new ByteArrayInputStream(new byte[0]));
                }
            }

            @Override public void onPageFinished(WebView view, String url) { updateStatus(); }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!request.isForMainFrame()) return true;
                if (HOST.equals(uri.getHost()) && "https".equals(uri.getScheme()))
                    return !"/index.html".equals(uri.getPath());
                if ("island".equals(uri.getScheme()) && "overlay".equals(uri.getHost())) {
                    setOverlay("/on".equals(uri.getPath()));
                } else if ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) {
                    openLink(uri);
                }
                return true;
            }
        });
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private boolean enabled() {
        return prefs.getBoolean("overlay", false) && Settings.canDrawOverlays(this);
    }

    private void updateStatus() {
        web.evaluateJavascript("window.nativeStatus?.(" + enabled() + ")", null);
    }

    private void setOverlay(boolean value) {
        if (value && !Settings.canDrawOverlays(this)) {
            Intent permission = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
            Toast.makeText(this, "请选择「孤岛 Island」并允许显示在其他应用上层", Toast.LENGTH_LONG).show();
            try {
                requesting = true;
                startActivity(permission);
            } catch (ActivityNotFoundException e) {
                requesting = false;
                Toast.makeText(this, "请在系统设置中开启悬浮窗权限", Toast.LENGTH_LONG).show();
            }
            return;
        }
        prefs.edit().putBoolean("overlay", value).apply();
        updateStatus();
    }

    @Override protected void onResume() {
        super.onResume();
        stopService(new Intent(this, ReturnService.class));
        if (requesting) {
            requesting = false;
            prefs.edit().putBoolean("overlay", Settings.canDrawOverlays(this)).apply();
        }
        updateStatus();
    }

    private void openLink(Uri uri) {
        Intent link = new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String host = uri.getHost();
        if ("www.bilibili.com".equals(host)) link.setPackage("tv.danmaku.bili");
        if ("www.youtube.com".equals(host)) link.setPackage("com.google.android.youtube");
        if ("www.zhihu.com".equals(host)) link.setPackage("com.zhihu.android");
        if ("www.xiaohongshu.com".equals(host)) link.setPackage("com.xingin.xhs");
        Intent bubble = new Intent(this, ReturnService.class);
        if (enabled()) {
            try {
                startForegroundService(bubble);
            } catch (IllegalStateException | SecurityException denied) {
                Toast.makeText(this, "未能显示悬浮窗，可通过系统返回", Toast.LENGTH_SHORT).show();
            }
        }
        try {
            if (link.getPackage() != null) {
                try { startActivity(link); return; }
                catch (ActivityNotFoundException | SecurityException unavailable) { link.setPackage(null); }
            }
            startActivity(link);
        } catch (ActivityNotFoundException | SecurityException missing) {
            stopService(bubble);
            Toast.makeText(this, "未找到能打开该链接的应用", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
