# MultiPlatform Downloader Custom — Android

本分支係獨立自訂版，原作者及 MIT License 保持不變。

- [下載最新版 APK](https://github.com/harrykeiichi/multi-platform-downloader-android/releases/latest)
- [版本更新紀錄](CHANGELOG.md)
- [原作者專案](https://github.com/Lyx10000/multi-platform-downloader-android)

## 自訂版使用說明

- 支援 Android 10 或以上、ARM64 裝置。
- 分享支援平台嘅單作品連結至 App，或者貼上連結解析。實際可下載內容取決於作品權限及平台回傳資料。
- RedNote 國際版以免登入解析優先；如官方網站要求登入，使用獨立嘅 RedNote sign-in，完成後撳 Continue 再解析一次。唔會將中國版及國際版憑證互傳，亦唔會自動監察或批量抓取作者作品。
- 預設下載目錄：`Download/MultiPlatformDownloaderCustom/`。可喺 设置 → 保存位置 → 选择目录 更改；唔會自動搬移舊檔案。
- 診斷 ZIP 位置：`Download/MultiPlatformDownloaderCustom/diagnostics/`。
- 正式版 App 識別碼：`com.harrykeiichi.multiplatformdownloader.custom`；與原版及早期測試版獨立，可同時安裝。
- 只從自家 GitHub Releases 檢查及下載更新；安裝前驗證 APK 版本、簽名同檔案完整性。喺 设置 → Updates → Check for updates 檢查版本。如第一次安裝授權後返回 App，可能需要再撳 Install update。
- 現有已下載媒體、正式版私有設定及任務資料唔需要因正常覆蓋升級而搬動。

## 自訂版開發及發布

- 開發分支：`custom-v1.0`。原版分支保留。
- 使用 GitHub Actions 自動測試、編譯、簽名及發布。只有 Android 專案（非 Markdown 文件）有更改嘅 push 先會觸發自動編譯；純文件更新及單獨調整發布流程唔會觸發 build。
- 每次正式版本應同步更新 `android/CHANGELOG.md`、版本名稱及遞增版本編號，並準備對應 GitHub Release 說明；如使用方式有改動，再更新本 README。
- 正式發布需配置 `ANDROID_KEYSTORE_BASE64` 同 `ANDROID_KEYSTORE_PASSWORD`。私鑰同密碼唔可以提交去 GitHub 程式碼或公開；請安全備份及保持同一永久金鑰。
- 未配置金鑰時，工作流程只會編譯及測試，唔會發布未簽名 APK。
- 純文件修改不需要增加 App 版本號。

---

## 原作者正式版說明

以下係保留嘅上游文件，包括原版識別碼、路徑、下載連結及建置方式；自訂版設定以本文上半部為準。

多平台下载器是一款 Android 应用，支持下载多个平台的视频、图片、音频和图文内容。

- 最低系统版本：Android 10
- 当前支持架构：`arm64-v8a`

[从 GitHub Releases 下载最新版 APK](https://github.com/Lyx10000/multi-platform-downloader-android/releases/latest)

## 安装

下载 Release 中的 APK 后，通过系统文件管理器打开安装。如果系统阻止侧载，请按照系统提示允许当前安装来源安装未知应用。

使用本项目正式签名的旧版本可以覆盖升级，并保留任务记录、设置和平台登录状态。其他来源或使用不同证书签名的安装包无法直接覆盖。

## 基本使用

1. 复制受支持平台的作品链接或分享文本。
2. 打开应用并粘贴内容，点击“解析作品”。
3. 选择清晰度、保存模式和是否归档作者。
4. 开始下载，在任务页查看进度，在本地下载页管理文件。

首页可以切换到“查找作者”，通过受支持平台的作者主页链接建立作者库并选择公开作品批量下载。小红书目前仅支持单个作品下载。

## 下载与文件管理

- “任务”页面显示正在准备、等待或下载中的任务。
- 下载完成的内容进入“本地下载”，并按独立作品或作者归类。
- 支持查看下载进度、实时速度、文件大小和设备运行状态。
- 支持图片、视频和音频预览。
- 支持单选或多选分享文件。
- 支持重新下载、批量重试、删除任务以及同步删除下载文件。
- 支持在应用内复制、移动、重命名和删除文件。
- 作者本地作品支持按下载时间、发布时间和文件大小排序。

知乎文章、回答和想法会保存为 Markdown，相关图片和视频保存在同一任务目录中，并可通过应用内阅读器查看。

## 保存位置

默认下载目录：

```text
内部存储/Download/MultiPlatformDownloader/
```

可以在设置中通过系统目录选择器指定其他保存位置。

诊断日志默认保存在应用私有目录。手动导出后，ZIP 文件会保存到：

```text
内部存储/Download/MultiPlatformDownloader/diagnostics/
```

旧版本创建的 `Download/DouyinDownloader/` 目录仍可继续读取和管理。

## 本地构建

准备 Android SDK、JDK 17 和可用的 Android 构建环境，然后运行：

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

构建未签名的 release APK：

```bash
./gradlew assembleRelease
```

`assembleDebug` 使用调试证书签名，仅适合开发测试。仓库不包含正式签名私钥，发布 release APK 前需要使用自己的证书完成签名。

源码命名空间为 `com.local.multiplatformdownloader`。为兼容已经发布的版本，Android `applicationId` 仍保留为 `com.local.douyindownloader`；修改该值会导致系统将 APK 识别为另一个应用，并且无法直接继承旧版数据。

源码分层、状态所有权和新增平台约束见 [ARCHITECTURE.md](ARCHITECTURE.md)。

## 已知限制

- 可下载内容和清晰度取决于平台当前返回结果、作品权限及登录状态。
- 平台接口或页面发生变化后，部分解析功能可能需要更新应用才能恢复。
- 私密、付费、会员专享、已删除或无权访问的内容可能无法下载。
- 频繁解析或批量请求可能触发平台风控，请按照应用提示等待后重试。
- 图片会优先选择没有明确水印特征的高质量候选，但平台只提供带水印资源时无法保证去除水印。
- H.265 视频可能无法在部分旧播放器中播放，可以选择相同分辨率的 H.264 档位。
- 小红书作者主页和批量下载暂不支持，单作品下载不受影响。
- B站当前支持普通投稿和多 P 视频，不包含番剧、直播、动态及付费内容。
- Instagram、X 及其他平台的可访问内容受账号状态和平台风控限制。

## License

MIT License
