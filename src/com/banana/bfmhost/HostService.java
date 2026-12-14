package com.banana.bfmhost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

/** 前台服务：把服务器挂在通知栏上，锁屏、切后台都不断。 */
public class HostService extends Service {

    static final String ACTION_START = "com.banana.bfmhost.START";
    static final String ACTION_STOP = "com.banana.bfmhost.STOP";
    static final int PORT = 8080;
    private static final int NOTIF = 41;
    private static final String CHANNEL = "bfm-host";

    static volatile FileServer server;
    static volatile String error;
    static final List<String> lines =
            Collections.synchronizedList(new LinkedList<String>());

    static boolean running() {
        FileServer s = server;
        return s != null && s.running();
    }

    static void note(String s) {
        Log.i("BFMHost", s);
        lines.add(0, s);
        while (lines.size() > 40) {
            lines.remove(lines.size() - 1);
        }
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null || intent.getAction() == null
                ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopServer();
            stopSelf();
            return START_NOT_STICKY;
        }
        ensureChannel();
        startForeground(NOTIF, notification());
        startServer();
        if (server != null) {
            startForeground(NOTIF, notification());
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopServer();
        super.onDestroy();
    }

    private void startServer() {
        if (running()) {
            return;
        }
        try {
            loadPages();
            Page.setLang(Lang.current(this));
            List<Root> roots = Roots.list(this);
            if (roots.isEmpty()) {
                Root fb = Roots.fallback(this);
                if (fb != null) {
                    roots.add(fb);
                }
            }
            FileServer s = new FileServer(roots, PORT, new FileServer.Log() {
                @Override
                public void line(String msg) {
                    note(msg);
                }
            });
            s.addrs(new FileServer.AddrSource() {
                @Override
                public List<String> get() {
                    return Net.ipv4();
                }
            });
            s.awake(new FileServer.AwakeHost() {
                @Override
                public boolean set(boolean on) {
                    boolean ok = Awake.set(HostService.this, on);
                    if (on && ok) {
                        note(Page.m("主机端防休眠已开：CPU 不睡、WiFi 不掉",
                                "host awake: CPU and Wi-Fi stay up"));
                    } else if (on) {
                        note(Page.m("主机端防休眠开不了（缺权限？）", "host awake failed (missing permission?)"));
                    }
                    return ok;
                }

                @Override
                public boolean enabled() {
                    return Awake.enabled();
                }
            });
            s.start();
            server = s;
            error = null;
            note(Page.m("服务已启动，端口 ", "server started on port ") + PORT);
        } catch (Exception e) {
            error = e.toString();
            note(Page.m("启动失败：", "failed to start: ") + e);
        }
    }

    /** 两套页面模板都在 APK 里，先生成页面时才用哪一套。 */
    private void loadPages() {
        if (Page.ready()) {
            return;
        }
        try {
            Page.setTemplates(readAsset("page-zh.html"), readAsset("page-en.html"));
        } catch (IOException e) {
            note(Page.m("页面模板读取失败：", "failed to read the page templates: ") + e);
        }
    }

    private String readAsset(String name) throws IOException {
        InputStream in = getAssets().open(name);
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream(72 * 1024);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
            }
            return new String(b.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private void stopServer() {
        Awake.release();
        FileServer s = server;
        if (s != null) {
            s.stop();
            note(Page.m("服务已停止", "server stopped"));
        }
        server = null;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel c = new NotificationChannel(CHANNEL,
                    getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_LOW);
            c.setDescription(getString(R.string.notif_channel_desc));
            nm.createNotificationChannel(c);
        }
    }

    private Notification notification() {
        List<String> ips = Net.ipv4();
        String ip = ips.isEmpty() ? getString(R.string.no_wifi) : ips.get(0);
        String title = running() ? getString(R.string.notif_title_on)
                : (error == null ? getString(R.string.notif_title_starting)
                : getString(R.string.notif_title_failed));
        String text = running()
                ? getString(R.string.notif_text_on, ip, PORT, Roots.list(this).size())
                : (error == null ? getString(R.string.notif_preparing) : error);

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open, flags());
        Intent stop = new Intent(this, HostService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 2, stop, flags());

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setOngoing(true)
                .setContentIntent(pi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                        getString(R.string.notif_stop), ps);
        return b.build();
    }

    private static int flags() {
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            f |= PendingIntent.FLAG_IMMUTABLE;
        }
        return f;
    }
}
