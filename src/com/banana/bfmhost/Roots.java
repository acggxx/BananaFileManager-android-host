package com.banana.bfmhost;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 这个 App 能对外暴露的几个根。
 *
 * 内部存储是绝大多数人想看的那个（/storage/emulated/0）；插了 SD 卡就多一个。
 * App 自己的外部目录不上列表（它只是 App 的沙箱，对用户没有意义），
 * 只在完全没有可读的根时兜底，免得服务起来一张卡都没有。
 */
final class Roots {

    private Roots() {
    }

    static List<Root> list(Context ctx) {
        List<Root> out = new ArrayList<Root>();
        File internal = Environment.getExternalStorageDirectory();
        if (internal != null) {
            out.add(new Root("internal", ctx.getString(R.string.root_internal), internal));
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
                out.add(new Root("sd_" + n.replace('-', '_'),
                        ctx.getString(R.string.root_sd, n), f));
            }
        }
        File app = ctx.getExternalFilesDir(null);
        if (app != null && out.isEmpty()) {
            out.add(new Root("app", ctx.getString(R.string.root_app), app));
        }
        return out;
    }

    /** 没有可读的根时的兜底（同样会出现在列表里，因为它是唯一一个）。 */
    static Root fallback(Context ctx) {
        File app = ctx.getExternalFilesDir(null);
        return app == null ? null : new Root("app", ctx.getString(R.string.root_app), app);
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
