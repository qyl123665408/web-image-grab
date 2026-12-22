# 网页抓图（WebImageGrab）

安卓手机 / 安卓平板上的网页图片批量抓取工具：内置浏览器打开网页，一键列出本页所有图片，自由排序、批量勾选、自定义命名，再按需「批量保存到相册」或「打包 ZIP」（默认先存软件内，也可选直接保存到相册/系统）。纯本地运行，不上传任何数据；零第三方依赖，只用了 Android 框架自带 API。

> Android image scraper: open any page in the built-in WebView, list every image on it (lazy-load / srcset / CSS background / blob / data URI), reorder and select in bulk, then save to gallery with custom names or export a ZIP. Tasks are tracked in SQLite with progress, auto-retry and resume; also supports in-app verified self-update. No third-party libraries, no telemetry.

**当前版本：v1.5.0**（versionCode 9）

## 下载安装

- 最新安装包：**`apk/WebImageGrab-v1.5.0.apk`**（历史版本 `apk/WebImageGrab-v1.4.0.apk`、`v1.3.0`、`v1.2.0`、`v1.1.3`、`v1.1.2`、`v1.1.1`、`v1.0`）
- 传到手机/平板点开安装；首次安装按提示允许「安装未知来源应用」。
- 支持 Android 8.0 及以上（minSdk 26），targetSdk 34，安装包约 121 KB。

> ⚠️ v1.0 与 v1.1+ 签名证书不同：如果你装过 v1.0，需要先卸载旧版再手动装新版。从 v1.1 起签名密钥固定保存在 `keystore/`，之后所有版本都可用应用内更新直接覆盖安装（数据库增量升级，保留历史下载记录）。

## 文档

- [docs/软件功能说明.md](docs/软件功能说明.md)：面向使用者的完整功能说明（界面、抓图、排序、命名、相册与 ZIP 软件内压缩包、下载任务、自动更新、权限、已知限制、版本历史）
- [docs/代码说明.md](docs/代码说明.md)：面向开发者的代码结构与实现说明（模块划分、构建流程、数据库、下载与 ZIP 打包调度、软件内压缩包与只读共享 Provider、安全设计、发版清单）

## 功能

- **内置浏览器**：顶部地址栏输入网址或搜索词；需要登录才能看的网站直接在这里登录即可。
- **浏览记录与书签收藏（v1.4.0）**：
  - 地址栏下方固定工具栏：`☆ 收藏本页` / `书签` / `浏览记录`；
  - 打开 `http` / `https` 网页自动记录浏览历史，按 URL 去重、累加访问次数并更新时间，最多保留最近 1000 条；
  - 一键收藏 / 取消收藏当前页（已收藏显示 `★ 已收藏`，金色高亮），网页标题异步到达后自动同步书签与历史标题；
  - 「书签」「浏览记录」面板支持点击条目重新打开、单条删除、清空全部（二次确认），按返回键或「关闭」收起；
  - 数据保存在应用私有 SQLite（`browser.db`），不上传、不新增权限，卸载应用时一并清除。
- **抓取图片**：覆盖 `<img>`、`srcset` 候选、常见懒加载属性、`<picture><source>`、CSS 背景图、网络层已加载资源、`blob:` 与 `data:` 内嵌图片；内嵌图片的异步处理不会再打乱网页原始顺序。
- **自动滚动**：瀑布流 / 无限滚动页面自动向下滚动触发图片加载，滚到底自动停下，最多 80 次。
- **自定义排序（v1.3.0）**：
  - 网页顺序（默认）/ 点选顺序（按点击先后编号）/ 自定义顺序；
  - 整体倒序、已选置顶、已选置底、已选移动到指定位置（保持组内相对顺序）、撤销、恢复原始顺序；
  - 底部「已选排序」里按住 `≡` 拖动调整顺序，支持倒序、置顶、置底、撤销、恢复原始；
  - 选中图片在网格左上角实时显示编号（001、002…），取消选中自动补齐序号；网格同步显示分辨率。
- **批量选择（v1.3.0）**：全选 / 取消全选、反选、区间选择（如第 10～50 张）、按序号表达式选择（如 `1-10,15,20-35`）、仅显示已选图片、清空选择；同一页面再次抓取自动保留选择状态与自定义顺序。
- **两种保存方式（v1.3.0，v1.5.0 优化 ZIP）**：
  - **保存到相册**：弹窗自定义名称（默认网页标题）、起始编号与文件名预览，按确认后的顺序保存为 `名称_001.jpg` 等独立文件到 `Pictures/WebImageCatcher`；遇到同名文件会提示更改名称或自动为整批名称追加编号，绝不覆盖；
  - **打包 ZIP**：默认「存到软件内（推荐）」，打包到应用私有目录 `files/exports/`，不写入相册、不新增权限；也可在命名弹窗选「直接保存到相册/系统…」继续走系统文件选择器另存。按确认顺序流式打包（UTF-8 中文文件名，Android / Windows 均可正常解压）；同名时自动追加 `_2`、`_3`，不覆盖旧包；取消或失败自动清理暂存文件与未完成压缩包。
  - 两种方式都只搬运原始字节，不缩放、不重新编码；支持 JPG / PNG / WebP / GIF / BMP / AVIF / SVG 等原始扩展名。
- **软件内压缩包（v1.5.0）**：
  - 底部新增「压缩包」入口，列出保存在软件内的 ZIP：文件名、图片数量、大小、打包时间；
  - 每个压缩包可「存相册」（另存到相册/系统所选位置）、「分享给其他应用」或删除软件内副本；删除不影响已另存到系统/相册的文件；
  - 为后续外部软件接口预留只读共享能力：其他应用通过 `content://com.doubao.imagegrab.files/exports/<文件名>`（临时 URI 授权）即可读取软件内 ZIP；后续可继续扩展图片与 ZIP 的对外导出协议。
- **下载任务面板**：底部「下载任务」入口，`[相册]` / `[ZIP]` 类型标识，当前批次进度、每张图片的大小或失败原因；顶部汇总其他进行中 / 待处理任务；支持「仅重试失败项」「继续导出」「重试打包」「取消任务」「查看已完成」「历史批次」。
- **可靠的批量下载与 ZIP 导出**：
  - 相册任务：普通图片走系统 DownloadManager（后台继续，不携带 Cookie）；目标地址带登录 Cookie 的图片走应用内流式下载；`data:` / `blob:` 内嵌图片后台分块解码；每次内嵌数据暂存到私有目录；
  - ZIP 任务：全部由应用内流式下载到私有暂存区（支持带登录凭据的图片，重定向每跳按新地址取 Cookie，不跨域沿用），全部就绪后按序号流式写入目标 ZIP（软件内默认路径或用户选择的 SAF 位置）；
  - 网络超时、连接中断、5xx 等临时失败自动重试：首次失败等 2 秒、再失败等 8 秒，最多额外重试 2 次；重试保留原始文件名与序号；
  - ZIP 下载有失败项时：可重试失败项（保留原序号），或确认跳过失败图片、仅打包成功项并重新连续编号；
  - 存储空间不足：相册任务直接失败并提示；ZIP 任务暂停整批，清理空间后可「继续导出」；取消 ZIP 任务会清理暂存与未完成压缩包；
  - 任务持久化到 SQLite，退出重开自动恢复批次、名称、顺序与完成状态，已成功的不重复下载。
- **防盗链处理**：下载与预览都带上页面 `Referer`、目标域名 `Cookie` 与浏览器 UA。
- **自动检查更新**：
  - 每次启动后静默请求 `update.json`：同时查询 jsDelivr gcore / fastly / cdn 与 GitHub raw 四条线路，取 `versionCode` 最高的一份；
  - 点「立即更新」→ 系统 DownloadManager 下载 APK（带通知，失败自动换备选地址）→ 安装前校验 SHA-256、包名、版本号与签名证书 → 拉起系统安装界面；
  - 底部「检查更新」按钮可随时手动检查，有新版时显示 `有新版 vX.Y`。
- **预览优化**：缩略图内存缓存按最大堆内存的 1/8（上限 32 MiB）限制，2 线程加载、同地址共享请求、大图先流式落盘再采样解码（无 8MB 截断），快速滑动自动取消不可见且未开始的任务。
- **不抓的情况**：Canvas 实时绘制内容、视频画面、需要付费才加载的超清原图。

## 使用步骤

1. 打开 App，顶部输入网址（或搜索词）→ 点「前往」。
2. 想留到以后再看的网页：点地址栏下方「☆ 收藏本页」；之后从「书签」或「浏览记录」里点一下即可重新打开。
3. 图片往下滑才出来的页面：先点底部「自动滚动」。
4. 点底部「抓取图片」→ 网格里点图片勾选（左上角实时编号）；用顶部 `网页顺序▼` 切换排序模式、倒序、置顶、置底、撤销等，`筛选▼` 里可反选、区间选择、按序号表达式选择、仅看已选。
5. 需要精细调整顺序：点底部「已选排序」→ 拖动 `≡` 或点选后置顶 / 置底 / 倒序。
6. 点「保存到相册」或「打包 ZIP」→ 填写名称与起始编号、预览文件名；ZIP 可选默认存到软件内，或勾选「直接保存到相册/系统…」→ 开始保存 / 打包。
7. 在下载任务面板查看进度；失败项可重试或（ZIP）确认跳过。ZIP 完成后到相册的 `WebImageCatcher` 或底部「压缩包」查看；软件内压缩包可随时点「存相册」、分享或删除。

## 仓库结构

```
apk/
  WebImageGrab-v1.5.0.apk      最新安装包
  WebImageGrab-v1.4.0.apk      及更早的历史版本
docs/
  软件功能说明.md              面向使用者的功能文档
  代码说明.md                  面向开发者的代码文档
ProjectPlan/
  projectplan1.1.txt           v1.2.0 优化方案（外部评审提供）
  projectplan1.2.txt           v1.3.0 优化方案（外部评审提供）
update.json                   应用内更新清单（含 apkSha256，App 启动时读取）
README.md
LICENSE                       MIT
source/
  AndroidManifest.xml
  assets/scan.js              页面图片采集脚本（原地替换 blob 条目，保持网页原始顺序）
  res/drawable/ic_launcher.png
  src/com/doubao/imagegrab/
    MainActivity.java         界面与交互（浏览器工具栏、书签/浏览记录面板、选择/排序面板、命名弹窗、下载面板、软件内压缩包面板、ZIP 状态弹窗）
    BrowserStore.java         浏览记录与书签的 SQLite 持久化（browser.db，v1.4.0 新增）
    ImageScanner.java         注入 scan.js、轮询读取扫描结果（含页面地址与标题）
    ThumbnailLoader.java      预览加载、内存缓存、原图宽高回传、任务去重与取消
    ImageItem.java            图片数据模型（原始顺序、选中状态、点选顺序）
    SelectionManager.java     批量选择、三种排序、快捷排序、拖动排序、撤销、按页面持久化
    FileNameGenerator.java    统一命名：清洗名称、_001 编号、自动加宽、扩展名推导
    DownloadController.java   相册任务调度、状态轮询、失败重试、恢复
    ZipExportController.java  ZIP 任务：原图暂存下载、失败决策、暂停/继续、软件内/SAF 打包、取消与恢复
    ZipWriter.java            ZipOutputStream 按顺序流式打包（UTF-8 文件名、快速无损压缩）
    DownloadStore.java        SQLite 任务记录（v2：批次类型/名称/状态/打包进度、任务 seq/staging；dest_uri 支持 local: 软件内路径）
    ImageSaver.java           原始字节写入相册（MediaStore / 文件）、禁止覆盖与空间检查
    UpdateManager.java        检查更新、下载、安装前校验与安装
    ApkProvider.java          只读共享 ContentProvider：更新包安装 + 软件内 ZIP（exports/<文件名>）分享给其他应用
    Util.java                 MIME/文件名/大小格式化/SHA-256 等工具
  build.ps1                   无 Gradle 编译脚本（aapt2 + javac + d8 + zipalign + apksigner）
keystore/
  imagegrab-release.jks       签名密钥（.gitignore 忽略，绝不提交；丢了就无法覆盖升级）
  keystore.properties         本地签名口令配置（.gitignore 忽略，绝不提交）
```

## 发版 / 自动更新流程

App 只认 `update.json`，发新版按以下步骤（详细说明见 [docs/代码说明.md](docs/代码说明.md) 第 9 节）：

1. 改 `source/AndroidManifest.xml` 里的 `versionCode`（+1）和 `versionName`。
2. 确认本机 `keystore/imagegrab-release.jks` 与 `keystore/keystore.properties` 存在，然后运行 `source/build.ps1`；缺少密钥或配置时脚本会直接终止。
3. 把 `out/WebImageGrab.apk` 复制为 `apk/WebImageGrab-v<新版本>.apk`（新文件名，不覆盖旧文件）。
4. 计算新 APK 的 SHA-256，更新 `update.json`：

```json
{
  "versionCode": 10,
  "versionName": "1.5.1",
  "apkUrls": [
    "https://gcore.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.5.1.apk",
    "https://fastly.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.5.1.apk",
    "https://cdn.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.5.1.apk",
    "https://raw.githubusercontent.com/qyl123665408/web-image-grab/main/apk/WebImageGrab-v1.5.1.apk"
  ],
  "apkUrl": "……（兼容旧版，等于 apkUrls[0]）",
  "apkUrlFallback": "……（兼容旧版，等于 apkUrls[1]）",
  "apkSha256": "新 APK 的 SHA-256（小写十六进制）",
  "notes": "这一版改了什么，会显示在更新弹窗里"
}
```

5. `git add / commit / push`。
6. 在 GitHub 创建与 `versionName` 同名的 Release（如 `v1.5.1`），上传新版 `update.json` 和 `apk/WebImageGrab-v1.5.1.apk` 两个附件。老版本 App 下次启动（或点「检查更新」）就会看到新版本。

说明：

- `update.json` 和 `apkUrls` 都配置了多条线路：App 读清单时同时请求 gcore / fastly / cdn / raw，取版本号最高的一份；下载 APK 失败自动切换到下一个地址（兼容旧字段 `apkUrl` / `apkUrlFallback`）。
- 清单地址用的是 jsDelivr 的 `@latest`（解析到最新 GitHub Release 标签），**所以每次发版除了 push，还必须到 GitHub 建 Release 并把 `update.json` 附在 Release 里**——否则 `@latest` 仍指向旧标签。`apkUrls` 仍用 `@main` + 每版独立文件名（新文件名没有历史缓存，能立刻下载）。
- 必须用同一个 `keystore/imagegrab-release.jks` 签名，否则系统会拒绝覆盖安装。
- 每个版本请使用独立的 APK 文件名，不要覆盖旧文件：jsDelivr 会按路径缓存 `@main` 内容，覆盖同名文件会在一段时间内下载到旧包。
- App 安装更新包前会校验 `apkSha256` 与签名证书，务必填写正确的摘要，否则更新会被判定为校验失败并删除更新包。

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

v1.5.0 和 v1.4.0 都没有新增任何权限：浏览记录与书签保存在应用私有 SQLite（`browser.db`）；软件内 ZIP 压缩包保存在应用私有目录 `files/exports/`，不占相册；可选另存仍使用系统文件选择器（SAF）授权，分享给其他应用通过只读 Provider 的临时 URI 授权完成。

## 更新记录

- **v1.5.0**：ZIP 默认保存到软件内，新增「压缩包」面板——底部「压缩包」入口展示软件内 ZIP（文件名、图片数、大小、时间），支持存到相册/系统所选位置、分享给其他应用、删除软件内副本；打包命名弹窗新增「存到软件内（推荐）/ 直接保存到相册/系统…」二选一；软件内同名 ZIP 自动追加 `_2`、`_3` 不覆盖；新增只读共享地址 `content://com.doubao.imagegrab.files/exports/<文件名>`（`application/zip`，`DISPLAY_NAME/SIZE` 查询），为后续外部软件接口预留图片 / ZIP 导出能力；不新增权限。
- **v1.4.0**：内置浏览器新增浏览记录与书签收藏——地址栏下方固定工具栏（☆ 收藏本页 / 书签 / 浏览记录）；打开 http/https 网页自动记录历史（URL 去重、访问次数、最近访问时间，保留最近 1000 条）；一键收藏/取消收藏当前页并同步页面标题；书签与浏览记录面板支持点击重开、单条删除、清空全部（二次确认）；新增独立 `browser.db` 持久化，不新增权限。
- **v1.3.0**：图片排序、批量选择、自定义命名与 ZIP 导出——三种排序模式（网页 / 点选 / 自定义）与实时编号、整体倒序 / 已选置顶 / 置底 / 移动到指定位置 / 撤销 / 恢复原始顺序、已选排序拖动；全选 / 反选 / 区间选择 / 按序号表达式选择 / 仅显示已选；保存到相册与导出 ZIP 共用自定义名称 + 起始编号 + 文件名预览，同名不覆盖（提示改名或整批自动追加编号）；ZIP 经系统文件选择器保存、UTF-8 中文名、流式打包、失败重试保留序号、确认跳过失败项后重新连续编号、空间不足暂停 / 继续、取消清理临时文件、退出恢复；修复内嵌图片异步处理导致顺序错乱；数据库增量升级到 v2；任务面板增加 `[相册]` / `[ZIP]` 标识与其他进行中任务汇总。
- **v1.2.0**：批量下载与稳定性优化——下载任务面板；DownloadManager / 应用内流式下载 / 内嵌图片后台解码三类下载，SQLite 持久化与重开恢复；失败自动重试（2s→8s，最多 2 次）与仅重试失败项；Cookie 按目标域名获取且跨域不沿用；预览缓存与加载内存优化；移除 JS 原生接口；更新包安装前校验 SHA-256 / 包名 / 版本号 / 签名证书；签名口令改为本地未跟踪配置。
- **v1.1.3**：更新清单地址从 `@main` 改为 jsDelivr `@latest`（最新 Release 标签），避开 `@main` 缓存长时间不刷新；同步创建 GitHub Release。
- **v1.1.2**：检查更新改为 4 条线路并发查询、取版本号最高的一份，修复单线缓存滞后漏掉新版。
- **v1.1.1**：每版 APK 使用独立文件名，规避 jsDelivr 同名文件缓存旧包；检查更新与下载多线路自动切换。
- **v1.1**：新增启动自动检查更新 + 底部「检查更新」按钮；应用内下载更新包并拉起安装；`update.json` 清单与 `keystore/` 固定签名密钥。
- **v1.0**：首个版本，内置浏览器 + 一键抓图 + 自动滚动 + 批量下载。

## 路线图（TODO）

- [x] 应用内自动检测更新（v1.1）
- [x] 下载任务面板、进度统计、失败自动重试、后台恢复、预览内存优化、安全修复（v1.2.0）
- [x] 图片排序（网页 / 点选 / 自定义 / 拖动 / 快捷排序 / 撤销）、批量选择（全选 / 反选 / 区间 / 序号表达式 / 仅显示已选）、自定义命名与连续编号、同名保护、批量保存到相册、导出 ZIP、ZIP 失败重试 / 跳过 / 暂停继续 / 取消清理 / 退出恢复、同页面保留选择与顺序、修复内嵌图片顺序（v1.3.0）
- [x] 内置浏览器浏览记录与书签收藏：自动记录历史、一键收藏、面板点击重开、单条删除、清空、标题同步、SQLite 持久化（v1.4.0）
- [x] ZIP 默认存到软件内、「压缩包」面板（存相册/分享/删除）、同名避让、只读共享 Provider 预留外部软件接口（v1.5.0）
- [ ] 外部软件接口：图片与 ZIP 的统一导出协议、图片 endpoint / 分享入口扩展（v1.5.0 已预留 ZIP 只读共享地址）
- [ ] 高清候选选择：`srcset` 尺寸/像素密度正确解析（含带逗号 URL）、同组多尺寸默认选最大、长按大图预览
- [ ] 动态滚动（边滚边收集、三次稳定检测）、增量抓取、扫描结果分批返回
- [ ] 导出图片列表（txt / json）
- [ ] 外部分享入口（分享链接到网页抓图）
- [ ] 可选：m3u8 / 视频资源嗅探
- [ ] 国际化（English UI）

## 免责声明

请遵守目标网站的 robots.txt、服务条款与版权声明，仅用于个人学习与资料整理，不要用于侵权或对目标站点造成压力。

## License

[MIT](LICENSE)