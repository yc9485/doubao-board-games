package com.doubao.boardgames;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Set;
import java.util.UUID;

/**
 * 经典蓝牙（RFCOMM）联机通道。
 * 协议：UTF-8 文本行，每行一个 JSON 对象；规则引擎在网页层，这里只负责搬运字节。
 */
public class BtLink {

    public interface Sink {
        void emit(String json);
    }

    private static final String TAG = "BtLink";
    private static final String SDP_NAME = "DoubaoBoardGames";
    /** 服务 UUID，两端口令一致才能连上 */
    private static final UUID APP_UUID = UUID.fromString("7b6d2f4a-9c1e-4a3b-8f52-1d6c0e5a9b73");

    private final Context appCtx;
    private final Sink sink;
    private final BluetoothAdapter adapter;
    private final int sdk;

    private BluetoothServerSocket serverSocket;
    private BluetoothSocket socket;
    private OutputStream out;
    private volatile boolean closing = false;

    public BtLink(Context ctx, Sink sink) {
        this.appCtx = ctx.getApplicationContext();
        this.sink = sink;
        this.sdk = Build.VERSION.SDK_INT;

        BluetoothAdapter a = null;
        try {
            BluetoothManager bm = (BluetoothManager) appCtx.getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm != null) a = bm.getAdapter();
            if (a == null) a = BluetoothAdapter.getDefaultAdapter();
        } catch (Exception e) {
            Log.w(TAG, "adapter unavailable", e);
        }
        this.adapter = a;
    }

    private boolean hasPermission() {
        if (sdk < 31) return true; // 12 之前蓝牙权限是安装即授予的普通权限
        try {
            return appCtx.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** 给网页层做「蓝牙体检」用的状态快照 */
    public String info() {
        JSONObject o = new JSONObject();
        try {
            o.put("supported", adapter != null);
            boolean perm = hasPermission();
            o.put("permission", perm);

            boolean enabled = false;
            String name = "";
            if (adapter != null && perm) {
                try { enabled = adapter.isEnabled(); } catch (Exception e) { }
                try { name = adapter.getName(); } catch (Exception e) { }
            }
            o.put("enabled", enabled);
            o.put("name", name == null ? "" : name);
            o.put("sdk", sdk);

            JSONArray arr = new JSONArray();
            if (adapter != null && perm && enabled) {
                try {
                    Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                    if (bonded != null) {
                        for (BluetoothDevice d : bonded) {
                            try {
                                JSONObject dj = new JSONObject();
                                String dn = d.getName();
                                dj.put("name", dn == null ? "" : dn);
                                dj.put("address", d.getAddress());
                                arr.put(dj);
                            } catch (Exception ignored) { }
                        }
                    }
                } catch (Exception ignored) { }
            }
            o.put("paired", arr);
        } catch (Exception e) {
            Log.w(TAG, "info failed", e);
        }
        return o.toString();
    }

    /** 建房：监听并阻塞等待一台设备连进来 */
    public void host() {
        closeAll(false);
        closing = false;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (adapter == null) { error("本机没有可用的蓝牙模块"); return; }
                    if (!hasPermission()) { error("缺少「附近的设备」权限"); return; }
                    if (!adapter.isEnabled()) { error("系统蓝牙未开启"); return; }

                    serverSocket = adapter.listenUsingRfcommWithServiceRecord(SDP_NAME, APP_UUID);
                    emitState("waiting");
                    log("服务端已监听，等待对方接入");

                    BluetoothSocket s = serverSocket.accept();
                    if (closing) { try { s.close(); } catch (Exception ignored) { } return; }
                    try { serverSocket.close(); } catch (Exception ignored) { }
                    serverSocket = null;
                    attach(s);
                } catch (Exception e) {
                    if (!closing) error("等待连接失败：" + e.getMessage());
                }
            }
        }, "bt-accept");
        t.setDaemon(true);
        t.start();
    }

    /** 加入：连到已配对的某台设备 */
    public void join(final String address) {
        closeAll(false);
        closing = false;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                BluetoothSocket s = null;
                try {
                    if (adapter == null) { error("本机没有可用的蓝牙模块"); return; }
                    if (!hasPermission()) { error("缺少「附近的设备」权限"); return; }
                    if (!adapter.isEnabled()) { error("系统蓝牙未开启"); return; }

                    BluetoothDevice dev = adapter.getRemoteDevice(address);
                    emitState("connecting");
                    log("正在连接 " + safeName(dev));

                    s = dev.createRfcommSocketToServiceRecord(APP_UUID);
                    socket = s;
                    s.connect();
                    attach(s);
                } catch (Exception e) {
                    try { if (s != null) s.close(); } catch (Exception ignored) { }
                    socket = null;
                    if (!closing) error("连接失败：" + e.getMessage());
                }
            }
        }, "bt-connect");
        t.setDaemon(true);
        t.start();
    }

    private void attach(BluetoothSocket s) {
        try {
            socket = s;
            out = s.getOutputStream();
            final BufferedReader reader =
                    new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            emitConnected(safeName(s.getRemoteDevice()));
            log("数据通道已建立");
            Thread rt = new Thread(new Runnable() {
                @Override
                public void run() {
                    readLoop(reader);
                }
            }, "bt-read");
            rt.setDaemon(true);
            rt.start();
        } catch (Exception e) {
            error("打开数据通道失败：" + e.getMessage());
        }
    }

    private void readLoop(BufferedReader reader) {
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() > 0) emitMessage(line);
            }
        } catch (Exception e) {
            if (!closing) error("连接中断：" + e.getMessage());
        }
        if (!closing) closeAll(true);
    }

    /** 发一行 JSON（自动补换行） */
    public void send(String json) {
        OutputStream o = out;
        if (o == null) return;
        try {
            synchronized (this) {
                o.write((json + "\n").getBytes("UTF-8"));
                o.flush();
            }
        } catch (Exception e) {
            error("发送失败：" + e.getMessage());
        }
    }

    public synchronized void closeAll(boolean notify) {
        closing = true;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) { }
        serverSocket = null;
        try { if (socket != null) socket.close(); } catch (Exception ignored) { }
        socket = null;
        out = null;
        if (notify) emitState("closed");
    }

    private String safeName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return n == null ? d.getAddress() : n;
        } catch (Exception e) {
            return "对方设备";
        }
    }

    /* ---------------- 事件回传 ---------------- */

    private void emit(JSONObject o) {
        try { sink.emit(o.toString()); } catch (Exception e) { Log.w(TAG, "emit failed", e); }
    }

    private void emitState(String st) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "state");
            o.put("state", st);
            emit(o);
        } catch (Exception ignored) { }
    }

    private void emitConnected(String name) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "connected");
            o.put("name", name == null ? "" : name);
            emit(o);
        } catch (Exception ignored) { }
    }

    private void emitMessage(String data) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "message");
            o.put("data", data);
            emit(o);
        } catch (Exception ignored) { }
    }

    private void error(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "error");
            o.put("message", msg == null ? "未知错误" : msg);
            emit(o);
        } catch (Exception ignored) { }
    }

    public void log(String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "log");
            o.put("text", text);
            emit(o);
        } catch (Exception ignored) { }
    }
}
