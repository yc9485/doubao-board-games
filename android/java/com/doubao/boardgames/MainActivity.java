package com.doubao.boardgames;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/**
 * 单 WebView 壳 + 经典蓝牙通道。
 * 页面走 file:///android_asset，离线运行；蓝牙通过 BTNative 桥接给 JS。
 */
public class MainActivity extends Activity {

    private static final String BG = "#0A0C11";
    private static final int REQ_BT_CONNECT = 101;
    private static final int REQ_NOTIFY = 102;

    /** 聊天推送：单个通知位，后来的消息盖住上一条 */
    private static final String CH_CHAT = "chat";
    private static final int ID_CHAT = 0x0C0A;

    private WebView web;
    private BtLink bt;
    private volatile boolean foreground = false;
    private volatile String peerName = "对手";

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window win = getWindow();
        win.setStatusBarColor(Color.parseColor(BG));
        win.setNavigationBarColor(Color.parseColor(BG));
        win.setBackgroundDrawableResource(R.color.bg);

        bt = new BtLink(this, new BtLink.Sink() {
            @Override
            public void emit(String json) {
                postJs("window.__btEvent && window.__btEvent(" + JSONObject.quote(json) + ");");
                onNativeEvent(json);   // 后台也收得到消息，交给系统通知兜底推送
            }
        });

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor(BG));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false); // 让 WebAudio 音效可播
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "BTNative");

        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");

        ensureBluetoothPermission();
        ensureNotifyPermission();
    }

    /* ---------------- JS 桥 ---------------- */

    public class Bridge {

        @JavascriptInterface
        public String info() {
            return bt.info();
        }

        @JavascriptInterface
        public void host() {
            bt.host();
        }

        @JavascriptInterface
        public void join(String address) {
            bt.join(address);
        }

        @JavascriptInterface
        public void send(String message) {
            bt.send(message);
        }

        @JavascriptInterface
        public void close() {
            bt.closeAll(true);
        }

        @JavascriptInterface
        public void log(String text) {
            bt.log(text);
        }

        /** 唤起系统的「开启蓝牙」确认框 */
        @JavascriptInterface
        public void enableBt() {
            try {
                startActivity(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            }
        }

        /** 打开本应用的系统设置页，方便授予「附近的设备」权限 */
        @JavascriptInterface
        public void appSettings() {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception ignored) { }
        }
    }

    /* ---------------- 聊天推送 ---------------- */

    /** WebView 在后台会被暂停，所以推送直接在原生侧判断并弹出 */
    private void onNativeEvent(String json) {
        try {
            JSONObject ev = new JSONObject(json);
            String type = ev.optString("type");
            if ("connected".equals(type)) {
                String n = ev.optString("name", "");
                peerName = n.isEmpty() ? "对手" : n;
                cancelChatNotification();
            } else if ("state".equals(type) && "closed".equals(ev.optString("state"))) {
                cancelChatNotification();
            } else if ("message".equals(type)) {
                JSONObject m = new JSONObject(ev.optString("data", "{}"));
                String t = m.optString("t");
                if ("hello".equals(t)) {
                    String n = m.optString("name", "");
                    if (!n.isEmpty()) peerName = n;
                } else if ("chat".equals(t)) {
                    String text = m.optString("m", "");
                    if (!text.isEmpty() && !foreground) pushChatNotification(text);
                }
            }
        } catch (Exception ignored) { }
    }

    private void pushChatNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !canNotify()) return;
            ensureChannel(nm);
            Intent it = new Intent(this, MainActivity.class);
            it.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int pf = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) pf |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(this, ID_CHAT, it, pf);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CH_CHAT)
                    : new Notification.Builder(this);
            b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(peerName + " 发来消息")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setWhen(System.currentTimeMillis());
            if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH);
            nm.notify(ID_CHAT, b.build());
        } catch (Exception ignored) { }
    }

    @android.annotation.TargetApi(26)
    private void ensureChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationChannel ch = new NotificationChannel(CH_CHAT, "对局消息",
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("蓝牙对手发来的消息");
        ch.enableVibration(true);
        ch.setVibrationPattern(new long[]{0, 60, 60, 60});
        ch.setShowBadge(true);
        nm.createNotificationChannel(ch);
    }

    private void cancelChatNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ID_CHAT);
        } catch (Exception ignored) { }
    }

    private boolean canNotify() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void ensureNotifyPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (canNotify()) return;
        try {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        } catch (Exception ignored) { }
    }

    private void postJs(final String code) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web != null) web.evaluateJavascript(code, null);
            }
        });
    }

    /* ---------------- 权限 ---------------- */

    private void ensureBluetoothPermission() {
        if (Build.VERSION.SDK_INT < 31) return;
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT_CONNECT);
        } catch (Exception ignored) { }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_CONNECT) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            postJs("window.__btEvent && window.__btEvent({\"type\":\"permission\",\"granted\":"
                    + granted + "});");
        }
    }

    /* ---------------- 生命周期 ---------------- */

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript(
                "(function(){try{return (window.__consumeBack && window.__consumeBack()) ? 'true' : 'false';}catch(e){return 'false';}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (!"true".equals(value)) {
                            finish();
                        }
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        cancelChatNotification();
        if (web != null) web.onResume();
        postJs("window.__btEvent && window.__btEvent({\"type\":\"resume\"});");
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        if (web != null) web.onPause();
    }

    @Override
    protected void onDestroy() {
        try {
            if (bt != null) bt.closeAll(false);
        } catch (Exception ignored) { }
        if (web != null) {
            web.loadUrl("about:blank");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
