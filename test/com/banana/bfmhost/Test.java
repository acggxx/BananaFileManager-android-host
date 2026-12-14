package com.banana.bfmhost;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 在桌面 JVM 上把服务器跑起来，不开手机也能验 HTTP 行为：
 *
 *   javac -encoding UTF-8 -d out src/com/banana/bfmhost/{Root,Page,FileServer}.java \
 *         test/com/banana/bfmhost/Test.java
 *   java -cp out com.banana.bfmhost.Test /tmp/bfm 8090 zh
 *
 * 页面模板从 android-host/assets 读，和 APK 里那份是同一个文件。
 */
public class Test {

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : ".");
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8090;
        String lang = args.length > 2 ? args[2] : "zh";
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法准备目录 " + dir);
        }
        File assets = locateAssets();
        Page.setTemplates(read(new File(assets, "page-zh.html")),
                read(new File(assets, "page-en.html")));
        Page.setLang(lang);

        List<Root> roots = new ArrayList<Root>();
        roots.add(new Root("t", "Test", dir));
        FileServer s = new FileServer(roots, port, new FileServer.Log() {
            @Override
            public void line(String m) {
                System.out.println("[srv] " + m);
            }
        });
        s.addrs(new FileServer.AddrSource() {
            @Override
            public List<String> get() {
                List<String> one = new ArrayList<String>();
                one.add("127.0.0.1");
                return one;
            }
        });
        s.start();
        System.out.println("ready http://127.0.0.1:" + s.port() + "/  根 "
                + dir.getAbsolutePath() + "  语言 " + Page.lang());
        while (true) {
            Thread.sleep(60000);
        }
    }

    /** 从当前目录往上找 android-host/assets。 */
    private static File locateAssets() {
        File d = new File(".").getAbsoluteFile();
        for (int i = 0; i < 6 && d != null; i++) {
            File a = new File(d, "android-host/assets");
            if (a.isDirectory()) {
                return a;
            }
            a = new File(d, "assets");
            if (a.isDirectory()) {
                return a;
            }
            d = d.getParentFile();
        }
        throw new IllegalStateException("找不到 assets/page-zh.html");
    }

    private static String read(File f) throws Exception {
        InputStream in = new FileInputStream(f);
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
}
