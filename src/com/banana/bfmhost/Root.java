package com.banana.bfmhost;

import java.io.File;

/** 一个对外暴露的根：key 只出现在 URL 里，label 给人看。 */
final class Root {
    final String key;
    final String label;
    final File dir;

    Root(String key, String label, File dir) {
        this.key = key;
        this.label = label;
        this.dir = dir;
    }
}
