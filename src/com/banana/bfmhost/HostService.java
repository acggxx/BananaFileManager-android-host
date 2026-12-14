package com.banana.bfmhost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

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
            FileServer s = new FileServer(Roots.list(this), PORT, new FileServer.Log() {
                @Override
                public void line(String msg) {
                    note(msg);
                }
            });
            s.start();
            server = s;
            error = null;
            note("服务已启动，端口 " + PORT);
        } catch (Exception e) {
            error = e.toString();
            note("启动失败：" + e);
        }
    }

    private void stopServer() {
        FileServer s = server;
        if (s != null) {
            s.stop();
            note("服务已停止");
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
            NotificationChannel c = new NotificationChannel(CHANNEL, "文件服务",
                    NotificationManager.IMPORTANCE_LOW);
            c.setDescription("手机上的文件服务在运行时显示");
            nm.createNotificationChannel(c);
        }
    }

    private Notification notification() {
        List<String> ips = Net.ipv4();
        String ip = ips.isEmpty() ? "没有 Wi-Fi" : ips.get(0);
        String title = running() ? "文件服务已开启" : (error == null ? "正在启动…" : "启动失败");
        String text = running()
                ? "http://" + ip + ":" + PORT + "/  ·  " + Roots.list(this).size() + " 个根目录"
                : (error == null ? "正在准备端口" : error);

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
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", ps);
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
