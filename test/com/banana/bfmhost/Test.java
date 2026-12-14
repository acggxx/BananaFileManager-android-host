package com.banana.bfmhost;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 在桌面 JVM 上把服务器跑起来，不开手机也能验 HTTP 行为：
 *
 *   javac -encoding UTF-8 -d out src/com/banana/bfmhost/{Root,Page,FileServer}.java \
 *         test/com/banana/bfmhost/Test.java
 *   java -cp out com.banana.bfmhost.Test /tmp/bfm 8090
 *
 * 然后 curl 打 /、/dl、/zip、/up、/mkdir、/rename、/del。
 */
public class Test {

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : ".");
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 8090;
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法准备目录 " + dir);
        }
        List<Root> roots = new ArrayList<Root>();
        roots.add(new Root("t", "测试", dir));
        FileServer s = new FileServer(roots, port, new FileServer.Log() {
            @Override
            public void line(String m) {
                System.out.println("[srv] " + m);
            }
        });
        s.start();
        System.out.println("ready http://127.0.0.1:" + s.port() + "/  根 " + dir.getAbsolutePath());
        while (true) {
            Thread.sleep(60000);
        }
    }
}
