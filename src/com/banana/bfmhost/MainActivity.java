package com.banana.bfmhost;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** 主机端界面：开关、地址、根目录状态、几行日志。 */
public class MainActivity extends Activity {

    private static final int REQ_LEGACY = 1001;
    private static final int REQ_NOTIF = 1002;

    private static final int BG = 0xFFF5F6F8;
    private static final int CARD = 0xFFFFFFFF;
    private static final int TXT = 0xFF1A2B3C;
    private static final int SUB = 0xFF5A6A7A;
    private static final int BLUE = 0xFF2F6FCE;
    private static final int DARK = 0xFF1B1F24;

    private TextView status;
    private TextView hint;
    private LinearLayout addrs;
    private LinearLayout rootsBox;
    private LinearLayout logs;
    private Button toggle;
    private Button grant;
    private final Handler handler = new Handler();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(18), dp(18), dp(28));
        scroll.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text("🍌 香蕉文件管理 · 主机", 19, TXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);

        TextView sub = text("手机当服务器，同一个 Wi-Fi 里用任何浏览器打开就能传文件", 12.5f, SUB);
        sub.setPadding(0, dp(4), 0, dp(16));
        col.addView(sub);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(round(CARD, 12));
        col.addView(card, lp(-1, -2));

        status = text("未开启", 17, SUB);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(status);

        hint = text("点下面的按钮启动，然后把这个地址发到电脑或平板上", 12.5f, SUB);
        hint.setPadding(0, dp(4), 0, dp(10));
        card.addView(hint);

        addrs = new LinearLayout(this);
        addrs.setOrientation(LinearLayout.VERTICAL);
        card.addView(addrs);

        rootsBox = new LinearLayout(this);
        rootsBox.setOrientation(LinearLayout.VERTICAL);
        rootsBox.setPadding(0, dp(8), 0, 0);
        card.addView(rootsBox);

        toggle = new Button(this);
        toggle.setAllCaps(false);
        toggle.setText("启动服务");
        toggle.setTextSize(15);
        toggle.setTextColor(Color.WHITE);
        toggle.setBackground(round(BLUE, 10));
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (HostService.running()) {
                    startService(new Intent(MainActivity.this, HostService.class)
                            .setAction(HostService.ACTION_STOP));
                    Toast.makeText(MainActivity.this, "已停止", Toast.LENGTH_SHORT).show();
                } else {
                    Intent i = new Intent(MainActivity.this, HostService.class)
                            .setAction(HostService.ACTION_START);
                    if (Build.VERSION.SDK_INT >= 26) {
                        startForegroundService(i);
                    } else {
                        startService(i);
                    }
                }
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 400);
            }
        });
        LinearLayout.LayoutParams tlp = lp(-1, dp(46));
        tlp.topMargin = dp(14);
        col.addView(toggle, tlp);

        grant = new Button(this);
        grant.setAllCaps(false);
        grant.setText("授权访问全部文件");
        grant.setTextSize(14);
        grant.setTextColor(TXT);
        grant.setBackground(round(0xFFE9EEF5, 10));
        grant.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askPermission();
            }
        });
        LinearLayout.LayoutParams glp = lp(-1, dp(42));
        glp.topMargin = dp(8);
        col.addView(grant, glp);

        Button open = new Button(this);
        open.setAllCaps(false);
        open.setText("在这台手机上打开");
        open.setTextSize(14);
        open.setTextColor(TXT);
        open.setBackground(round(0xFFE9EEF5, 10));
        open.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!HostService.running()) {
                    Toast.makeText(MainActivity.this, "先启动服务", Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("http://127.0.0.1:" + HostService.PORT + "/")));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "没有浏览器能打开", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams olp = lp(-1, dp(42));
        olp.topMargin = dp(8);
        col.addView(open, olp);

        TextView tips = text(
                "没有密码，同一个 Wi-Fi 里的人都能打开——别把手机放到公网上。\n"
                        + "上传、下载、ZIP 打包、改名、删除、新建文件夹都在网页里；"
                        + "手机上这个界面只负责开关。",
                12, SUB);
        tips.setPadding(0, dp(16), 0, dp(14));
        col.addView(tips);

        TextView logTitle = text("最近日志", 12, SUB);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(logTitle);

        logs = new LinearLayout(this);
        logs.setOrientation(LinearLayout.VERTICAL);
        logs.setPadding(0, dp(6), 0, 0);
        col.addView(logs);

        setContentView(scroll);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        handler.postDelayed(tick, 1200);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private void refresh() {
        boolean on = HostService.running();
        String err = HostService.error;
        status.setText(on ? "● 已开启" : (err == null ? "○ 未开启" : "○ 启动失败"));
        status.setTextColor(on ? 0xFF1E8E4E : (err == null ? SUB : 0xFFC0392B));
        toggle.setText(on ? "停止服务" : "启动服务");
        toggle.setBackground(round(on ? 0xFFC0392B : BLUE, 10));
        hint.setText(on
                ? "同一个 Wi-Fi 下，在电脑浏览器里打开下面的地址"
                : (err == null ? "点按钮启动，然后把地址发到电脑或平板上" : err));

        addrs.removeAllViews();
        if (on) {
            List<Net.Ep> eps = Net.eps();
            if (eps.isEmpty()) {
                TextView t = text("没有可用的局域网地址（连上 Wi-Fi 再试）", 13, 0xFFC0392B);
                addrs.addView(t);
            }
            for (Net.Ep ep : eps) {
                final String url = "http://" + ep.ip + ":" + HostService.PORT + "/";
                TextView t = text(url, 15, BLUE);
                t.setTypeface(Typeface.MONOSPACE);
                t.setPadding(0, dp(3), 0, dp(3));
                t.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        copy(url);
                        Toast.makeText(MainActivity.this, "已复制 " + url, Toast.LENGTH_SHORT).show();
                    }
                });
                addrs.addView(t);
            }
        }

        rootsBox.removeAllViews();
        List<Root> rs = Roots.list(this);
        for (Root r : rs) {
            boolean readable = r.dir.isDirectory() && r.dir.listFiles() != null;
            TextView t = text((readable ? "📁 " : "🔒 ") + r.label + "  ·  " + r.dir.getAbsolutePath(),
                    12, readable ? SUB : 0xFFC0392B);
            t.setPadding(0, dp(2), 0, dp(2));
            rootsBox.addView(t);
        }

        grant.setVisibility(needGrant() ? View.VISIBLE : View.GONE);

        logs.removeAllViews();
        List<String> ls;
        synchronized (HostService.lines) {
            ls = HostService.lines.subList(0, Math.min(6, HostService.lines.size()));
            for (String s : ls) {
                logs.addView(text(s, 11, SUB));
            }
        }
    }

    private boolean needGrant() {
        if (Build.VERSION.SDK_INT >= 30) {
            return !Environment.isExternalStorageManager();
        }
        if (Build.VERSION.SDK_INT >= 23) {
            return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED;
        }
        return false;
    }

    private void askPermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception e2) {
                    Toast.makeText(this, "这个系统没有那个设置页", Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_LEGACY);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        refresh();
    }

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("url", s));
        }
    }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTextIsSelectable(true);
        return t;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? ViewGroup.LayoutParams.MATCH_PARENT : w,
                h < 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : h);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
