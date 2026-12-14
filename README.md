# 安卓主机端：手机自己当文件服务器

和之前那个安卓 App 是反过来的。那个 App 是**客户端**——手机连掌机，帮你在手机上看掌机的
文件；这个是把**手机当主机**：装好点一下，同一个 Wi-Fi 里的电脑、平板、另一台手机用浏览器
打开手机地址，就能浏览、上传、下载**这台手机里**的文件。

一个 APK，内置一个纯 Java 标准库写的 HTTP 服务器，不需要 Termux、不需要 root、不需要电脑。

**网页端和主线（掌机版 2.1.1）是同一份页面**：`assets/page-zh.html` / `page-en.html` 就是
`BananaFileManager-{zh,en}/BananaFileManager.py` 里的那个 `tpl` 原样导出的，占位符一致，
服务端接口也照着 Python 那边一一补齐，所以打开看到的列表、排序、多选、搜索、断点续传、
上传进度和掌机上没有区别。

## 装

```sh
sh android-host/build.sh          # 产出 android-host/build/BananaFileManager-2.1.1-android-host.apk
```

把 APK 传到手机上装（第一次要允许"安装未知来源应用"）。约 125 KB（两份页面模板占了大部分）。

## 用

1. 打开 App，点 **授权访问全部文件** → 系统设置里打开开关（Android 11 及以上必须有这一步，
   不然只能看到 App 自己的目录）。
2. 点 **启动服务**。通知栏会出现一条"文件服务已开启"，一直挂着——切后台、锁屏都不断。
3. 界面上会列出地址，例如 `http://192.168.1.23:8080/`，点一下复制。电脑或平板在同一个
   Wi-Fi 里打开就行。

通知栏那条通知上的"停止"、或 App 里的"停止服务"都能关掉服务器。

根目录只有 **内部存储** 和（插了卡才有的）**SD 卡**——App 自己的沙箱目录不上列表，
只有在完全没有可读的卡时才会拿它兜底。

## 语言

中文和英文都在同一个 APK 里，默认**跟随系统**（系统是中文就中文，其它英文）。
App 右上角那个 `🌐 中文 / English` 可以手动切：打开后选「跟随系统 / 中文 / English」。

切完 App 界面立刻重建，**网页端也跟着换**（服务会用对应语言重新生成页面）——
不会出现中文壳子里嵌一堆英文按钮的事。两套页面的文案在 `assets/page-*.html`，
列表行里的「复制 / 移动 / 下载 / 重命名 / 删除」和错误提示也一起跟着走。

## 网页里能做什么

和掌机版一样：

- 浏览文件夹、面包屑、多根切换、**按名称 / 大小 / 时间排序**（文件夹永远在前）
- 下载单个文件（带 Range，视频可以拖着看）、**整个文件夹流式打 ZIP**
- **勾选多项**一次打包 ZIP / 复制 / 移动 / 删除
- 上传文件、**上传整个文件夹**（保留目录结构）、**分片上传 + 断点续传**（`.part` 续传）
- 新文件夹、改名、删除（文件夹连内容一起）、机内复制 / 移动（数据不过浏览器）
- **文件名搜索**（递归子目录，可切"整张卡"）
- 跟随系统的深色 / 浅色，手机宽度下自动变成卡片列表 + 底部工具条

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
| 网页 | 主线那份 | 主线那份 | **同一份**（两份语言模板） |
| 页面功能 | 全套 | 全套 | 全套（接口逐条对齐） |
| HTTPS | 有（8443） | 有 | 没有，只开 8080 明文 |
| 常驻方式 | Ports 菜单 / launch.sh | systemd | 前台服务 + 通知 |

## 代码结构

```
android-host/
  AndroidManifest.xml
  res/values/strings.xml        英文（默认）
  res/values-zh/strings.xml     中文
  assets/page-zh.html           网页模板（= 主线 zh 的 tpl）
  assets/page-en.html           网页模板（= 主线 en 的 tpl）
  src/com/banana/bfmhost/
    MainActivity.java   界面：开关、地址、根目录状态、日志、语言选择
    HostService.java    前台服务 + 通知，把服务器挂住，加载页面模板
    FileServer.java     HTTP：/ /dl /dlzip /ls /search /mk /rn /del /cp /mv
                        /upstart /upchunk /upart /updrop（Range、流式 ZIP）
    Page.java           把模板里的占位符填上（根、面包屑、行、分享地址）
    Lang.java           auto / zh / en，覆盖 configuration 让资源跟着变
    Root.java           一个根
    Roots.java          内部存储 / SD 卡（App 目录只在没有别的根时兜底）
    Net.java            本机 IPv4（Wi-Fi 优先）
  tools/check-pages.py  确认 assets 里的页面和 Python 里的 tpl 没有漂移
  test/com/banana/bfmhost/Test.java   桌面 JVM 上跑同一份服务器
  build.sh              aapt + javac + d8 + zipalign + apksigner
```

## 页面同源校验

页面只有一份源头（Python 那边），这边是导出件。改完主线页面要重新导出，或者跑一下：

```sh
python android-host/tools/check-pages.py
# 一致: android-host/assets/page-zh.html
# 一致: android-host/assets/page-en.html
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
java -cp /tmp/out com.banana.bfmhost.Test /tmp/bfmshare 8090 zh   # 端口、zh 或 en 自己换
```

然后 curl 打 `/`、`/dl`、`/dlzip`、`/ls`、`/search`、`/mk`、`/rn`、`/del`、`/cp`、`/mv`、
`/upstart` + `/upchunk`、`/upart`、`/updrop`，行为和在手机上一致。

这一版在桌面验过的：中文 / 英文两套页面渲染（无另一种语言的残留）、目录与子目录、
`/ls` 快照、递归搜索、建/改/删/复制（重名自动加序号）/移动、Range 206、
目录流式 ZIP、多选 ZIP（UTF-8 文件名）、分片上传（4 + 6 字节拼回 10 字节原文件）、
断点查询、路径穿越（`../`）403。
