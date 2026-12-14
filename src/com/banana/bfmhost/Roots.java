package com.banana.bfmhost;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 这个 App 能对外暴露的几个根。
 *
 * 内部存储是绝大多数人想看的那个（/storage/emulated/0）；插了 SD 卡就多一个；
 * App 自己的外部目录不需要任何权限，留作没有授权时也能演示/临时传东西的地方。
 */
final class Roots {

    private Roots() {
    }

    static List<Root> list(Context ctx) {
        List<Root> out = new ArrayList<Root>();
        File internal = Environment.getExternalStorageDirectory();
        if (internal != null) {
            out.add(new Root("internal", "内部存储", internal));
        }
        File storage = new File("/storage");
        String self = internal == null ? "" : internal.getAbsolutePath();
        File[] kids = storage.listFiles();
        if (kids != null) {
            for (File f : kids) {
                String n = f.getName();
                if ("emulated".equals(n) || "self".equals(n)) {
                    continue;
                }
                if (f.getAbsolutePath().equals(self) || !f.isDirectory()) {
                    continue;
                }
                out.add(new Root("sd_" + n.replace('-', '_'), "SD 卡 " + n, f));
            }
        }
        File app = ctx.getExternalFilesDir(null);
        if (app != null) {
            out.add(new Root("app", "App 目录", app));
        }
        return out;
    }

    static Root find(Context ctx, String key) {
        for (Root r : list(ctx)) {
            if (r.key.equals(key)) {
                return r;
            }
        }
        return null;
    }
}
