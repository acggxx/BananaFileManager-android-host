# 安卓主机端：手机自己当文件服务器

和之前那个安卓 App 是反过来的。那个 App 是**客户端**——手机连掌机，帮你在手机上看掌机的
文件；这个是把**手机当主机**：装好点一下，同一个 Wi-Fi 里的电脑、平板、另一台手机用浏览器
打开手机地址，就能浏览、上传、下载**这台手机里**的文件。

一个 APK，内置一个纯 Java 标准库写的 HTTP 服务器，不需要 Termux、不需要 root、不需要电脑。

## 装

```sh
sh android-host/build.sh          # 产出 android-host/build/BananaFileManager-2.1.1-android-host.apk
```

把 APK 传到手机上装（第一次要允许"安装未知来源应用"）。约 65 KB。

## 用

1. 打开 App，点 **授权访问全部文件** → 系统设置里打开开关（Android 11 及以上必须有这一步，
   不然只能看到 App 自己的目录）。
2. 点 **启动服务**。通知栏会出现一条"文件服务已开启"，一直挂着——切后台、锁屏都不断。
3. 界面上会列出地址，例如 `http://192.168.1.23:8080/`，点一下复制。电脑或平板在同一个
   Wi-Fi 里打开就行。

通知栏那条通知上的"停止"、或 App 里的"停止服务"都能关掉服务器。

## 网页里能做什么

- 浏览文件夹、面包屑返回、多根切换（内部存储 / SD 卡 / App 目录）
- 下载单个文件（带 Range，视频可以拖着看）
- 整个文件夹打包成 ZIP 下载（边压边发，不占手机临时空间）
- 上传文件、**上传整个文件夹**（保留目录结构，自动建子目录），带进度
- 改名、删除（文件夹连内容一起）、新建文件夹
- 跟随系统的深色 / 浅色，手机宽度下自动收起大小和时间列

## 权限

- `MANAGE_EXTERNAL_STORAGE`——读写整机存储（内部存储、SD 卡）。这是"文件管理器"类
  App 的标准做法，Google Play 上架需要单独申请，自己装不受限。
- `INTERNET` / `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE`——监听端口、列出本机地址。
- `FOREGROUND_SERVICE` (+`DATA_SYNC`)、`POST_NOTIFICATIONS`——服务常驻和那条通知。

## 安全

**没有密码。** 同一个 Wi-Fi 里任何人打开这个地址都能看、能删。它设计成家里/宿舍里临时用，
不要放到公网上，也不要在咖啡馆这种公共 Wi-Fi 里开着。公共网络里用的话，先关掉服务。

## 和掌机版 / Linux 版的区别

| | 掌机版 | Linux 版 | 这个（安卓主机端） |
|---|---|---|---|
| 跑的代码 | 118 KB Python，单文件 | 同一份 Python | Java，重写了一遍 |
| 排序 / 多选批量 / 文件搜索 / 断点续传 | 有 | 有 | **没有**（只做了最常用的浏览/上传/下载/改名/删除/ZIP） |
| HTTPS | 有（8443） | 有 | 没有，只开 8080 明文 |
| 常驻方式 | Ports 菜单 / launch.sh | systemd | 前台服务 + 通知 |

要完整的那套功能，手机装 Termux 直接跑掌机版那份 Python 更划算；这个 APK 解决的是
"不想折腾、装上就能用"。

## 代码结构

```
android-host/
  AndroidManifest.xml
  res/mipmap-*/ic_launcher.png
  src/com/banana/bfmhost/
    MainActivity.java   界面：开关、地址、根目录状态、日志
    HostService.java    前台服务 + 通知，把服务器挂住
    FileServer.java     HTTP：路由、Range、ZIP 流、上传、改名/删除/新建
    Page.java           网页（内联 HTML/CSS/JS）
    Root.java           一个根
    Roots.java          枚举内部存储 / SD 卡 / App 目录
    Net.java            本机 IPv4（Wi-Fi 优先）
  test/com/banana/bfmhost/Test.java   桌面 JVM 上跑同一份服务器
  build.sh              aapt + javac + d8 + zipalign + apksigner
```

## 构建

需要 JDK 17 和 Android SDK（build-tools 34、platform android-34），不用 Gradle：

```sh
ANDROID_SDK=/path/to/sdk JAVA_HOME=/path/to/jdk-17 sh android-host/build.sh
```

签名用的是自签密钥 `android-host/bfm-host.jks`（第一次构建自动生成，密码 `banana123456`）。
**这个文件别丢**：丢了以后新 APK 和手机上那个签名不同，得先卸载再装，App 数据（如果有）会没。
`.gitignore` 里已经把它排除了。

## 桌面验证

`test/` 里那个 `Test` 可以在电脑上把同一个 `FileServer` 跑起来（不碰 Android API）：

```sh
cd android-host
javac -encoding UTF-8 -d /tmp/out src/com/banana/bfmhost/{Root,Page,FileServer}.java \
      test/com/banana/bfmhost/Test.java
java -cp /tmp/out com.banana.bfmhost.Test /tmp/bfmshare 8090
```

然后 curl 打 `/`、`/dl`、`/zip`、`PUT /up`、`/mkdir`、`/rename`、`/del`，行为和在手机上一致。
这一版就是这么验的：列表、Range 206、中文文件名、20 MB 上传下载一致、ZIP 内容、
路径穿越返回 403。
