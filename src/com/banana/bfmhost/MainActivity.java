package com.banana.bfmhost;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Collections;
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
    private LinearLayout qrRow;
    private ImageView qrView;
    private TextView qrTip;
    private String qrUrl;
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
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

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

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(getString(R.string.home_title), 19, TXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button lang = new Button(this);
        lang.setAllCaps(false);
        lang.setText(R.string.btn_lang);
        lang.setTextSize(12);
        lang.setTextColor(BLUE);
        lang.setBackground(round(0xFFE9EEF5, 9));
        lang.setPadding(dp(8), 0, dp(8), 0);
        lang.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickLang();
            }
        });
        head.addView(lang, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        col.addView(head);

        TextView sub = text(getString(R.string.home_sub), 12.5f, SUB);
        sub.setPadding(0, dp(4), 0, dp(16));
        col.addView(sub);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(round(CARD, 12));
        col.addView(card, lp(-1, -2));

        status = text(getString(R.string.state_off), 17, SUB);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(status);

        hint = text(getString(R.string.hint_start), 12.5f, SUB);
        hint.setPadding(0, dp(4), 0, dp(10));
        card.addView(hint);

        addrs = new LinearLayout(this);
        addrs.setOrientation(LinearLayout.VERTICAL);
        card.addView(addrs);

        qrRow = new LinearLayout(this);
        qrRow.setOrientation(LinearLayout.VERTICAL);
        qrRow.setGravity(Gravity.CENTER_HORIZONTAL);
        qrRow.setPadding(0, dp(10), 0, 0);
        qrRow.setVisibility(View.GONE);
        TextView qrTitle = text(getString(R.string.qr_title), 12, SUB);
        qrTitle.setGravity(Gravity.CENTER_HORIZONTAL);
        qrRow.addView(qrTitle);
        qrView = new ImageView(this);
        qrView.setAdjustViewBounds(true);
        qrView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(180), dp(180));
        qlp.topMargin = dp(6);
        qrRow.addView(qrView, qlp);
        qrTip = text(getString(R.string.qr_tip), 11.5f, SUB);
        qrTip.setGravity(Gravity.CENTER_HORIZONTAL);
        qrTip.setPadding(dp(6), dp(6), dp(6), 0);
        qrRow.addView(qrTip);
        card.addView(qrRow);

        rootsBox = new LinearLayout(this);
        rootsBox.setOrientation(LinearLayout.VERTICAL);
        rootsBox.setPadding(0, dp(8), 0, 0);
        card.addView(rootsBox);

        toggle = new Button(this);
        toggle.setAllCaps(false);
        toggle.setText(R.string.btn_start);
        toggle.setTextSize(15);
        toggle.setTextColor(Color.WHITE);
        toggle.setBackground(round(BLUE, 10));
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (HostService.running()) {
                    startService(new Intent(MainActivity.this, HostService.class)
                            .setAction(HostService.ACTION_STOP));
                    Toast.makeText(MainActivity.this, R.string.toast_stopped,
                            Toast.LENGTH_SHORT).show();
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
        grant.setText(R.string.btn_grant);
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
        open.setText(R.string.btn_open);
        open.setTextSize(14);
        open.setTextColor(TXT);
        open.setBackground(round(0xFFE9EEF5, 10));
        open.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!HostService.running()) {
                    Toast.makeText(MainActivity.this, R.string.toast_start_first,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("http://127.0.0.1:" + HostService.PORT + "/")));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, R.string.toast_no_browser,
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams olp = lp(-1, dp(42));
        olp.topMargin = dp(8);
        col.addView(open, olp);

        TextView tips = text(getString(R.string.tips), 12, SUB);
        tips.setPadding(0, dp(16), 0, dp(14));
        col.addView(tips);

        TextView logTitle = text(getString(R.string.log_title), 12, SUB);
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

    /** 语言：跟随系统 / 中文 / English。选了就立刻重建界面，并让网页端换语言。 */
    private void pickLang() {
        final String[] modes = {Lang.AUTO, Lang.ZH, Lang.EN};
        String[] labels = {
                getString(R.string.lang_auto),
                getString(R.string.lang_zh),
                getString(R.string.lang_en)};
        int cur = 0;
        String m = Lang.mode(this);
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(m)) {
                cur = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.lang_title)
                .setSingleChoiceItems(labels, cur, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        Lang.set(MainActivity.this, modes[which]);
                        applyLang();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void applyLang() {
        if (HostService.running()) {
            startService(new Intent(this, HostService.class).setAction(HostService.ACTION_STOP));
            Intent i = new Intent(this, HostService.class).setAction(HostService.ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(i);
            } else {
                startService(i);
            }
        }
        recreate();
    }

    private void refresh() {
        boolean on = HostService.running();
        String err = HostService.error;
        status.setText(on ? R.string.state_on
                : (err == null ? R.string.state_off : R.string.state_failed));
        status.setTextColor(on ? 0xFF1E8E4E : (err == null ? SUB : 0xFFC0392B));
        toggle.setText(on ? R.string.btn_stop : R.string.btn_start);
        toggle.setBackground(round(on ? 0xFFC0392B : BLUE, 10));
        hint.setText(on ? getString(R.string.hint_running)
                : (err == null ? getString(R.string.hint_off) : err));

        addrs.removeAllViews();
        List<Net.Ep> eps = on ? Net.eps() : Collections.<Net.Ep>emptyList();
        if (on) {
            if (eps.isEmpty()) {
                TextView t = text(getString(R.string.no_addr), 13, 0xFFC0392B);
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
                        Toast.makeText(MainActivity.this,
                                getString(R.string.toast_copied, url),
                                Toast.LENGTH_SHORT).show();
                    }
                });
                addrs.addView(t);
            }
        }
        updateQr(eps);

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

    /** 首页二维码：另一台设备扫一下就能打开，不用手输地址。地址没变就不重画。 */
    private void updateQr(List<Net.Ep> eps) {
        String url = HostService.running() && !eps.isEmpty()
                ? "http://" + eps.get(0).ip + ":" + HostService.PORT + "/" : null;
        if (url == null) {
            qrUrl = null;
            qrRow.setVisibility(View.GONE);
            return;
        }
        if (url.equals(qrUrl)) {
            qrRow.setVisibility(View.VISIBLE);
            return;
        }
        try {
            byte[] png = Qr.png(url, 8, 4);
            qrView.setImageBitmap(BitmapFactory.decodeByteArray(png, 0, png.length));
            final String u = url;
            qrView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copy(u);
                    Toast.makeText(MainActivity.this, getString(R.string.toast_copied, u),
                            Toast.LENGTH_SHORT).show();
                }
            });
            qrUrl = url;
            qrRow.setVisibility(View.VISIBLE);
        } catch (RuntimeException e) {
            qrUrl = null;
            qrRow.setVisibility(View.GONE);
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
                    Toast.makeText(this, R.string.no_settings_page, Toast.LENGTH_LONG).show();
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
