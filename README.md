# 安卓主机端：手机自己当文件服务器

> 独立仓库。掌机上那个 Python 版（主线 2.1.1）在 [acggxx/BananaFileManager](https://github.com/acggxx/BananaFileManager)，这里的页面就是从它那里冻结过来的。

和之前那个安卓 App 是反过来的。那个 App 是**客户端**——手机连掌机，帮你在手机上看掌机的
文件；这个是把**手机当主机**：装好点一下，同一个 Wi-Fi 里的电脑、平板、另一台手机用浏览器
打开手机地址，就能浏览、上传、下载**这台手机里**的文件。

一个 APK，内置一个纯 Java 标准库写的 HTTP 服务器，不需要 Termux、不需要 root、不需要电脑。

**网页端和主线（掌机版 2.1.1）是同一份页面**：`assets/page-zh.html` / `page-en.html` 就是
`BananaFileManager-{zh,en}/BananaFileManager.py` 里的那个 `tpl` 原样导出的（2.1.1，导出时
主线在 `0540ad1`），占位符一致，服务端接口也照着 Python 那边一一补齐，所以打开看到的列表、
排序、多选、搜索、断点续传、上传进度和掌机上没有区别。

从 2026-12 起这个仓库是**独立**的：两份页面冻结在这里，指纹记在
`tools/page-baseline.json`，构建不再去读 Python 那边的文件。上游主线（掌机版）怎么改，
这里都不会跟着漂——要跟进新页面就手动重新导出一次，顺手改基线里的来源提交。

## 装

```sh
sh build.sh                       # 产出 build/BananaFileManager-2.1.1-android-host.apk
```

把 APK 传到手机上装（第一次要允许"安装未知来源应用"）。约 125 KB（两份页面模板占了大部分）。

## 用

1. 打开 App，点 **授权访问全部文件** → 系统设置里打开开关（Android 11 及以上必须有这一步，
   不然只能看到 App 自己的目录）。
2. 点 **启动服务**。通知栏会出现一条"文件服务已开启"，一直挂着——切后台、锁屏都不断。
3. 界面上会列出地址，例如 `http://192.168.1.23:8080/`，点一下复制。电脑或平板在同一个
   Wi-Fi 里打开就行。
4. 地址下面就是**二维码**：另一台设备直接扫，不用手输 IP（点二维码也能复制地址）。
   网页里地址栏后面那个「📱 扫码连接」弹的是同一张码，由主机端 `/qr.png` 现画。

通知栏那条通知上的"停止"、或 App 里的"停止服务"都能关掉服务器。

## 扫码

二维码是自己算的（`src/com/banana/bfmhost/Qr.java`，字节模式、纠错 L、版本 1～5），
没有引第三方库，也不用联网：

- App 首页：服务起来后把第一个局域网地址画在卡片里，地址变了才重画（界面每 1.5 秒刷新，
  不会每次都解码一张图）。
- 网页：`/qr.png?u=<地址>&s=<每模块像素>`，不带 `u` 就用本机第一个地址；页面上的弹层
  把当前访问地址（`location.origin + "/"`）带上来，所以从 https 页面打开的码就是 https。
- 地址最长 106 字节（`http://` + 15 位 IP + 端口足够）；超了接口回 400，App 里就不显示码。
- 扫出来的就是页面地址，扫完直接进文件列表，没有中转页。

根目录只有 **内部存储** 和（插了卡才有的）**SD 卡**——App 自己的沙箱目录不上列表，
只有在完全没有可读的卡时才会拿它兜底。

TF 卡的路径不是靠遍历 `/storage` 猜的：那个目录是 `drwx--x---`（`everybody` 组只有进入
权限），普通 App `listFiles()` 常常直接拿到 `null`，所以老写法在多数机器上根本看不到卡。
现在改成从系统要：`getExternalFilesDirs()` 里每个卷的 app 目录往上退到卷根
（`/storage/XXXX-XXXX`），再问 `StorageManager` 的 `StorageVolume.getDirectory()`（API 30+），
最后才用遍历兜底老设备。插卡 / 拔卡后重开 App（或重进网页）根列表就更新。

## 防休眠

网页头部那个 `☕ 防休眠` 在手机上**真的有用**，不是摆设：

- 明文 http 地址不是安全上下文，浏览器不给页面 Wake Lock，所以主线页面在 http 下点开关
  只会显示「受限」——对掌机 / 电脑访问手机这个场景就是废的。
- 这个 App 把它落到主机端：页面补丁把开关发到 `/awake`，手机自己拿
  `PARTIAL_WAKE_LOCK`（CPU 不睡，屏幕照常关）+ `WifiLock`（Wi-Fi 不被省电掐掉），
  所以关屏、切后台服务都还在跑。
- 页面每 60 秒续一次心跳；10 分钟没有上传 / 文件操作，页面会自己关，服务端另外有
  12 分钟空闲兜底和 30 分钟的锁超时，忘了关也不会一直耗电。
- 浏览器自己支持 Wake Lock（https 或 localhost）时，访问端屏幕也一起保持常亮，
  两边都保。

`assets/page-*.html` 仍然和主线 2.1.1 **逐字节一致**（`tools/check-pages.py` 验指纹），
补丁是渲染时在 `</body>` 前注入的，不改模板。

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
- **横屏自动换电脑版**：横着拿（窄边 ≤560px）时不再用卡片，一屏一行一个文件，
  带表头可按名称 / 大小 / 时间排序，底部那排大按钮换成页面里的上传条；
  竖屏、平板、电脑窗口仍是原来的样子。分享地址块挪到列表下面，屏幕矮也不占地方。

## 横屏的电脑版

掌机 / 手机横过来时，760px 以下的卡片样式一屏只能塞四五个文件，所以渲染时多注入一段
`@media (max-width:760px) and (orientation:landscape) and (max-height:560px)`：
把 `main>table` 从卡片改回表格（`thead` 回来、`tr` 变 `table-row`、操作列回到最右），
隐藏 `#mbar`、把 `.upbtns` 放回页面（不然横屏没地方上传），工具栏收到桌面尺寸，
分享地址块 `order:9` 挪到最下面。**没有改视口**——宽度设成 `width=880` 会横向滚动
（真机试过），缩字更糟。`assets/page-*.html` 仍是原样，`tools/check-pages.py` 照旧通过。

## 权限

- `MANAGE_EXTERNAL_STORAGE`——读写整机存储（内部存储、SD 卡）。这是"文件管理器"类
  App 的标准做法，Google Play 上架需要单独申请，自己装不受限。
- `INTERNET` / `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE`——监听端口、列出本机地址。
- `WAKE_LOCK`——网页上的「☕ 防休眠」：CPU 不睡 + Wi-Fi 高性能锁（见上面那节）。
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
AndroidManifest.xml
build.sh                        aapt + javac + d8 + zipalign + apksigner
res/values/strings.xml          英文（默认）
res/values-zh/strings.xml       中文
assets/page-zh.html             网页模板（= 主线 zh 的 tpl，冻结）
assets/page-en.html             网页模板（= 主线 en 的 tpl，冻结）
src/com/banana/bfmhost/
  MainActivity.java   界面：开关、地址、根目录状态、日志、语言选择
  HostService.java    前台服务 + 通知，把服务器挂住，加载页面模板
  FileServer.java     HTTP：/ /dl /dlzip /ls /search /mk /rn /del /cp /mv
                      /upstart /upchunk /upart /updrop /awake /qr.png（Range、流式 ZIP）
  Qr.java             纯 Java 二维码（矩阵 + PNG），不依赖 Android，桌面可测
  Page.java           把模板里的占位符填上（根、面包屑、行、分享地址 + 扫码入口），
                      渲染时注入 /awake 补丁和扫码弹层（模板本身保持不改）
  Lang.java           auto / zh / en，覆盖 configuration 让资源跟着变
  Root.java           一个根
  Roots.java          内部存储 / SD 卡（从 StorageManager 要卷，不遍历 /storage）
  Awake.java          网页「防休眠」的主机端实现：CPU + Wi-Fi 锁，空闲自动放
  Net.java            本机 IPv4（Wi-Fi 优先）
tools/check-pages.py            核对两份页面没被改动（指纹在 page-baseline.json）
tools/page-baseline.json        页面指纹 + 来源提交
test/com/banana/bfmhost/Test.java   桌面 JVM 上跑同一份服务器
```


## 页面校验

页面在这个仓库里是冻结件（2.1.1 的原样导出），指纹写在 `tools/page-baseline.json`
（sha256 + 字节数 + 占位符清单 + 来源提交）。跑一下就知道有没有被顺手改动：

```sh
python tools/check-pages.py
# 一致: assets/page-en.html  (70414 字节, 80cd1e0ac5d7)
# 一致: assets/page-zh.html  (70886 字节, 4ececcd5d1e4)
```

有意改动（比如从上游重新导出新版页面）之后，把基线里的 `source.commit` 改成那份
Python 的提交，再跑 `python tools/check-pages.py --update` 认下来。

## 构建

需要 JDK 17 和 Android SDK（build-tools 34、platform android-34），不用 Gradle：

```sh
ANDROID_SDK=/path/to/sdk JAVA_HOME=/path/to/jdk-17 sh build.sh
```

签名用的是自签密钥 `bfm-host.jks`（第一次构建自动生成，密码 `banana123456`）。
**这个文件别丢**：丢了以后新 APK 和手机上那个签名不同，得先卸载再装，App 数据（如果有）会没。
`.gitignore` 里已经把它排除了。

## 桌面验证

`test/` 里那个 `Test` 可以在电脑上把同一个 `FileServer` 跑起来（不碰 Android API）：

```sh
javac -encoding UTF-8 -d /tmp/out src/com/banana/bfmhost/{Root,Qr,Page,FileServer}.java \
      test/com/banana/bfmhost/Test.java
java -cp /tmp/out com.banana.bfmhost.Test /tmp/bfmshare 8090 zh   # 端口、zh 或 en 自己换
```

然后 curl 打 `/`、`/dl`、`/dlzip`、`/ls`、`/search`、`/mk`、`/rn`、`/del`、`/cp`、`/mv`、
`/upstart` + `/upchunk`、`/upart`、`/updrop`、`/qr.png`，行为和在手机上一致。

这一版在桌面验过的：中文 / 英文两套页面渲染（无另一种语言的残留）、目录与子目录、
`/ls` 快照、递归搜索、建/改/删/复制（重名自动加序号）/移动、Range 206、
目录流式 ZIP、多选 ZIP（UTF-8 文件名）、分片上传（4 + 6 字节拼回 10 字节原文件）、
断点查询、路径穿越（`../`）403。
