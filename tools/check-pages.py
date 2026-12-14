#!/usr/bin/env python3
"""确认 assets/page-*.html 还是 2.1.1 那份页面的原样副本。

这个仓库是独立出去的：页面模板不再在构建时从 Python 那边读，而是两份冻结的
HTML（assets/page-zh.html / page-en.html）。它们的指纹记在
tools/page-baseline.json 里——上游仓库怎么改都不会影响这里，但本地也不该
悄悄改动了这两份文件。

    python tools/check-pages.py            # 核对
    python tools/check-pages.py --update   # 认下当前两份文件，重写指纹

真要从上游重新导出时：把 Python 里的 tpl 原样写进 assets/，把
page-baseline.json 的 source.commit 改成那份 Python 的提交，再跑 --update。
"""

import hashlib
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
BASELINE = os.path.join(HERE, "page-baseline.json")
PLACEHOLDER = re.compile(r"@@[A-Z0-9]+@@")


def load():
    with open(BASELINE, encoding="utf-8") as f:
        return json.load(f)


def digest(path):
    with open(path, "rb") as f:
        data = f.read()
    return hashlib.sha256(data).hexdigest(), data


def main(argv):
    write = "--update" in argv
    base = load()
    want_placeholders = set(base.get("placeholders") or [])
    pages = base.get("pages") or {}

    bad = 0
    updated = {}
    for rel in sorted(pages):
        path = os.path.join(ROOT, rel)
        if not os.path.isfile(path):
            print("缺文件: %s" % rel)
            bad = 1
            continue

        sha, data = digest(path)
        text = data.decode("utf-8", "replace")
        found = set(PLACEHOLDER.findall(text))
        entry = pages[rel]
        updated[rel] = {"sha256": sha, "bytes": len(data)}

        if want_placeholders and found != want_placeholders:
            bad = 1
            print("占位符不对: %s" % rel)
            print("  多出来: %s" % (sorted(found - want_placeholders) or "无"))
            print("  少了  : %s" % (sorted(want_placeholders - found) or "无"))
            continue

        if sha == entry.get("sha256") and len(data) == entry.get("bytes"):
            print("一致: %s  (%d 字节, %s)" % (rel, len(data), sha[:12]))
            continue

        bad = 1
        print("改动过: %s" % rel)
        print("  基线: %d 字节 %s" % (entry.get("bytes", -1), str(entry.get("sha256"))[:12]))
        print("  现在: %d 字节 %s" % (len(data), sha[:12]))

    if write:
        base["pages"] = updated
        with open(BASELINE, "w", encoding="utf-8", newline="\n") as f:
            json.dump(base, f, ensure_ascii=False, indent=2)
            f.write("\n")
        print("已重写 tools/page-baseline.json")
        src = base.get("source") or {}
        if not src.get("commit"):
            print("提醒: source.commit 还是空的，记得填上这份页面来自哪个提交")
        return 0

    if bad:
        print("页面和基线对不上。确认是有意改动后跑: python tools/check-pages.py --update")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
