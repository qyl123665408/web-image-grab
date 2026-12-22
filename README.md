# 网页抓图（WebImageGrab）

安卓手机 / 安卓平板上的网页图片批量抓取工具：内置浏览器打开网页，一键列出本页所有图片，勾选后批量下载到相册。纯本地运行，不联网上传任何数据；零第三方依赖，只用了 Android 框架自带 API。

> Android image scraper: open any page in the built-in WebView, list every image on it (lazy-load / srcset / CSS background / blob / data URI), pick what you want, and batch-download to your gallery. Download tasks are tracked in SQLite with progress, auto-retry and resume; also supports in-app verified self-update. No third-party libraries, no telemetry.

**当前版本：v1.2.0**（versionCode 6）

## 下载安装

- 最新安装包：**`apk/WebImageGrab-v1.2.0.apk`**（历史版本 `apk/WebImageGrab-v1.1.3.apk`、`v1.1.2`、`v1.1.1`、`v1.0`）
- 传到手机/平板点开安装；首次安装按提示允许「安装未知来源应用」。
- 支持 Android 8.0 及以上（minSdk 26），targetSdk 34，安装包约 69 KB。

> ⚠️ v1.0 与 v1.1+ 签名证书不同：如果你装过 v1.0，需要先卸载旧版再手动装 v1.2.0。从 v1.1 起签名密钥固定保存在 `keystore/`，之后所有版本都可用应用内更新直接覆盖安装。

## 文档

- [docs/软件功能说明.md](docs/软件功能说明.md)：面向使用者的完整功能说明（界面、抓图、下载任务、自动更新、权限、已知限制、版本历史）
- [docs/代码说明.md](docs/代码说明.md)：面向开发者的代码结构与实现说明（模块划分、构建流程、数据库、下载调度、安全设计、发版清单）

## 功能

- **内置浏览器**：顶部地址栏输入网址或搜索词；需要登录才能看的网站直接在这里登录即可。
- **抓取图片**：点击后网格展示当前页全部图片，支持点选、全选 / 取消全选、批量下载。
  - 覆盖范围：`<img>`、`srcset`、常见懒加载属性（`data-src` / `data-original` 等）、`<picture><source>`、CSS 背景图、网络层已加载的图片资源（`performance.getEntriesByType('resource')`）、`blob:`（转为 dataURL，单张 8 秒超时跳过）与 `data:` 图片。
- **自动滚动**：瀑布流 / 无限滚动页面自动向下滚动触发图片加载，滚到底自动停下，最多 80 次。
- **下载任务面板（v1.2.0 新增）**：底部「下载任务」入口，展示当前批次的已保存/总数、百分比进度、下载中/等待中/失败数量，以及每张图片的大小、已下载字节或失败原因；支持「仅重试失败项」「查看已完成」「历史批次」，可收起面板继续浏览网页。
- **可靠的批量下载（v1.2.0）**：
  - 普通图片走系统 DownloadManager（后台继续，直接保存到相册）；目标地址带登录 Cookie 的图片走应用内流式下载；`data:` / `blob:` 内嵌图片后台分块解码保存；
  - 任务状态持久化到 SQLite，退出重开自动恢复：系统下载完成但 App 没来得及记录的会自动补记为成功，已成功的不重复下载；
  - 网络超时、连接中断、5xx 等临时失败自动重试：首次失败等 2 秒、再失败等 8 秒，最多额外重试 2 次；401/403、404、存储空间不足会给出明确提示；
  - Cookie 只发给目标图片所在域名，跨域重定向不携带上一跳 Cookie。
- **防盗链处理**：下载与预览都带上页面 `Referer`、目标域名 `Cookie` 与浏览器 UA。
- **保存位置**：系统相册 / `Pictures/WebImageCatcher` 文件夹，全程原样保存，不压缩、不缩放、不重新编码。
- **自动检查更新**：
  - 每次启动后静默请求 `update.json`：同时查询 jsDelivr gcore / fastly / cdn 与 GitHub raw 四条线路，取 `versionCode` 最高的一份；
  - 点「立即更新」→ 系统 DownloadManager 下载 APK（带通知，失败自动换备选地址）→ 安装前校验 SHA-256、包名、版本号与签名证书 → 拉起系统安装界面；
  - 首次会跳到「允许安装未知应用」设置页，允许后返回自动继续安装；
  - 底部「检查更新」按钮可随时手动检查，有新版时显示 `有新版 vX.Y`。
- **预览优化（v1.2.0）**：缩略图内存缓存按最大堆内存的 1/8（上限 32 MiB）限制，2 线程加载、同地址共享请求、大图先流式落盘再采样解码（不再有 8MB 截断），快速滑动自动取消不可见且未开始的任务。
- **不抓的情况**：Canvas 实时绘制内容、视频画面、需要付费才加载的超清原图。

## 使用步骤

1. 打开 App，顶部输入网址（或搜索词）→ 点「前往」。
2. 图片往下滑才出来的页面：先点底部「自动滚动」。
3. 点底部「抓取图片」→ 网格里点图片切换选中 → 点「下载 (N)」→ 下载任务面板自动打开。
4. 面板可点「收起」继续浏览网页，或点底部「下载任务」再次查看进度；失败项点「仅重试失败项」。
5. 到相册的 `WebImageCatcher` 相册查看下载结果。

## 仓库结构

```
apk/
  WebImageGrab-v1.2.0.apk      最新安装包
  WebImageGrab-v1.1.3.apk      及更早的历史版本
docs/
  软件功能说明.md              面向使用者的功能文档
  代码说明.md                  面向开发者的代码文档
update.json                   应用内更新清单（含 apkSha256，App 启动时读取）
README.md
LICENSE                       MIT
source/
  AndroidManifest.xml
  assets/scan.js              页面图片采集脚本（注入 WebView 执行，结果写入临时全局变量供原生读取）
  res/drawable/ic_launcher.png
  src/com/doubao/imagegrab/
    MainActivity.java         界面与交互（浏览器、选择面板、下载面板）
    ImageScanner.java         注入 scan.js、轮询读取扫描结果
    ThumbnailLoader.java      预览加载、内存缓存、任务去重与取消
    ImageItem.java            图片数据模型
    DownloadController.java   下载调度、状态轮询、失败重试、恢复
    DownloadStore.java        SQLite 任务记录
    ImageSaver.java           原始字节写入相册（MediaStore / 文件）与空间检查
    UpdateManager.java        检查更新、下载、安装前校验与安装
    ApkProvider.java          更新包分享给系统安装器的只读 ContentProvider
    Util.java                 MIME/文件名/大小格式化/SHA-256 等工具
  build.ps1                   无 Gradle 编译脚本（aapt2 + javac + d8 + zipalign + apksigner）
keystore/
  imagegrab-release.jks       签名密钥（.gitignore 忽略，绝不提交；丢了就无法覆盖升级）
  keystore.properties         本地签名口令配置（.gitignore 忽略，绝不提交）
```

## 发版 / 自动更新流程

App 只认 `update.json`，发新版按以下步骤（详细说明见 [docs/代码说明.md](docs/代码说明.md) 第 8 节）：

1. 改 `source/AndroidManifest.xml` 里的 `versionCode`（+1）和 `versionName`。
2. 确认本机 `keystore/imagegrab-release.jks` 与 `keystore/keystore.properties` 存在（`storePassword` / `keyPassword` / `keyAlias`，模板见 `docs/代码说明.md`），然后运行 `source/build.ps1`；缺少密钥或配置时脚本会直接终止。
3. 把 `out/WebImageGrab.apk` 复制为 `apk/WebImageGrab-v<新版本>.apk`（新文件名，不覆盖旧文件）。
4. 计算新 APK 的 SHA-256，更新 `update.json`：

```json
{
  "versionCode": 7,
  "versionName": "1.2.1",
  "apkUrls": [
    "https://gcore.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.2.1.apk",
    "https://fastly.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.2.1.apk",
    "https://cdn.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.2.1.apk",
    "https://raw.githubusercontent.com/qyl123665408/web-image-grab/main/apk/WebImageGrab-v1.2.1.apk"
  ],
  "apkUrl": "……（兼容旧版，等于 apkUrls[0]）",
  "apkUrlFallback": "……（兼容旧版，等于 apkUrls[1]）",
  "apkSha256": "新 APK 的 SHA-256（小写十六进制）",
  "notes": "这一版改了什么，会显示在更新弹窗里"
}
```

5. `git add / commit / push`。
6. 在 GitHub 创建与 `versionName` 同名的 Release（如 `v1.2.1`），上传新版 `update.json` 和 `apk/WebImageGrab-v1.2.1.apk` 两个附件。老版本 App 下次启动（或点「检查更新」）就会看到新版本。

说明：

- `update.json` 和 `apkUrls` 都配置了多条线路：App 读清单时同时请求 gcore / fastly / cdn / raw，取版本号最高的一份；下载 APK 失败自动切换到下一个地址（兼容旧字段 `apkUrl` / `apkUrlFallback`）。
- 清单地址用的是 jsDelivr 的 `@latest`（解析到最新 GitHub Release 标签），**所以每次发版除了 push，还必须到 GitHub 建 Release 并把 `update.json` 附在 Release 里**——否则 `@latest` 仍指向旧标签。`apkUrls` 仍用 `@main` + 每版独立文件名（新文件名没有历史缓存，能立刻下载）。
- 必须用同一个 `keystore/imagegrab-release.jks` 签名，否则系统会拒绝覆盖安装。
- 每个版本请使用独立的 APK 文件名（如 `WebImageGrab-v1.2.1.apk`），不要覆盖旧文件：jsDelivr 会按路径缓存 `@main` 内容，覆盖同名文件会在一段时间内下载到旧包。
- v1.2.0 起 App 安装更新包前会校验 `apkSha256` 与签名证书，务必填写正确的摘要，否则更新会被判定为校验失败并删除更新包。

## 自己改代码 / 重新编译

本项目不依赖 Gradle 和 AndroidX，方便随手改随手编。Windows 下：

1. 安装 JDK 17+ 和 Android SDK 包：`platforms;android-35`、`build-tools;35.0.1`。
2. 打开 `source/build.ps1`，把顶部 `$sdk`、`$jdk` 改成你本机的路径。
3. 在 `keystore/` 下放置 `imagegrab-release.jks` 和 `keystore.properties`（模板见 `docs/代码说明.md`）。
4. 运行 `powershell -ExecutionPolicy Bypass -File source/build.ps1`，产物在 `out/WebImageGrab.apk`。

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 打开网页、下载图片、检查更新 |
| `REQUEST_INSTALL_PACKAGES` | 下载完更新包后拉起系统安装界面 |
| `WRITE_EXTERNAL_STORAGE`（仅 Android 9 及以下） | 保存图片到相册目录 |

## 更新记录

- **v1.2.0**：批量下载与稳定性优化——下载任务面板（总进度、分项计数、失败原因、历史批次）；下载流程重构为 DownloadManager / 应用内流式下载 / 内嵌图片后台解码三类，SQLite 持久化任务并支持重开恢复；网络类失败按 2s→8s 自动重试最多 2 次，支持仅重试失败项；Cookie 按目标域名获取且跨域重定向不沿用；预览缓存与加载内存优化（堆 1/8 上限 32MiB、2 线程、流式落盘采样、同址去重、取消不可见任务）；移除 JS 原生接口改为主动读取扫描结果；更新包安装前校验 SHA-256/包名/版本号/签名证书；签名口令改为本地未跟踪配置。
- **v1.1.3**：更新清单地址从 `@main` 改为 jsDelivr `@latest`（最新 Release 标签），避开 `@main` 缓存长时间不刷新；同步创建 GitHub Release。
- **v1.1.2**：检查更新改为 4 条线路并发查询、取版本号最高的一份，修复单线缓存滞后漏掉新版。
- **v1.1.1**：每版 APK 使用独立文件名，规避 jsDelivr 同名文件缓存旧包；检查更新与下载多线路自动切换。
- **v1.1**：新增启动自动检查更新 + 底部「检查更新」按钮；应用内下载更新包并拉起安装；`update.json` 清单与 `keystore/` 固定签名密钥；构建脚本改为相对路径。
- **v1.0**：首个版本，内置浏览器 + 一键抓图 + 自动滚动 + 批量下载。

## 路线图（TODO）

- [x] 应用内自动检测更新（v1.1）
- [x] 下载任务面板、进度统计、失败自动重试、后台恢复、预览内存优化、安全修复（v1.2.0）
- [ ] 高清候选选择：`srcset` 尺寸/像素密度正确解析（含带逗号 URL）、同组多尺寸默认选最大、分辨率/格式显示、长按大图预览（v1.2.1）
- [ ] 再次抓取保留已勾选状态、标记已下载 / 选择未下载、按宽高与格式筛选、平板多列自适应（v1.2.1）
- [ ] 动态滚动（边滚边收集、三次稳定检测）、增量抓取、扫描结果分批返回、页面跳转丢弃旧结果（v1.2.2）
- [ ] 导出图片列表（txt / json）
- [ ] 外部分享入口（分享链接到网页抓图）
- [ ] 可选：m3u8 / 视频资源嗅探
- [ ] 国际化（English UI）

## 免责声明

请遵守目标网站的 robots.txt、服务条款与版权声明，仅用于个人学习与资料整理，不要用于侵权或对目标站点造成压力。

## License

[MIT](LICENSE)