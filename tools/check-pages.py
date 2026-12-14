#!/usr/bin/env python3
"""确认 assets/page-*.html 还是 Python 里那份 tpl 的原样导出。

页面只有一份源头（BananaFileManager-{zh,en}/BananaFileManager.py 的 tpl）。
这个脚本把两边的字符串比对一下，改完主线忘了重新导出就会报「漂移」。

    python android-host/tools/check-pages.py
"""

import ast
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))

PAIRS = [
    ("BananaFileManager-zh/BananaFileManager.py", "android-host/assets/page-zh.html"),
    ("BananaFileManager-en/BananaFileManager.py", "android-host/assets/page-en.html"),
]


def tpl_of(path):
    with open(path, encoding="utf-8") as f:
        tree = ast.parse(f.read())
    for node in ast.walk(tree):
        if isinstance(node, ast.Assign):
            for target in node.targets:
                if isinstance(target, ast.Name) and target.id == "tpl":
                    return ast.literal_eval(node.value)
    return None


def main():
    bad = 0
    for py_rel, html_rel in PAIRS:
        py = os.path.join(ROOT, py_rel)
        html = os.path.join(ROOT, html_rel)
        if not os.path.isfile(py):
            print("缺文件: %s" % py_rel)
            bad = 1
            continue
        if not os.path.isfile(html):
            print("缺文件: %s" % html_rel)
            bad = 1
            continue
        want = tpl_of(py)
        if want is None:
            print("找不到 tpl: %s" % py_rel)
            bad = 1
            continue
        with open(html, encoding="utf-8") as f:
            got = f.read()
        if want == got:
            print("一致: %s  (%d 字节)" % (html_rel, len(got.encode("utf-8"))))
            continue
        bad = 1
        print("漂移: %s  (Python %d 字节 / 页面 %d 字节)"
              % (html_rel, len(want.encode("utf-8")), len(got.encode("utf-8"))))
        a = want.splitlines()
        b = got.splitlines()
        for i in range(min(len(a), len(b))):
            if a[i] != b[i]:
                print("  第一处不同在第 %d 行：" % (i + 1))
                print("    py  : %s" % a[i][:100])
                print("    page: %s" % b[i][:100])
                break
        else:
            print("  行数不同：py %d 行 / page %d 行" % (len(a), len(b)))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
