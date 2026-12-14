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
import java.net.URLDecoder;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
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
 * 路由：GET / 、/dl（文件，支持 Range）、/zip（文件夹打包）；
 *       POST /mkdir /rename /del；PUT /up（原始 body 写盘，XHR 上传用）。
 * 不依赖任何第三方库，只在局域网里用。
 */
final class FileServer {

    interface Log {
        void line(String s);
    }

    private final List<Root> roots;
    private final Log log;
    private ServerSocket server;
    private Thread accept;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private volatile int port;

    FileServer(List<Root> roots, int port, Log log) {
        this.roots = roots;
        this.port = port;
        this.log = log;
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

        void parseInto(String s, Map<String, String> m) {
            if (s == null || s.length() == 0) {
                return;
            }
            for (String kv : s.split("&")) {
                int i = kv.indexOf('=');
                String k = i < 0 ? kv : kv.substring(0, i);
                String v = i < 0 ? "" : kv.substring(i + 1);
                try {
                    m.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
                } catch (UnsupportedEncodingException ignored) {
                }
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
                readLine(in);   // trailing CRLF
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
        out.write(b.toString().getBytes(StandardCharsets.ISO_8859_1));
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
            case 500: return "Internal Server Error";
            default: return "OK";
        }
    }

    private void text(OutputStream out, int code, String body) throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        head(out, code, "text/plain; charset=utf-8", data.length, null);
        out.write(data);
    }

    private static void html(OutputStream out, String body) throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        head(out, 200, "text/html; charset=utf-8", data.length, null);
        out.write(data);
    }

    // ---------- 路由 ----------

    private void handle(Socket sock) {
        try {
            sock.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(sock.getInputStream(), 8192);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), 64 * 1024);
            Req r = Req.read(in);
            if (r != null) {
                route(r, out);
                out.flush();
            }
        } catch (Exception e) {
            log.line("请求出错: " + e);
        } finally {
            try {
                sock.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void route(Req r, OutputStream out) throws IOException {
        try {
            if ("GET".equals(r.method) || "HEAD".equals(r.method)) {
                if (r.path.equals("/") || r.path.equals("/index.html")) {
                    index(r, out);
                    return;
                }
                if (r.path.equals("/dl")) {
                    download(r, out);
                    return;
                }
                if (r.path.equals("/zip")) {
                    zipDir(r, out);
                    return;
                }
                if (r.path.equals("/favicon.ico")) {
                    head(out, 204, null, 0, null);
                    return;
                }
            } else if ("POST".equals(r.method)) {
                if (r.path.equals("/mkdir") || r.path.equals("/rename") || r.path.equals("/del")) {
                    form(r, out);
                    return;
                }
            } else if ("PUT".equals(r.method) && r.path.equals("/up")) {
                upload(r, out);
                return;
            }
            text(out, 404, "没有这个地址：" + r.path);
        } catch (BadPath e) {
            text(out, e.code, e.getMessage());
        } catch (IOException e) {
            log.line("IO 出错: " + e);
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
        String key = r.params().get("root");
        if (key != null) {
            for (Root x : roots) {
                if (x.key.equals(key)) {
                    return x;
                }
            }
            throw new BadPath(404, "没有这个根目录：" + key);
        }
        if (roots.isEmpty()) {
            throw new BadPath(404, "没有可用的根目录");
        }
        return roots.get(0);
    }

    private static File resolve(Root root, String rel) throws BadPath {
        try {
            File base = root.dir;
            String r = rel == null ? "" : rel.replace('\\', '/');
            while (r.startsWith("/")) {
                r = r.substring(1);
            }
            File f = new File(base, r);
            String canon = f.getCanonicalPath();
            String b = base.getCanonicalPath();
            if (!canon.equals(b) && !canon.startsWith(b + File.separator)) {
                throw new BadPath(403, "路径越界");
            }
            return f;
        } catch (IOException e) {
            throw new BadPath(400, "路径不合法");
        }
    }

    private void index(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        String rel = r.params().get("p");
        if (rel == null) {
            rel = "";
        }
        rel = rel.replaceAll("^/+", "").replaceAll("/+$", "");
        File dir = resolve(root, rel);
        List<Page.Entry> entries = new ArrayList<Page.Entry>();
        String msg = "";
        if (!dir.isDirectory()) {
            throw new BadPath(404, "不是文件夹：" + rel);
        }
        File[] list = dir.listFiles();
        if (list == null) {
            msg = "读不了这个文件夹——回 App 里点一下「授权访问全部文件」再试。";
        } else {
            for (File f : list) {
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
                    return a.name.compareToIgnoreCase(b.name);
                }
            });
        }
        html(out, Page.index(root.key, roots, rel, entries, msg));
    }

    private static String contentType(String name) {
        String t = URLConnection.guessContentTypeFromName(name);
        return t == null ? "application/octet-stream" : t;
    }

    private void download(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        File f = resolve(root, r.params().get("p"));
        if (!f.isFile()) {
            throw new BadPath(404, "没有这个文件");
        }
        long len = f.length();
        Map<String, String> extra = new HashMap<String, String>();
        extra.put("Content-Disposition", "attachment; filename*=UTF-8''" + Page.url(f.getName()));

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

    private void zipDir(Req r, OutputStream out) throws IOException, BadPath {
        Root root = rootOf(r);
        String rel = r.params().get("p");
        File dir = resolve(root, rel);
        if (!dir.isDirectory()) {
            throw new BadPath(404, "不是文件夹");
        }
        String name = dir.getName().length() == 0 ? "root" : dir.getName();
        Map<String, String> extra = new HashMap<String, String>();
        extra.put("Content-Disposition", "attachment; filename*=UTF-8''"
                + Page.url(name) + ".zip");
        extra.put("Transfer-Encoding", "chunked");
        head(out, 200, "application/zip", -1, extra);
        ChunkedOutput chunk = new ChunkedOutput(out);
        ZipOutputStream zip = new ZipOutputStream(chunk, StandardCharsets.UTF_8);
        zipDirInto(zip, dir, "");
        zip.finish();
        chunk.finish();
    }

    private void zipDirInto(ZipOutputStream zip, File dir, String prefix) throws IOException {
        File[] list = dir.listFiles();
        if (list == null) {
            return;
        }
        byte[] buf = new byte[64 * 1024];
        for (File f : list) {
            String name = prefix + f.getName();
            if (f.isDirectory()) {
                zip.putNextEntry(new ZipEntry(name + "/"));
                zip.closeEntry();
                zipDirInto(zip, f, name + "/");
            } else if (f.isFile()) {
                zip.putNextEntry(new ZipEntry(name));
                InputStream in = new FileInputStream(f);
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        zip.write(buf, 0, n);
                    }
                } finally {
                    in.close();
                }
                zip.closeEntry();
            }
        }
    }

    private void upload(Req r, OutputStream out) throws IOException, BadPath {
        Map<String, String> p = r.params();
        Root root = rootOf(r);
        String rel = p.get("p");
        if (rel == null || rel.length() == 0) {
            throw new BadPath(400, "没给文件名");
        }
        File f = resolve(root, rel);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new BadPath(409, "建不了目录：" + parent.getName());
        }
        if (f.isDirectory()) {
            throw new BadPath(409, "同名的文件夹挡住了");
        }
        InputStream in = r.body();
        OutputStream fo = new BufferedOutputStream(new FileOutputStream(f, false), 64 * 1024);
        try {
            byte[] buf = new byte[128 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                fo.write(buf, 0, n);
                total += n;
            }
            log.line("收到 " + rel + " " + Page.human(total));
        } finally {
            fo.close();
        }
        text(out, 200, "ok");
    }

    private void form(Req r, OutputStream out) throws IOException, BadPath {
        long len = r.length();
        if (len <= 0 || len > 256 * 1024) {
            throw new BadPath(400, "表单太大或没有内容");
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
        r.parseInto(new String(data, 0, off, StandardCharsets.UTF_8), p);
        Root root = rootOf(r);
        String action = r.path.substring(1);

        if ("mkdir".equals(action)) {
            String name = p.get("name");
            if (name == null || name.trim().length() == 0) {
                throw new BadPath(400, "没给名字");
            }
            File base = resolve(root, p.get("p"));
            File dir = resolve(root, joinRel(p.get("p"), name.trim()));
            if (!dir.mkdirs() && !dir.isDirectory()) {
                throw new BadPath(409, "建不了文件夹（重名或者没权限）");
            }
            log.line("建文件夹 " + dir.getName() + " @ " + base.getName());
        } else if ("rename".equals(action)) {
            String from = p.get("name");
            String to = p.get("to");
            if (from == null || to == null || to.trim().length() == 0) {
                throw new BadPath(400, "缺名字");
            }
            File src = resolve(root, joinRel(p.get("p"), from));
            File dst = resolve(root, joinRel(p.get("p"), to.trim()));
            if (!src.exists()) {
                throw new BadPath(404, "找不到 " + from);
            }
            if (dst.exists() && !dst.equals(src)) {
                throw new BadPath(409, "已经有同名的了：" + to.trim());
            }
            if (!src.renameTo(dst)) {
                throw new BadPath(409, "改不动（权限或者跨卡）");
            }
        } else {
            File f = resolve(root, p.get("p"));
            if (f.equals(root.dir)) {
                throw new BadPath(403, "根目录不能删");
            }
            if (!deleteRec(f)) {
                throw new BadPath(409, "删不掉（权限？）");
            }
        }
        text(out, 200, "ok");
    }

    private static String joinRel(String base, String name) {
        String b = base == null ? "" : base.replaceAll("^/+", "").replaceAll("/+$", "");
        return b.length() == 0 ? name : b + "/" + name;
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

    /** 分块输出，给 zip 这种边压边发的响应用。 */
    private static final class ChunkedOutput extends OutputStream {
        private final OutputStream out;
        private final byte[] buf = new byte[16 * 1024];
        private int n;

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
            out.write((Integer.toHexString(n) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(buf, 0, n);
            out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
            n = 0;
        }

        @Override
        public void flush() throws IOException {
            flushChunk();
            out.flush();
        }

        void finish() throws IOException {
            flushChunk();
            out.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }
    }
}
