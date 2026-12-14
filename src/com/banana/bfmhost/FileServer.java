package com.banana.bfmhost;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 手机上的 HTTP 文件服务器：一个 accept 线程 + 一个线程池处理连接。
 *
 * 路由与主线 Python 版一一对应，因为网页端用的是同一份页面：
 *   GET  / /dl /ls /search /mk /rn /del /cp /mv /upart /updrop /zip /awake /qr.png
 *   POST /dlzip /upstart /upchunk（以及老的 /mkdir /rename /del）
 *   PUT  /up（整包直传，老客户端用）
 * 只在局域网里用，不依赖任何第三方库。
 */
final class FileServer {

    interface Log {
        void line(String s);
    }

    /** 分享地址的来源（桌面测试时给个固定的就行）。 */
    interface AddrSource {
        List<String> get();
    }

    /**
     * 网页上的「☕ 防休眠」落到主机端（安卓那边是真 WakeLock；桌面测试没有）。
     * 返回 false 表示这台机器给不了这个能力，页面会如实提示。
     */
    interface AwakeHost {
        boolean set(boolean on);

        boolean enabled();
    }

    static final long MAX_UPLOAD = 4L * 1024 * 1024 * 1024;
    static final long CHUNK_MAX = 16L * 1024 * 1024;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final List<Root> roots;
    private final Log log;
    private ServerSocket server;
    private Thread accept;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private volatile int port;
    private volatile AddrSource addrs;
    private volatile AwakeHost awake;

    FileServer(List<Root> roots, int port, Log log) {
        this.roots = roots;
        this.port = port;
        this.log = log;
    }

    void addrs(AddrSource a) {
        this.addrs = a;
    }

    void awake(AwakeHost a) {
        this.awake = a;
    }

    int port() {
        return port;
    }

    boolean running() {
        return server != null && !server.isClosed();
    }

    void start() throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(port), 50);
        server = s;
        accept = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "bfm-accept");
        accept.setDaemon(true);
        accept.start();
    }

    void stop() {
        try {
            if (server != null) {
                server.close();
            }
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running()) {
            Socket sock;
            try {
                sock = server.accept();
            } catch (IOException e) {
                break;
            }
            final Socket s = sock;
            pool.submit(new Runnable() {
                @Override
                public void run() {
                    handle(s);
                }
            });
        }
    }

    // ---------- 请求 ----------

    private static final class Req {
        String method = "";
        String path = "/";
        String query = "";
        final Map<String, String> headers = new HashMap<String, String>();
        InputStream in;

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.US));
        }

        long length() {
            String v = header("content-length");
            if (v == null) {
                return -1;
            }
            try {
                return Long.parseLong(v.trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        boolean chunked() {
            String v = header("transfer-encoding");
            return v != null && v.toLowerCase(Locale.US).contains("chunked");
        }

        Map<String, String> params() {
            Map<String, String> m = new HashMap<String, String>();
            parseInto(query, m);
            return m;
        }

        /** 同名参数出现多次时保留全部（/dlzip 的 p 就是一串）。 */
        List<String> multi(String key) {
            List<String> out = new ArrayList<String>();
            if (query == null || query.length() == 0) {
                return out;
            }
            for (String kv : query.split("&")) {
                int i = kv.indexOf('=');
                String k = i < 0 ? kv : kv.substring(0, i);
                String v = i < 0 ? "" : kv.substring(i + 1);
                try {
                    if (URLDecoder.decode(k, "UTF-8").equals(key)) {
                        out.add(URLDecoder.decode(v, "UTF-8"));
                    }
                } catch (UnsupportedEncodingException ignored) {
                }
            }
            return out;
        }

        void parseInto(String s, Map<String, String> m) {
            if (s == null || s.length() == 0) {
                return;
            }
            for (String kv : s.split("&")) {
                int i = kv.indexOf('=');
                String k = i < 0 ? kv : kv.substring(0, i);
                String v = i < 0 ? "" : kv.substring(i + 1);
                try {
                    // 路径里的 "+" 是真加号，不能当空格
                    m.put(URLDecoder.decode(k, "UTF-8"), decodePath(v));
                } catch (UnsupportedEncodingException ignored) {
                }
            }
        }

        /** 表单/查询串解码：先把 + 当空格（表单语义），路径字段最后由 resolve 再解一次。 */
        static String decodePath(String v) {
            try {
                return URLDecoder.decode(v, "UTF-8");
            } catch (UnsupportedEncodingException e) {
                return v;
            }
        }

        static Req read(InputStream in) throws IOException {
            Req r = new Req();
            r.in = in;
            String line = readLine(in);
            if (line == null || line.length() == 0) {
                return null;
            }
            String[] first = line.split(" ");
            if (first.length < 2) {
                return null;
            }
            r.method = first[0];
            String target = first[1];
            int q = target.indexOf('?');
            r.path = q < 0 ? target : target.substring(0, q);
            r.query = q < 0 ? "" : target.substring(q + 1);
            while ((line = readLine(in)) != null && line.length() > 0) {
                int i = line.indexOf(':');
                if (i > 0) {
                    r.headers.put(line.substring(0, i).trim().toLowerCase(Locale.US),
                            line.substring(i + 1).trim());
                }
            }
            return r;
        }

        InputStream body() {
            if (chunked()) {
                return new ChunkedInput(in);
            }
            long n = length();
            return n < 0 ? in : new LimitedInput(in, n);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder(80);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                int n = b.length();
                if (n > 0 && b.charAt(n - 1) == '\r') {
                    b.setLength(n - 1);
                }
                return b.toString();
            }
            b.append((char) c);
        }
        return b.length() == 0 ? null : b.toString();
    }

    private static final class LimitedInput extends InputStream {
        private final InputStream in;
        private long left;

        LimitedInput(InputStream in, long left) {
            this.in = in;
            this.left = left;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) {
                return -1;
            }
            int c = in.read();
            if (c >= 0) {
                left--;
            }
            return c;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) {
                left -= n;
            }
            return n;
        }
    }

    private static final class ChunkedInput extends InputStream {
        private final InputStream in;
        private long left;
        private boolean done;

        ChunkedInput(InputStream in) {
            this.in = in;
        }

        private void nextChunk() throws IOException {
            if (done) {
                return;
            }
            String line = readLine(in);
            if (line == null) {
                done = true;
                return;
            }
            int semi = line.indexOf(';');
            if (semi >= 0) {
                line = line.substring(0, semi);
            }
            line = line.trim();
            if (line.length() == 0) {
                left = 0;
                return;
            }
            try {
                left = Long.parseLong(line, 16);
            } catch (NumberFormatException e) {
                left = 0;
                done = true;
                return;
            }
            if (left == 0) {
                readLine(in);
                done = true;
            }
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left == 0 && !done) {
                nextChunk();
            }
            if (left == 0) {
                return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) {
                left -= n;
                if (left == 0) {
                    readLine(in);
                }
            }
            return n;
        }
    }

    // ---------- 响应 ----------

    private static void head(OutputStream out, int code, String type, long len,
                             Map<String, String> extra) throws IOException {
        StringBuilder b = new StringBuilder(160);
        b.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        b.append("Server: BananaFileManager-Host/2.1.1\r\n");
        b.append("Connection: close\r\n");
        b.append("Cache-Control: no-store\r\n");
        if (type != null) {
            b.append("Content-Type: ").append(type).append("\r\n");
        }
        if (len >= 0) {
            b.append("Content-Length: ").append(len).append("\r\n");
        }
        if (extra != null) {
            for (Map.Entry<String, String> e : extra.entrySet()) {
                b.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        b.append("\r\n");
        out.write(b.toString().getBytes(Charset.forName("ISO-8859-1")));
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 206: return "Partial Content";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 413: return "Payload Too Large";
            case 500: return "Internal Server Error";
            default: return "OK";
        }
    }

    private void text(OutputStream out, int code, String body) throws IOException {
        byte[] data = body.getBytes(UTF8);
        head(out, code, "text/plain; charset=utf-8", data.length, null);
        out.write(data);
    }

    private static void html(OutputStream out, String body) throws IOException {
        byte[] data = body.getBytes(UTF8);
        head(out, 200, "text/html; charset=utf-8", data.length, null);
        out.write(data);
    }

    private void json(OutputStream out, int code, String body) throws IOException {
        byte[] data = body.getBytes(UTF8);
        head(out, code, "application/json; charset=utf-8", data.length, null);
        out.write(data);
    }

    private void ok(OutputStream out) throws IOException {
        json(out, 200, "{\"ok\":true}");
    }

    private void fail(OutputStream out, int code, String msg) throws IOException {
        json(out, code, "{\"ok\":false,\"error\":" + Page.jsonString(msg) + "}");
    }

    // ---------- 路由 ----------

    private void handle(Socket sock) {
        try {
            sock.setSoTimeout(120000);
            InputStream in = new BufferedInputStream(sock.getInputStream(), 8192);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), 64 * 1024);
            Req r = Req.read(in);
            if (r != null) {
                route(r, out);
                out.flush();
            }
        } catch (Exception e) {
            log.line(Page.m("请求出错: ", "request failed: ") + e);
        } finally {
            try {
                sock.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void route(Req r, OutputStream out) throws IOException {
        try {
            String path = r.path;
            if ("GET".equals(r.method) || "HEAD".equals(r.method)) {
                if (path.equals("/") || path.equals("/index.html")) {
                    index(r, out);
                    return;
                }
                if (path.equals("/dl")) {
                    download(r, out);
                    return;
                }
                if (path.equals("/zip")) {
                    zipDir(r, out);
                    return;
                }
                if (path.equals("/ls")) {
                    ls(r, out);
                    return;
                }
                if (path.equals("/search")) {
                    search(r, out);
                    return;
                }
                if (path.equals("/mk")) {
                    mk(r, out);
                    return;
                }
                if (path.equals("/rn")) {
                    rn(r, out);
                    return;
                }
                if (path.equals("/del")) {
                    del(r, out);
                    return;
                }
                if (path.equals("/cp") || path.equals("/mv")) {
                    copyMove(r, out);
                    return;
                }
                if (path.equals("/upart")) {
                    upart(r, out);
                    return;
                }
                if (path.equals("/updrop")) {
                    updrop(r, out);
                    return;
                }
                if (path.equals("/awake")) {
                    awake(r, out);
                    return;
                }
                if (path.equals("/qr.png")) {
                    qrPng(r, out);
                    return;
                }
                if (path.equals("/favicon.ico")) {
                    head(out, 204, null, 0, null);
                    return;
                }
            } else if ("POST".equals(r.method)) {
                if (path.equals("/dlzip")) {
                    dlzip(r, out);
                    return;
                }
                if (path.equals("/upstart")) {
                    upstart(r, out);
                    return;
                }
                if (path.equals("/upchunk")) {
                    upchunk(r, out);
                    return;
                }
                if (path.equals("/mkdir") || path.equals("/rename") || path.equals("/del")) {
                    form(r, out);
                    return;
                }
            } else if ("PUT".equals(r.method) && path.equals("/up")) {
                upload(r, out);
                return;
            }
            text(out, 404, Page.m("没有这个地址：", "no such path: ") + path);
        } catch (BadPath e) {
            text(out, e.code, e.getMessage());
        } catch (IOException e) {
            log.line(Page.m("IO 出错: ", "I/O error: ") + e);
        }
    }

    private static final class BadPath extends Exception {
        final int code;

        BadPath(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    private Root rootOf(Req r) throws BadPath {
        return rootOfKey(r.params().get("root"));
    }

    private Root rootOfKey(String key) throws BadPath {
        if (key != null) {
            for (Root x : roots) {
                if (x.key.equals(key)) {
                    return x;
                }
            }
            throw new BadPath(404, Page.m("没有这个根目录：", "no such root: ") + key);
        }
        if (roots.isEmpty()) {
            throw new BadPath(404, Page.m("没有可用的根目录", "no usable roots"));
        }
        return roots.get(0);
    }

    /**
     * 相对路径 -> 文件。和 Python 的 real_path 一样会再解一次百分号编码：
     * 页面里的 data-p 存的是编码过的路径，到服务端正好解回原文。
     */
    private static File resolve(Root root, String rel) throws BadPath {
        try {
            File base = root.dir;
            String r = Page.unquote(rel == null ? "" : rel).replace('\\', '/');
            while (r.startsWith("/")) {
                r = r.substring(1);
            }
            File f = new File(base, r);
            String canon = f.getCanonicalPath();
            String b = base.getCanonicalPath();
            if (!canon.equals(b) && !canon.startsWith(b + File.separator)) {
                throw new BadPath(403, Page.m("路径越界", "path escapes the root"));
            }
            return f;
        } catch (IOException e) {
            throw new BadPath(400, Page.m("路径不合法", "bad path"));
        }
    }

    private static String normRel(String rel) {
        String r = rel == null ? "" : rel;
        while (r.startsWith("/")) {
            r = r.substring(1);
        }
        while (r.endsWith("/")) {
            r = r.substring(0, r.length() - 1);
        }
        return r;
    }

    // ---------- 目录页 ----------

    private void index(Req r, OutputStream out) throws IOException, BadPath {
        if (!Page.ready()) {
            throw new BadPath(500, Page.m("页面模板没有加载（assets/page.html）", "page template not loaded (assets/page-*.html)"));
        }
        Root root = rootOf(r);
        String rel = normRel(r.params().get("p"));
        File dir = resolve(root, rel);
        if (!dir.isDirectory()) {
            throw new BadPath(404, Page.m("没有这个文件夹：", "no such folder: ") + rel);
        }
        List<Page.Entry> entries = new ArrayList<Page.Entry>();
        String msg = "";
        File[] list = dir.listFiles();
        if (list == null) {
            msg = Page.unreadable();
        } else {
            for (File f : list) {
                if (f.getName().endsWith(".part")) {
                    continue;
                }
                boolean isDir = f.isDirectory();
                entries.add(new Page.Entry(f.getName(), isDir,
                        isDir ? 0 : f.length(), f.lastModified()));
            }
            Collections.sort(entries, new Comparator<Page.Entry>() {
                @Override
                public int compare(Page.Entry a, Page.Entry b) {
                    if (a.dir != b.dir) {
                        return a.dir ? -1 : 1;
                    }
                    return a.name.toLowerCase(Locale.US).compareTo(b.name.toLowerCase(Locale.US));
                }
            });
        }
        List<String> ips = addrs == null ? new ArrayList<String>() : addrs.get();
        html(out, Page.index(root.key, roots, rel, entries, msg,
                Page.human(MAX_UPLOAD), ips));
    }

    // ---------- 列表快照（上传前判重名） ----------

    private void ls(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        File dir = resolve(root, normRel(r.params().get("p")));
        if (!dir.isDirectory()) {
            fail(out, 404, Page.m("目录不存在", "folder not found"));
            return;
        }
        String[] names = dir.list();
        StringBuilder b = new StringBuilder("{\"ok\":true,\"names\":[");
        if (names != null) {
            for (int i = 0; i < names.length; i++) {
                if (i > 0) {
                    b.append(',');
                }
                b.append(Page.jsonString(names[i]));
            }
        }
        b.append("]}");
        json(out, 200, b.toString());
    }

    // ---------- 搜索 ----------

    private void search(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        String kw = p.get("q") == null ? "" : p.get("q").trim();
        if (kw.length() == 0) {
            fail(out, 400, Page.m("请输入要搜索的关键词", "type something to search for"));
            return;
        }
        if (kw.length() > 100) {
            kw = kw.substring(0, 100);
        }
        Root root = rootOf(r);
        String baseRel = normRel(p.get("p"));
        File base = resolve(root, baseRel);
        if (!base.isDirectory()) {
            fail(out, 404, Page.m("目录不存在", "folder not found"));
            return;
        }

        final int limit = 400;
        final int scanMax = 200000;
        final long budget = 8000;
        final String kwl = kw.toLowerCase(Locale.US);
        long t0 = System.currentTimeMillis();

        List<Hit> hits = new ArrayList<Hit>();
        int scanned = 0;
        boolean truncated = false;

        ArrayList<Object[]> stack = new ArrayList<Object[]>();
        stack.add(new Object[]{base, baseRel});
        while (!stack.isEmpty()) {
            if (System.currentTimeMillis() - t0 > budget) {
                truncated = true;
                break;
            }
            Object[] top = stack.remove(stack.size() - 1);
            File d = (File) top[0];
            String drel = (String) top[1];
            File[] kids = d.listFiles();
            if (kids == null) {
                continue;
            }
            for (File e : kids) {
                scanned++;
                if (scanned > scanMax) {
                    truncated = true;
                    break;
                }
                String name = e.getName();
                if (name.endsWith(".part")) {
                    continue;
                }
                boolean isDir = e.isDirectory();
                if (name.toLowerCase(Locale.US).contains(kwl)) {
                    Hit h = new Hit();
                    h.name = name;
                    h.parent = drel;
                    h.dir = isDir;
                    h.size = isDir ? 0 : e.length();
                    h.time = isDir ? "" : Page.time(e.lastModified());
                    hits.add(h);
                    if (hits.size() >= limit) {
                        truncated = true;
                        break;
                    }
                }
                if (isDir) {
                    String sub = (drel.length() == 0 ? name : drel + "/" + name);
                    stack.add(new Object[]{e, sub});
                }
            }
            if (truncated) {
                break;
            }
        }

        Collections.sort(hits, new Comparator<Hit>() {
            @Override
            public int compare(Hit a, Hit b) {
                int ra = rank(a, kwl);
                int rb = rank(b, kwl);
                if (ra != rb) {
                    return ra - rb;
                }
                if (a.dir != b.dir) {
                    return a.dir ? -1 : 1;
                }
                int da = countSlash(a.parent);
                int db = countSlash(b.parent);
                if (da != db) {
                    return da - db;
                }
                return a.name.toLowerCase(Locale.US).compareTo(b.name.toLowerCase(Locale.US));
            }

            private int rank(Hit h, String k) {
                String n = h.name.toLowerCase(Locale.US);
                return n.equals(k) ? 0 : (n.startsWith(k) ? 1 : 2);
            }

            private int countSlash(String s) {
                int n = 0;
                for (int i = 0; i < s.length(); i++) {
                    if (s.charAt(i) == '/') {
                        n++;
                    }
                }
                return n;
            }
        });

        int ms = (int) (System.currentTimeMillis() - t0);
        StringBuilder b = new StringBuilder(256);
        b.append("{\"ok\":true,\"q\":").append(Page.jsonString(kw))
                .append(",\"base\":").append(Page.jsonString(baseRel))
                .append(",\"items\":[");
        for (int i = 0; i < hits.size(); i++) {
            Hit h = hits.get(i);
            if (i > 0) {
                b.append(',');
            }
            b.append("{\"n\":").append(Page.jsonString(h.name))
                    .append(",\"p\":").append(Page.jsonString(h.parent))
                    .append(",\"d\":").append(h.dir ? 1 : 0)
                    .append(",\"s\":").append(h.size)
                    .append(",\"t\":").append(Page.jsonString(h.time)).append('}');
        }
        b.append("],\"scanned\":").append(scanned)
                .append(",\"truncated\":").append(truncated)
                .append(",\"ms\":").append(ms).append('}');
        json(out, 200, b.toString());
    }

    private static final class Hit {
        String name;
        String parent;
        boolean dir;
        long size;
        String time;
    }

    // ---------- 新建 / 改名 / 删除 / 复制 / 移动 ----------

    private void mk(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File target = resolve(root, normRel(p.get("p")));
        String n = safeBase(p.get("n"));
        if (n == null) {
            fail(out, 400, Page.m("名称无效", "invalid name"));
            return;
        }
        File dir = new File(target.isDirectory() ? target : target.getParentFile(), n);
        if (!dir.mkdir() && !dir.isDirectory()) {
            fail(out, 409, Page.m("建不了文件夹（重名或者没权限）", "can't create the folder (name taken, or no permission)"));
            return;
        }
        log.line(Page.m("建文件夹 ", "Created folder ") + n + " @ " + target.getName());
        ok(out);
    }

    private void rn(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File src = resolve(root, normRel(p.get("p")));
        if (src.equals(root.dir)) {
            fail(out, 400, Page.m("不能操作根目录", "the root itself can't be changed"));
            return;
        }
        String n = safeBase(p.get("n"));
        File dst = n == null ? null : new File(src.getParentFile(), n);
        if (n == null || dst.exists()) {
            fail(out, 400, Page.m("名称无效或已存在", "invalid name, or it already exists"));
            return;
        }
        if (!src.exists() || !src.renameTo(dst)) {
            fail(out, 409, Page.m("改不动（权限或者跨卡）", "can't rename (permission, or across cards)"));
            return;
        }
        log.line(Page.m("改名 ", "Renamed ") + src.getName() + " -> " + n);
        ok(out);
    }

    private void del(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        File f = resolve(root, normRel(r.params().get("p")));
        if (f.equals(root.dir)) {
            fail(out, 400, Page.m("根目录不能删", "the root can't be deleted"));
            return;
        }
        if (!deleteRec(f)) {
            fail(out, 409, Page.m("删不掉（权限？）", "can't delete (permission?)"));
            return;
        }
        log.line(Page.m("删除 ", "Deleted ") + f.getName());
        ok(out);
    }

    private void copyMove(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File src = resolve(root, normRel(p.get("p")));
        if (!src.exists()) {
            fail(out, 404, Page.m("源文件不存在", "source doesn't exist"));
            return;
        }
        if (src.equals(root.dir)) {
            fail(out, 400, Page.m("不能复制 / 移动根目录", "the root can't be copied or moved"));
            return;
        }
        String toKey = p.get("toRoot");
        Root toRoot = toKey == null || toKey.length() == 0 ? root : rootOfKey(toKey);
        File dstDir = resolve(toRoot, normRel(p.get("to")));
        if (!dstDir.isDirectory()) {
            fail(out, 404, Page.m("目标文件夹不存在", "target folder doesn't exist"));
            return;
        }
        if (src.isDirectory()) {
            String s = src.getCanonicalPath();
            String d = dstDir.getCanonicalPath();
            if (d.equals(s) || d.startsWith(s + File.separator)) {
                fail(out, 400, Page.m("不能把文件夹放进它自己里面", "can't put a folder inside itself"));
                return;
            }
        }
        boolean moving = "/mv".equals(r.path);
        File parent = src.getParentFile();
        if (moving && parent != null && parent.equals(dstDir)) {
            fail(out, 400, Page.m("它已经在这个文件夹里了", "it's already in this folder"));
            return;
        }
        try {
            String name = transfer(src, dstDir, moving);
            json(out, 200, "{\"ok\":true,\"name\":" + Page.jsonString(name) + "}");
        } catch (Exception e) {
            fail(out, 500, String.valueOf(e.getMessage()));
        }
    }

    private static String transfer(File src, File destDir, boolean move) throws IOException {
        String name = src.getName();
        File dest = new File(destDir, name);
        if (dest.exists() || new File(destDir, name + ".part").exists()) {
            dest = uniquePath(dest);
        }
        if (move && src.renameTo(dest)) {
            return dest.getName();
        }
        if (src.isDirectory()) {
            copyTree(src, dest);
        } else {
            copyFile(src, dest);
        }
        if (move) {
            if (!deleteRec(src)) {
                throw new IOException("复制好了，但源文件删不掉");
            }
        }
        return dest.getName();
    }

    private static File uniquePath(File full) {
        String name = full.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        File dir = full.getParentFile();
        for (int i = 1; i < 10000; i++) {
            File cand = new File(dir, base + " (" + i + ")" + ext);
            if (!cand.exists()) {
                return cand;
            }
        }
        return new File(dir, base + " (" + System.currentTimeMillis() + ")" + ext);
    }

    private static String uniqueName(File dir, String name) {
        return uniquePath(new File(dir, name)).getName();
    }

    private static void copyFile(File src, File dst) throws IOException {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
            out.close();
        }
        dst.setLastModified(src.lastModified());
    }

    private static void copyTree(File src, File dst) throws IOException {
        if (!dst.mkdirs() && !dst.isDirectory()) {
            throw new IOException("建不了目录 " + dst.getName());
        }
        File[] kids = src.listFiles();
        if (kids == null) {
            return;
        }
        for (File k : kids) {
            File t = new File(dst, k.getName());
            if (k.isDirectory()) {
                copyTree(k, t);
            } else if (k.isFile()) {
                copyFile(k, t);
            }
        }
    }

    private static boolean deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    if (!deleteRec(k)) {
                        return false;
                    }
                }
            }
        }
        return f.delete();
    }

    private static String safeBase(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replace('\\', '/');
        int cut = s.lastIndexOf('/');
        s = (cut >= 0 ? s.substring(cut + 1) : s).trim();
        if (s.length() == 0 || ".".equals(s) || "..".equals(s) || s.indexOf('\0') >= 0) {
            return null;
        }
        return s;
    }

    private static long partSize(File part) {
        return part.isFile() ? part.length() : 0;
    }

    // ---------- 分片上传 ----------

    private static final class Begin {
        String name;
        long have;
    }

    private static Begin upBegin(File dir, String name, long size, String mode, boolean resume)
            throws IOException {
        File dest = new File(dir, name);
        if (dest.isDirectory() || ("keep".equals(mode) && dest.exists())) {
            name = uniqueName(dir, name);
            dest = new File(dir, name);
        }
        File part = new File(dir, name + ".part");
        long have = partSize(part);
        Begin b = new Begin();
        b.name = name;
        if (resume && have <= size) {
            if (!part.exists() && !part.createNewFile()) {
                throw new IOException("建不了断点文件");
            }
            b.have = have;
            return b;
        }
        OutputStream o = new FileOutputStream(part, false);
        o.close();
        b.have = 0;
        return b;
    }

    private void upstart(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File dir = resolve(root, normRel(p.get("p")));
        if (!dir.isDirectory()) {
            fail(out, 404, Page.m("目录不存在", "folder not found"));
            return;
        }
        String name = safeBase(p.get("n"));
        if (name == null) {
            fail(out, 400, Page.m("文件名无效", "invalid file name"));
            return;
        }
        long size;
        try {
            size = Long.parseLong(p.get("size") == null ? "0" : p.get("size"));
        } catch (NumberFormatException e) {
            fail(out, 400, Page.m("文件大小无效", "invalid file size"));
            return;
        }
        if (size < 0 || size > MAX_UPLOAD) {
            fail(out, 413, Page.m("文件过大", "file too large"));
            return;
        }
        String mode = "keep".equals(p.get("mode")) ? "keep" : "replace";
        boolean resume = "1".equals(p.get("resume"));

        if (size == 0) {
            File dest = new File(dir, name);
            if (dest.isDirectory()) {
                name = uniqueName(dir, name);
                dest = new File(dir, name);
            }
            OutputStream o = new FileOutputStream(dest, false);
            o.close();
            json(out, 200, "{\"ok\":true,\"name\":" + Page.jsonString(name)
                    + ",\"have\":0,\"size\":0,\"done\":true}");
            return;
        }
        Begin b;
        try {
            b = upBegin(dir, name, size, mode, resume);
        } catch (IOException e) {
            fail(out, 500, Page.m("无法写入：", "can't write: ") + e.getMessage());
            return;
        }
        json(out, 200, "{\"ok\":true,\"name\":" + Page.jsonString(b.name)
                + ",\"have\":" + b.have + ",\"size\":" + size + "}");
    }

    private void upchunk(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File dir = resolve(root, normRel(p.get("p")));
        if (!dir.isDirectory()) {
            fail(out, 404, Page.m("目录不存在", "folder not found"));
            return;
        }
        String name = safeBase(p.get("n"));
        long off;
        long size;
        long length = r.length();
        try {
            off = Long.parseLong(p.get("off") == null ? "0" : p.get("off"));
            size = Long.parseLong(p.get("size") == null ? "0" : p.get("size"));
        } catch (NumberFormatException e) {
            fail(out, 400, Page.m("分片参数无效", "bad chunk parameters"));
            return;
        }
        if (name == null || size <= 0 || size > MAX_UPLOAD || off < 0 || length <= 0
                || length > CHUNK_MAX || off + length > size) {
            fail(out, 400, Page.m("分片参数无效", "bad chunk parameters"));
            return;
        }
        File part = new File(dir, name + ".part");
        File dest = new File(dir, name);
        long have = partSize(part);
        if (have != off) {
            json(out, 409, "{\"ok\":false,\"error\":" + Page.jsonString(Page.m("分片未收全", "chunk incomplete")) + ",\"have\":" + have + "}");
            return;
        }
        long got = 0;
        try {
            OutputStream o = new FileOutputStream(part, true);
            try {
                InputStream in = r.in;
                byte[] buf = new byte[256 * 1024];
                long remain = length;
                while (remain > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, remain));
                    if (n <= 0) {
                        break;
                    }
                    o.write(buf, 0, n);
                    got += n;
                    remain -= n;
                }
            } finally {
                o.close();
            }
        } catch (IOException e) {
            log.line(Page.m("分片写盘失败: ", "chunk write failed: ") + e);
        }
        have = off + got;
        if (got != length) {
            json(out, 409, "{\"ok\":false,\"error\":" + Page.jsonString(Page.m("分片未收全", "chunk incomplete")) + ",\"have\":" + have + "}");
            return;
        }
        if (have >= size) {
            if (dest.exists() && !dest.delete()) {
                fail(out, 500, Page.m("收尾失败：旧文件删不掉", "finish failed: can't replace the old file"));
                return;
            }
            if (!part.renameTo(dest)) {
                fail(out, 500, Page.m("收尾失败：改不了名", "finish failed: can't rename the part file"));
                return;
            }
            log.line(Page.m("收到 ", "Received ") + name + " " + Page.human(size));
            json(out, 200, "{\"ok\":true,\"have\":" + have + ",\"done\":true}");
            return;
        }
        json(out, 200, "{\"ok\":true,\"have\":" + have + ",\"done\":false}");
    }

    /**
     * 页面上的「☕ 防休眠」：?on=1 开、?on=0 关、?hb=1 续期、不带参数只问状态。
     * 主机端拿的是 CPU / Wi-Fi 锁，所以关掉浏览器后手机也能继续跑服务。
     */
    /**
     * 连接地址的二维码：/qr.png?u=<地址>&s=<每个模块几像素>。
     * 不带 u 就用本机第一个局域网地址（网页上的「扫码连接」会把自己那一份地址带上，
     * 从 https 页面打开的码就不会被扫成 http）。
     */
    private void qrPng(Req r, OutputStream out) throws IOException {
        Map<String, String> p = r.params();
        String url = p.get("u");
        if (url == null || url.isEmpty()) {
            List<String> ips = addrs == null ? new ArrayList<String>() : addrs.get();
            url = "http://" + (ips.isEmpty() ? "127.0.0.1" : ips.get(0)) + ":" + port + "/";
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        int scale = 8;
        String s = p.get("s");
        if (s != null) {
            try {
                scale = Math.max(2, Math.min(16, Integer.parseInt(s.trim())));
            } catch (NumberFormatException ignored) {
            }
        }
        byte[] png;
        try {
            png = Qr.png(url, scale, 4);
        } catch (IllegalArgumentException e) {
            fail(out, 400, Page.m("地址太长，画不成二维码：", "address too long for a QR code: ")
                    + url.length() + " B");
            return;
        }
        head(out, 200, "image/png", png.length, null);
        out.write(png);
    }

    private void awake(Req r, OutputStream out) throws IOException {
        AwakeHost a = awake;
        if (a == null) {
            fail(out, 501, Page.m("这台机器没有主机端可唤醒（桌面测试），页面上的防休眠只在手机上生效",
                    "this host has no wake lock (desktop test); the switch only does something on the phone"));
            return;
        }
        Map<String, String> p = r.params();
        String want = p.get("on");
        if (want == null) {
            json(out, 200, "{\"ok\":true,\"on\":" + a.enabled() + "}");
            return;
        }
        boolean on = "1".equals(want) || "true".equalsIgnoreCase(want) || "on".equalsIgnoreCase(want);
        boolean now = a.set(on);
        if (on && !now) {
            fail(out, 500, Page.m("手机没给到唤醒锁（省电策略？）", "the phone refused a wake lock (battery saver?)"));
            return;
        }
        if (!"hb".equals(p.get("hb"))) {
            log.line(Page.m(on ? "防休眠：开（主机端不睡，WiFi 不断）" : "防休眠：关",
                    on ? "awake: on (host keeps CPU and Wi-Fi up)" : "awake: off"));
        }
        json(out, 200, "{\"ok\":true,\"on\":" + now + "}");
    }

    private void upart(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File dir = resolve(root, normRel(p.get("p")));
        if (!dir.isDirectory()) {
            fail(out, 404, Page.m("目录不存在", "folder not found"));
            return;
        }
        String name = safeBase(p.get("n"));
        if (name == null) {
            fail(out, 400, Page.m("文件名无效", "invalid file name"));
            return;
        }
        File part = new File(dir, name + ".part");
        json(out, 200, "{\"ok\":true,\"have\":" + partSize(part)
                + ",\"exists\":" + part.exists()
                + ",\"done\":" + new File(dir, name).exists() + "}");
    }

    private void updrop(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        File dir = resolve(root, normRel(p.get("p")));
        if (!dir.isDirectory()) {
            fail(out, 404, Page.m("目录不存在", "folder not found"));
            return;
        }
        String name = safeBase(p.get("n"));
        if (name == null) {
            fail(out, 400, Page.m("文件名无效", "invalid file name"));
            return;
        }
        File part = new File(dir, name + ".part");
        long removed = partSize(part);
        if (part.exists() && !part.delete()) {
            fail(out, 500, Page.m("删不掉断点缓存", "can't delete the resume cache"));
            return;
        }
        json(out, 200, "{\"ok\":true,\"removed\":" + removed + "}");
    }

    // ---------- 下载 ----------

    private static String contentType(String name) {
        String t = URLConnection.guessContentTypeFromName(name);
        return t == null ? "application/octet-stream" : t;
    }

    private void download(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        File f = resolve(root, normRel(r.params().get("p")));
        if (f.isDirectory()) {
            String n = f.getName().length() == 0 ? "root" : f.getName();
            List<File> one = new ArrayList<File>();
            one.add(f);
            zipSend(out, one, n + ".zip");
            return;
        }
        if (!f.isFile()) {
            throw new BadPath(404, Page.m("没有这个文件", "no such file"));
        }
        long len = f.length();
        Map<String, String> extra = new HashMap<String, String>();
        extra.put("Content-Disposition", "attachment; filename*=UTF-8''" + Page.fileName(f.getName()));

        long start = 0;
        long end = len - 1;
        int code = 200;
        String range = r.header("range");
        if (range != null && range.startsWith("bytes=")) {
            String spec = range.substring(6).split(",")[0].trim();
            int dash = spec.indexOf('-');
            try {
                if (dash == 0) {
                    long tail = Long.parseLong(spec.substring(1));
                    start = Math.max(0, len - tail);
                } else {
                    start = Long.parseLong(spec.substring(0, dash));
                    if (dash < spec.length() - 1) {
                        end = Long.parseLong(spec.substring(dash + 1));
                    }
                }
                if (start <= end && start < len) {
                    end = Math.min(end, len - 1);
                    code = 206;
                    extra.put("Content-Range", "bytes " + start + "-" + end + "/" + len);
                } else {
                    start = 0;
                    end = len - 1;
                }
            } catch (NumberFormatException ignored) {
                start = 0;
                end = len - 1;
            }
        }
        long count = len == 0 ? 0 : end - start + 1;
        head(out, code, contentType(f.getName()), count, extra);
        if ("HEAD".equals(r.method)) {
            return;
        }
        InputStream in = new FileInputStream(f);
        try {
            long skip = start;
            while (skip > 0) {
                long n = in.skip(skip);
                if (n <= 0) {
                    break;
                }
                skip -= n;
            }
            byte[] buf = new byte[64 * 1024];
            long left = count;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) {
                    break;
                }
                out.write(buf, 0, n);
                left -= n;
            }
        } finally {
            in.close();
        }
    }

    /** 老接口：/zip 就是「把这个文件夹打成一个包」。 */
    private void zipDir(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        File dir = resolve(root, normRel(r.params().get("p")));
        if (!dir.isDirectory()) {
            throw new BadPath(404, Page.m("不是文件夹", "not a folder"));
        }
        String name = dir.getName().length() == 0 ? "root" : dir.getName();
        List<File> one = new ArrayList<File>();
        one.add(dir);
        zipSend(out, one, name + ".zip");
    }

    /** 多选打包：表单里每个 p 一项，都是编码过的相对路径。 */
    private void dlzip(Req r, OutputStream out) throws IOException, BadPath {
        long length = r.length();
        if (length <= 0 || length > 1 << 20) {
            fail(out, 400, Page.m("没有选中任何东西", "nothing selected"));
            return;
        }
        byte[] data = new byte[(int) length];
        int off = 0;
        while (off < data.length) {
            int n = r.in.read(data, off, data.length - off);
            if (n < 0) {
                break;
            }
            off += n;
        }
        String body = new String(data, 0, off, UTF8);
        Root root = rootOf(r);
        List<File> bases = new ArrayList<File>();
        int seen = 0;
        for (String kv : body.split("&")) {
            if (seen >= 2000) {
                break;
            }
            int i = kv.indexOf('=');
            String k = i < 0 ? kv : kv.substring(0, i);
            String v = i < 0 ? "" : kv.substring(i + 1);
            if (!"p".equals(Req.decodePath(k))) {
                continue;
            }
            seen++;
            try {
                File f = resolve(root, Req.decodePath(v));
                if (f.exists()) {
                    bases.add(f);
                }
            } catch (BadPath ignored) {
            }
        }
        if (bases.isEmpty()) {
            fail(out, 404, Page.m("没有选中任何东西", "nothing selected"));
            return;
        }
        String name = bases.size() == 1
                ? (bases.get(0).getName().length() == 0 ? "selection" : bases.get(0).getName()) + ".zip"
                : "selection-" + bases.size() + ".zip";
        zipSend(out, bases, name);
    }

    private void zipSend(OutputStream out, List<File> bases, String name) throws IOException {
        Map<String, String> extra = new HashMap<String, String>();
        extra.put("Content-Disposition", "attachment; filename*=UTF-8''" + Page.fileName(name));
        extra.put("Transfer-Encoding", "chunked");
        head(out, 200, "application/zip", -1, extra);
        ChunkedOutput chunk = new ChunkedOutput(out);
        ZipOutputStream zip = new ZipOutputStream(chunk);
        try {
            for (File b : bases) {
                String top = b.getName().length() == 0 ? "root" : b.getName();
                if (b.isDirectory()) {
                    zipTreeInto(zip, b, top + "/");
                } else if (b.isFile() && !b.getName().endsWith(".part")) {
                    zip.putNextEntry(new ZipEntry(top));
                    copyInto(zip, b);
                    zip.closeEntry();
                }
            }
            zip.finish();
        } finally {
            chunk.finish();
        }
    }

    /** 和 Python 的 zip_plan 一样：只写文件条目，空目录才补一个目录条目。 */
    private void zipTreeInto(ZipOutputStream zip, File dir, String prefix) throws IOException {
        File[] list = dir.listFiles();
        if (list == null) {
            return;
        }
        boolean any = false;
        for (File f : list) {
            if (f.getName().endsWith(".part")) {
                continue;
            }
            any = true;
            if (f.isDirectory()) {
                zipTreeInto(zip, f, prefix + f.getName() + "/");
            } else if (f.isFile()) {
                zip.putNextEntry(new ZipEntry(prefix + f.getName()));
                copyInto(zip, f);
                zip.closeEntry();
            }
        }
        if (!any) {
            zip.putNextEntry(new ZipEntry(prefix));
            zip.closeEntry();
        }
    }

    private static void copyInto(OutputStream out, File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
    }

    // ---------- 整包上传（PUT，老客户端 / 兜底） ----------

    private void upload(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        String rel = normRel(p.get("p"));
        if (rel.length() == 0) {
            throw new BadPath(400, Page.m("没给文件名", "no file name given"));
        }
        File f = resolve(root, rel);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new BadPath(409, Page.m("建不了目录：", "can't create the folder: ") + parent.getName());
        }
        if (f.isDirectory()) {
            throw new BadPath(409, Page.m("同名的文件夹挡住了", "a folder with the same name is in the way"));
        }
        InputStream in = r.body();
        OutputStream fo = new BufferedOutputStream(new FileOutputStream(f, false), 64 * 1024);
        long total = 0;
        try {
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                fo.write(buf, 0, n);
                total += n;
            }
        } finally {
            fo.close();
        }
        log.line(Page.m("收到 ", "Received ") + rel + " " + Page.human(total));
        text(out, 200, "ok");
    }

    /** 老接口的表单版（/mkdir /rename /del 用 name / to 字段）。 */
    private void form(Req r, OutputStream out) throws IOException, BadPath {
        long len = r.length();
        if (len <= 0 || len > 256 * 1024) {
            throw new BadPath(400, Page.m("表单太大或没有内容", "form too large or empty"));
        }
        byte[] data = new byte[(int) len];
        InputStream in = r.in;
        int off = 0;
        while (off < data.length) {
            int n = in.read(data, off, data.length - off);
            if (n < 0) {
                break;
            }
            off += n;
        }
        Map<String, String> p = new HashMap<String, String>();
        r.parseInto(new String(data, 0, off, UTF8), p);
        Root root = rootOf(r);
        String action = r.path.substring(1);

        if ("mkdir".equals(action)) {
            String name = safeBase(p.get("name"));
            if (name == null) {
                throw new BadPath(400, Page.m("没给名字", "no name given"));
            }
            File dir = resolve(root, joinRel(p.get("p"), name));
            if (!dir.mkdirs() && !dir.isDirectory()) {
                throw new BadPath(409, Page.m("建不了文件夹（重名或者没权限）", "can't create the folder (name taken, or no permission)"));
            }
            log.line(Page.m("建文件夹 ", "Created folder ") + name);
        } else if ("rename".equals(action)) {
            String from = safeBase(p.get("name"));
            String to = safeBase(p.get("to"));
            if (from == null || to == null) {
                throw new BadPath(400, Page.m("缺名字", "missing name"));
            }
            File src = resolve(root, joinRel(p.get("p"), from));
            File dst = resolve(root, joinRel(p.get("p"), to));
            if (!src.exists()) {
                throw new BadPath(404, Page.m("找不到 ", "not found: ") + from);
            }
            if (dst.exists() && !dst.equals(src)) {
                throw new BadPath(409, Page.m("已经有同名的了：", "that name is already taken: ") + to);
            }
            if (!src.renameTo(dst)) {
                throw new BadPath(409, Page.m("改不动（权限或者跨卡）", "can't rename (permission, or across cards)"));
            }
        } else {
            File f = resolve(root, normRel(p.get("p")));
            if (f.equals(root.dir)) {
                throw new BadPath(403, Page.m("根目录不能删", "the root can't be deleted"));
            }
            if (!deleteRec(f)) {
                throw new BadPath(409, Page.m("删不掉（权限？）", "can't delete (permission?)"));
            }
        }
        text(out, 200, "ok");
    }

    private static String joinRel(String base, String name) {
        String b = normRel(base);
        return b.length() == 0 ? name : b + "/" + name;
    }

    /** 分块输出，给 zip 这种边压边发的响应用。 */
    private static final class ChunkedOutput extends OutputStream {
        private final OutputStream out;
        private final byte[] buf = new byte[16 * 1024];
        private int n;
        private boolean finished;

        ChunkedOutput(OutputStream out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            if (n == buf.length) {
                flushChunk();
            }
            buf[n++] = (byte) b;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                int room = buf.length - n;
                int take = Math.min(room, len);
                System.arraycopy(b, off, buf, n, take);
                n += take;
                off += take;
                len -= take;
                if (n == buf.length) {
                    flushChunk();
                }
            }
        }

        private void flushChunk() throws IOException {
            if (n == 0) {
                return;
            }
            out.write((Integer.toHexString(n) + "\r\n").getBytes(Charset.forName("ISO-8859-1")));
            out.write(buf, 0, n);
            out.write("\r\n".getBytes(Charset.forName("ISO-8859-1")));
            n = 0;
        }

        @Override
        public void flush() throws IOException {
            flushChunk();
            out.flush();
        }

        void finish() throws IOException {
            if (finished) {
                return;
            }
            finished = true;
            flushChunk();
            out.write("0\r\n\r\n".getBytes(Charset.forName("ISO-8859-1")));
            out.flush();
        }
    }
}
