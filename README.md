# 网页抓图（WebImageGrab）

安卓手机 / 安卓平板上的网页图片批量抓取工具：内置浏览器打开网页，一键列出本页所有图片，勾选后批量下载到相册。纯本地运行，不联网上传任何数据；零第三方依赖，只用了 Android 框架自带 API。

> Android image scraper: open any page in the built-in WebView, list every image on it (lazy-load / srcset / CSS background / blob / data URI), pick what you want, and batch-download to your gallery. Also supports in-app self-update via `update.json`. No third-party libraries, no telemetry.

**当前版本：v1.1.3**（versionCode 5）

## 下载安装

- 最新安装包：**`apk/WebImageGrab-v1.1.3.apk`**（历史版本 `apk/WebImageGrab-v1.1.2.apk`、`v1.1.1`、`v1.0`）
- 传到手机/平板点开安装；首次安装按提示允许「安装未知来源应用」。
- 支持 Android 8.0 及以上（minSdk 26），targetSdk 34，安装包约 40 KB。

> ⚠️ v1.0 与 v1.1+ 签名证书不同：如果你装过 v1.0，需要先卸载旧版再手动装 v1.1.3。从 v1.1 起签名密钥固定保存在 `keystore/`，之后所有版本都可用应用内更新直接覆盖安装。

## 功能

- **内置浏览器**：顶部地址栏输入网址或搜索词；需要登录才能看的网站直接在这里登录即可。
- **抓取图片**：点击后网格展示当前页全部图片，支持点选、全选 / 取消全选、批量下载。
  - 覆盖范围：`<img>`、`srcset`、常见懒加载属性（`data-src` / `data-original` 等）、`<picture><source>`、CSS 背景图、网络层已加载的图片资源（`performance.getEntriesByType('resource')`）、`blob:`（转为 dataURL）与 `data:` 图片。
- **自动滚动**：瀑布流 / 无限滚动页面自动向下滚动触发图片加载，滚到底自动停下，最多 80 次。
- **防盗链处理**：下载时自动带上页面的 `Referer`、`Cookie` 与浏览器 UA；缩略图加载同理。
- **保存位置**：系统相册 / `Pictures/WebImageCatcher` 文件夹。
- **自动检查更新（v1.1 新增）**：
  - 每次启动后静默请求 `update.json`：同时查询 jsDelivr gcore / fastly / cdn（均走 `@latest`，即最新 Release 标签）与 GitHub raw（`main` 分支）四条线路，取 `versionCode` 最高的一份，大于当前版本即弹窗提示「发现新版本」+ 更新说明；
  - 点「立即更新」→ 用系统 DownloadManager 下载 APK（带通知，失败自动换备用地址）→ 下载完成后自动拉起系统安装界面；
  - 首次会跳到「允许安装未知应用」设置页，允许后返回自动继续安装；
  - 底部栏的「检查更新」按钮可随时手动检查，有新版时按钮显示 `有新版 vX.Y`。
- **不抓的情况**：Canvas 实时绘制内容、视频画面、需要付费才加载的超清原图。

## 使用步骤

1. 打开 App，顶部输入网址（或搜索词）→ 点「前往」。
2. 图片往下滑才出来的页面：先点底部「自动滚动」。
3. 点底部「抓取图片」→ 网格里点图片切换选中 → 点「下载 (N)」。
4. 到相册的 `WebImageCatcher` 相册查看下载结果。

## 文档

- [docs/软件功能说明.md](docs/软件功能说明.md)：面向使用者的完整功能说明（界面、抓图、下载、自动更新、权限、已知限制、版本历史）
- [docs/代码说明.md](docs/代码说明.md)：面向开发者的代码结构与实现说明（构建流程、MainActivity 各模块、scan.js、更新机制、发版清单、扩展指南）

## 仓库结构

```
apk/
  WebImageGrab-v1.1.3.apk      最新安装包
  WebImageGrab-v1.1.2.apk      多线路并发检查
  WebImageGrab-v1.1.1.apk      自动更新首版
  WebImageGrab-v1.0.apk        首个版本
docs/
  软件功能说明.md              面向使用者的功能文档
  代码说明.md                  面向开发者的代码文档
update.json                   应用内更新清单（App 启动时读取）
README.md
LICENSE                       MIT
source/
  AndroidManifest.xml
  assets/scan.js              页面图片采集脚本（注入 WebView 执行）
  res/drawable/ic_launcher.png
  src/com/doubao/imagegrab/MainActivity.java   界面与主逻辑
  src/com/doubao/imagegrab/ApkProvider.java    更新包分享给系统安装器的 ContentProvider
  build.ps1                   无 Gradle 编译脚本（aapt2 + javac + d8 + zipalign + apksigner）
keystore/
  imagegrab-release.jks       签名密钥（已在 .gitignore 忽略，绝不提交；丢了就无法覆盖升级）
```

## 发版 / 自动更新流程

App 只认 `update.json`，发新版按以下步骤（详细说明见 [docs/代码说明.md](docs/代码说明.md) 第 7 节）：

1. 改 `source/AndroidManifest.xml` 里的 `versionCode`（+1）和 `versionName`。
2. 跑 `source/build.ps1`，把 `out/WebImageGrab.apk` 复制为 `apk/WebImageGrab-v<新版本>.apk`。
3. 更新 `update.json`：

```json
{
  "versionCode": 3,
  "versionName": "1.2",
  "apkUrls": [
    "https://gcore.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.2.apk",
    "https://fastly.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.2.apk",
    "https://cdn.jsdelivr.net/gh/qyl123665408/web-image-grab@main/apk/WebImageGrab-v1.2.apk",
    "https://raw.githubusercontent.com/qyl123665408/web-image-grab/main/apk/WebImageGrab-v1.2.apk"
  ],
  "notes": "这一版改了什么，写在这里，会显示在更新弹窗里"
}
```

4. `git add / commit / push`。
5. 在 GitHub 创建与 `versionName` 同名的 Release（如 `v1.2`），上传新版 `update.json` 和 `apk/WebImageGrab-v1.2.apk` 两个附件。老版本 App 下次启动（或点「检查更新」）就会看到新版本。

说明：

- `update.json` 和 `apkUrls` 都配置了多条线路：App 读清单时同时请求 gcore / fastly / cdn / raw，取版本号最高的一份；下载 APK 失败自动切换到下一个地址（兼容旧字段 `apkUrl` / `apkUrlFallback`）。
- 清单地址用的是 jsDelivr 的 `@latest`（解析到最新 GitHub Release 标签），**所以每次发版除了 push，还必须到 GitHub 建一个与 `versionName` 同名的 Release（如 `v1.1.3`），并把 `update.json` 附在 Release 里**——否则 `@latest` 仍指向旧标签。`apkUrls` 仍用 `@main` + 每版独立文件名（新文件名没有历史缓存，能立刻下载）。
- jsDelivr 的 `@main` 地址有缓存，刚推上去可能几分钟后才更新；急的话到 jsDelivr 官网 Purge 一下（或改用带版本 tag 的 URL），GitHub raw 线路不带缓存。
- 必须用同一个 `keystore/imagegrab-release.jks` 签名，否则系统会拒绝覆盖安装。
- 每个版本请使用独立的 APK 文件名（如 `WebImageGrab-v1.2.apk`），不要覆盖旧文件：jsDelivr 会按路径缓存 `@main` 内容，覆盖同名文件会在一段时间内下载到旧包。

## 自己改代码 / 重新编译

本项目不依赖 Gradle 和 AndroidX，方便随手改随手编。Windows 下：

1. 安装 JDK 17+ 和 Android SDK 包：`platforms;android-35`、`build-tools;35.0.1`。
2. 打开 `source/build.ps1`，把顶部 `$sdk`、`$jdk` 改成你本机的路径。
3. 运行 `powershell -ExecutionPolicy Bypass -File source/build.ps1`，产物在 `out/WebImageGrab.apk`。

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 打开网页、下载图片、检查更新 |
| `REQUEST_INSTALL_PACKAGES` | 下载完更新包后拉起系统安装界面 |
| `WRITE_EXTERNAL_STORAGE`（仅 Android 9 及以下） | 保存图片到相册目录 |

## 更新记录

- **v1.1.3**：更新清单地址从 `@main` 改为 jsDelivr `@latest`（最新 Release 标签）——`@main` 的 CDN 缓存会滞后数小时甚至回退到更旧的版本，`@latest` 指向不可变标签快照，发 Release 后立刻生效；并同步创建 GitHub Release `v1.1.2` / `v1.1.3`。
- **v1.1.2**：修复 jsDelivr 各节点缓存不同步导致检测不到新版的问题——检查更新改为多条线路并发查询、取版本号最高的一份；有结果后再等其余线路最多 3 秒，兼顾速度和完整性。
- **v1.1.1**：修复 jsDelivr 对同名文件缓存导致取到旧包的问题，改为每个版本独立文件名；检查更新与下载均多线路自动切换（gcore / fastly / cdn.jsdelivr + GitHub raw）。
- **v1.1**：新增启动自动检查更新 + 底部「检查更新」按钮；应用内下载更新包并拉起安装；`update.json` 清单与 `keystore/` 固定签名密钥；构建脚本改为相对路径。
- **v1.0**：首个版本，内置浏览器 + 一键抓图 + 自动滚动 + 批量下载。

## 路线图（TODO）

- [x] 应用内自动检测更新（v1.1）
- [ ] 按尺寸 / 格式筛选图片（大于 xx KB、只看 WebP 等）
- [ ] 长按预览大图、原图 URL 一键复制
- [ ] 导出图片列表（txt / json），方便配合外部下载器
- [ ] 外部分享入口（分享链接到网页抓图）
- [ ] 二次抓取保留已勾选状态；下载进度 / 失败重试
- [ ] 可选：导出 m3u8 / 视频资源嗅探
- [ ] 国际化（English UI）

## 免责声明

请遵守目标网站的 robots.txt、服务条款与版权声明，仅用于个人学习与资料整理，不要用于侵权或对目标站点造成压力。

## License

[MIT](LICENSE)