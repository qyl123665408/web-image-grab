# 网页抓图（WebImageGrab）

安卓手机 / 安卓平板上的网页图片批量抓取工具：内置浏览器打开网页，一键列出本页所有图片，勾选后批量下载到相册。纯本地运行，不联网上传任何数据；零第三方依赖，只用了 Android 框架自带 API。

> Android image scraper: open any page in the built-in WebView, list every image on it (lazy-load / srcset / CSS background / blob / data URI), pick what you want, and batch-download to your gallery. No third-party libraries, no telemetry.

## 下载安装

- 直接下载仓库根目录的 **`网页抓图-v1.0.apk`**，传到手机/平板点开安装；首次安装按提示允许「安装未知来源应用」。
- 支持 Android 8.0 及以上（minSdk 26），targetSdk 34，安装包约 36 KB。

## 功能

- **内置浏览器**：顶部地址栏输入网址或搜索词；需要登录才能看的网站直接在这里登录即可。
- **抓取本页图片**：点击后网格展示当前页全部图片，支持点选、全选 / 取消全选、批量下载。
  - 覆盖范围：`<img>`、`srcset`、常见懒加载属性（`data-src` / `data-original` 等）、`<picture><source>`、CSS 背景图、网络层已加载的图片资源（`performance.getEntriesByType('resource')`）、`blob:`（转为 dataURL）与 `data:` 图片。
- **自动滚动**：瀑布流 / 无限滚动页面自动向下滚动触发图片加载，滚到底自动停下，最多 80 次。
- **防盗链处理**：下载时自动带上页面的 `Referer`、`Cookie` 与浏览器 UA；缩略图加载同理。
- **保存位置**：系统相册 / `Pictures/WebImageCatcher` 文件夹。
- **不抓的情况**：Canvas 实时绘制内容、视频画面、需要付费才加载的超清原图。

## 使用步骤

1. 打开 App，顶部输入网址（或搜索词）→ 点「前往」。
2. 图片往下滑才出来的页面：先点底部「自动滚动」。
3. 点底部「抓取本页图片」→ 网格里点图片切换选中 → 点「下载 (N)」。
4. 到相册的 `WebImageCatcher` 相册查看下载结果。

## 仓库结构

```
网页抓图-v1.0.apk          已编译好的安装包
README.md
LICENSE                    MIT
source/
  AndroidManifest.xml
  assets/scan.js           页面图片采集脚本（注入 WebView 执行）
  res/drawable/ic_launcher.png
  src/com/doubao/imagegrab/MainActivity.java   全部界面与逻辑
  build.ps1                无 Gradle 编译脚本（aapt2 + javac + d8 + zipalign + apksigner）
```

## 自己改代码 / 重新编译

本项目不依赖 Gradle 和 AndroidX，方便随手改随手编。Windows 下：

1. 安装 JDK 17+ 和 Android SDK 包：`platforms;android-35`、`build-tools;35.0.1`（可用 Android Studio 的 SDK Manager 安装，或直接下载官方 zip 解压）。
2. 打开 `source/build.ps1`，把顶部 `$jdk`、`$sdk` 改成你本机的路径。
3. 运行 `powershell -ExecutionPolicy Bypass -File source/build.ps1`，产物在 `out/WebImageGrab.apk`。

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 打开网页、下载图片 |
| `WRITE_EXTERNAL_STORAGE`（仅 Android 9 及以下） | 保存图片到相册目录 |

## 路线图（TODO）

- [ ] 导出图片列表（txt / json），方便配合外部下载器
- [ ] 按尺寸 / 格式筛选图片（大于 xx KB、只看 WebP 等）
- [ ] 长按预览大图、原图 URL 一键复制
- [ ] 可选：导出 m3u8 / 视频资源嗅探
- [ ] 国际化（English UI）

## 免责声明

请遵守目标网站的 robots.txt、服务条款与版权声明，仅用于个人学习与资料整理，不要用于侵权或对目标站点造成压力。

## License

[MIT](LICENSE)