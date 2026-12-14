package com.banana.bfmhost;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 目录页：一份内联的 HTML + CSS + JS，不依赖任何前端库。 */
final class Page {

    static final class Entry {
        final String name;
        final boolean dir;
        final long size;
        final long mtime;

        Entry(String name, boolean dir, long size, long mtime) {
            this.name = name;
            this.dir = dir;
            this.size = size;
            this.mtime = mtime;
        }
    }

    private Page() {
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&#39;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    /** 放进 JS 单引号字符串里的安全形式（路径里可能真有引号）。 */
    static String jsq(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '\'' || c == '"') {
                b.append('\\').append(c);
            } else if (c == '\n' || c == '\r') {
                b.append(' ');
            } else if (c == '<') {
                b.append("\\x3c");
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    static String url(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    static String human(long n) {
        if (n < 1024) {
            return n + " B";
        }
        double d = n;
        String[] u = {"K", "M", "G", "T"};
        for (int i = 0; i < u.length; i++) {
            d = d / 1024.0;
            if (d < 1024 || i == u.length - 1) {
                return (d >= 100 ? String.format(Locale.US, "%.0f", d)
                        : String.format(Locale.US, "%.1f", d)) + " " + u[i];
            }
        }
        return n + " B";
    }

    static String time(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    static String index(String rootKey, List<Root> roots, String rel,
                        List<Entry> entries, String msg) {
        StringBuilder head = new StringBuilder();
        for (Root r : roots) {
            boolean on = r.key.equals(rootKey);
            head.append("<a class='r").append(on ? " on" : "").append("' href='/?root=")
                    .append(url(r.key)).append("&p='>").append(esc(r.label)).append("</a>");
        }

        StringBuilder crumbs = new StringBuilder("<a href='/?root=")
                .append(url(rootKey)).append("&p='>根目录</a>");
        String acc = "";
        String[] parts = rel.split("/");
        for (String part : parts) {
            if (part.length() == 0) {
                continue;
            }
            acc = (acc + "/" + part).replaceAll("^/+", "");
            crumbs.append(" / <a href='/?root=").append(url(rootKey)).append("&p=")
                    .append(url(acc)).append("'>").append(esc(part)).append("</a>");
        }

        StringBuilder rows = new StringBuilder();
        if (rel.length() > 0) {
            int cut = rel.lastIndexOf('/');
            String up = cut < 0 ? "" : rel.substring(0, cut);
            rows.append("<tr><td><a class='n' href='/?root=").append(url(rootKey))
                    .append("&p=").append(url(up)).append("'>📁 ..</a></td>")
                    .append("<td class='sz'>—</td><td class='dt'></td><td class='ops'></td></tr>");
        }
        if (entries.isEmpty() && rel.length() > 0) {
            rows.append("<tr><td class='empty' colspan='4'>这个文件夹是空的</td></tr>");
        }
        for (Entry e : entries) {
            String full = (rel.length() == 0 ? e.name : rel + "/" + e.name);
            String base = "/?root=" + url(rootKey) + "&p=" + url(full);
            rows.append("<tr><td><a class='n' href='")
                    .append(e.dir ? base : ("/dl?root=" + url(rootKey) + "&p=" + url(full)))
                    .append("'>").append(e.dir ? "📁 " : "📄 ").append(esc(e.name)).append("</a></td>")
                    .append("<td class='sz'>").append(e.dir ? "—" : human(e.size)).append("</td>")
                    .append("<td class='dt'>").append(e.dir ? "" : time(e.mtime)).append("</td>")
                    .append("<td class='ops'>")
                    .append("<a href='").append(e.dir
                            ? ("/zip?root=" + url(rootKey) + "&p=" + url(full))
                            : ("/dl?root=" + url(rootKey) + "&p=" + url(full)))
                    .append("'>").append(e.dir ? "⬇ ZIP" : "⬇").append("</a>")
                    .append("<button onclick='rn(").append(jsq(e.name)).append(")' title='改名'>✏️</button>")
                    .append("<button class='del' onclick='del(").append(jsq(e.name)).append(")' title='删除'>🗑</button>")
                    .append("</td></tr>");
        }

        String msgHtml = msg == null || msg.length() == 0 ? ""
                : "<div class='msg'>" + esc(msg) + "</div>";

        return TPL.replace("@@ROOTS@@", head.toString())
                .replace("@@MSG@@", msgHtml)
                .replace("@@CRUMBS@@", crumbs.toString())
                .replace("@@ROWS@@", rows.toString())
                .replace("@@ROOT@@", jsq(rootKey))
                .replace("@@P@@", jsq(rel))
                .replace("@@PURL@@", url(rel));
    }

    private static final String TPL = ""
            + "<!doctype html><html lang='zh'><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1,viewport-fit=cover'>"
            + "<meta name='theme-color' content='#1b1f24'><title>香蕉文件管理 · 主机</title><style>"
            + ":root{--bg:#f5f6f8;--fg:#222;--sub:#6b7a89;--line:#e3e8ed;--hd:#1b1f24;--acc:#2f6fce;--card:#fff}"
            + "@media (prefers-color-scheme:dark){:root{--bg:#141a21;--fg:#dbe6f2;--sub:#8fa3b8;"
            + "--line:#28313c;--hd:#0f141a;--acc:#6aa6f5;--card:#1b232d}}"
            + "*{box-sizing:border-box}"
            + "body{margin:0;font:14px/1.5 -apple-system,system-ui,'Noto Sans SC',sans-serif;"
            + "background:var(--bg);color:var(--fg)}"
            + "header{background:var(--hd);color:#fff;padding:10px 14px;display:flex;gap:8px;"
            + "align-items:center;flex-wrap:wrap}"
            + "header h1{font-size:15px;margin:0 8px 0 0}"
            + ".r{color:#9fb4c9;text-decoration:none;padding:4px 9px;border-radius:5px;font-size:13px}"
            + ".r.on{background:var(--acc);color:#fff}"
            + "main{max-width:1100px;margin:14px auto 44px;padding:0 12px}"
            + ".crumb{margin:4px 0 10px;font-size:13px;color:var(--sub);word-break:break-all}"
            + ".crumb a{color:var(--acc);text-decoration:none}"
            + ".bar{display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin:8px 0 12px}"
            + ".bar button{padding:8px 12px;font-size:13px;border:1px solid var(--line);"
            + "border-radius:6px;background:var(--card);color:var(--fg);cursor:pointer}"
            + ".bar button:active{background:var(--line)}"
            + ".prog{font-size:12px;color:var(--sub);word-break:break-all}"
            + "table{width:100%;border-collapse:collapse;background:var(--card);border-radius:8px;overflow:hidden;table-layout:fixed}"
            + "th.sz,td.sz{width:84px}th.dt,td.dt{width:128px}th.ops,td.ops{width:148px}"
            + "th,td{padding:9px 10px;text-align:left;border-bottom:1px solid var(--line);font-size:13px}"
            + "th{color:var(--sub);font-weight:600;font-size:12px}"
            + "tr:last-child td{border-bottom:0}"
            + "a.n{color:var(--fg);text-decoration:none;word-break:break-all}"
            + "a.n:hover{color:var(--acc)}"
            + ".sz,.dt{color:var(--sub);white-space:nowrap;font-size:12px}"
            + ".ops{text-align:right;white-space:nowrap}"
            + ".ops a,.ops button{margin-left:6px;font-size:12px;color:var(--acc);background:none;"
            + "border:0;cursor:pointer;text-decoration:none;padding:2px}"
            + ".ops button.del{color:#c0392b}"
            + ".msg{padding:8px 10px;border-radius:6px;background:#fff4d6;color:#6a4b00;margin:6px 0 10px;font-size:13px}"
            + ".empty{padding:22px;text-align:center;color:var(--sub)}"
            + "@media (max-width:640px){.dt{display:none}th.ops,td.ops{width:92px}"
            + ".ops a,.ops button{margin-left:2px;padding:4px 2px}}"
            + "@media (max-width:460px){th.sz,td.sz{display:none}}"
            + "</style></head><body>"
            + "<header><h1>🍌 香蕉文件管理 · 主机</h1>@@ROOTS@@</header>"
            + "<main>@@MSG@@<div class='crumb'>@@CRUMBS@@</div>"
            + "<div class='bar'>"
            + "<button onclick='pick(\"f\")'>⬆ 上传文件</button>"
            + "<button onclick='pick(\"d\")'>📁 上传文件夹</button>"
            + "<button onclick='mk()'>＋ 新建文件夹</button>"
            + "<span id='prog' class='prog'></span>"
            + "<input type='file' id='f' multiple hidden onchange='up(this.files)'>"
            + "<input type='file' id='d' webkitdirectory hidden onchange='up(this.files)'>"
            + "</div>"
            + "<table><thead><tr><th>名称</th><th class='sz'>大小</th><th class='dt'>修改时间</th>"
            + "<th class='ops' style='text-align:right'>操作</th></tr></thead><tbody>@@ROWS@@</tbody></table>"
            + "</main><script>\n"
            + "var ROOT='@@ROOT@@',P='@@P@@';\n"
            + "function q(s){return encodeURIComponent(s)}\n"
            + "function join(n){return P?P.replace(/\\/+$/,'')+'/'+n:n}\n"
            + "function pick(id){document.getElementById(id).click()}\n"
            + "function post(u,o){fetch(u,{method:'POST',body:new URLSearchParams(o)})"
            + ".then(function(r){return r.text()}).then(function(t){"
            + "if(t==='ok')location.reload();else alert(t)})}\n"
            + "function rn(n){var v=prompt('新名字',n);if(v&&v!==n)post('/rename',{root:ROOT,p:P,name:n,to:v})}\n"
            + "function del(n){if(confirm('删除「'+n+'」？文件夹里的内容会一起删掉'))post('/del',{root:ROOT,p:join(n)})}\n"
            + "function mk(){var v=prompt('新文件夹名');if(v)post('/mkdir',{root:ROOT,p:P,name:v})}\n"
            + "var Q=[],I=0,OK=0,FAIL=0;\n"
            + "function up(files){Q=[].slice.call(files);I=0;OK=0;FAIL=0;if(Q.length)one()}\n"
            + "function one(){if(I>=Q.length){set('完成：成功 '+OK+(FAIL?'，失败 '+FAIL:'')+'，正在刷新…');"
            + "setTimeout(function(){location.reload()},700);return}\n"
            + " var f=Q[I++],rel=f.webkitRelativePath||f.name;\n"
            + " set('上传 '+I+'/'+Q.length+'：'+rel+' …');\n"
            + " var x=new XMLHttpRequest();x.open('PUT','/up?root='+q(ROOT)+'&p='+q(join(rel)));\n"
            + " x.upload.onprogress=function(e){if(e.lengthComputable)"
            + "set('上传 '+I+'/'+Q.length+'：'+rel+' '+Math.round(e.loaded*100/e.total)+'%')};\n"
            + " x.onload=function(){if(x.status===200)OK++;else{FAIL++;console.log(rel,x.status,x.responseText)}one()};\n"
            + " x.onerror=function(){FAIL++;one()};x.send(f)}\n"
            + "function set(t){document.getElementById('prog').textContent=t}\n"
            + "</script></body></html>";
}
