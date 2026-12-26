# MultiPlatform Downloader Custom — Changelog

本文件記錄自訂 Android fork 嘅正式版本。原作者版本歷史見[上游專案](https://github.com/Lyx10000/multi-platform-downloader-android)。版本由新到舊排列；實機測試同自動測試分開記錄。

## [Unreleased]

暫無已確認嘅下一版功能。

## [1.0.2] — 2026-12-26

[GitHub Release](https://github.com/harrykeiichi/multi-platform-downloader-android/releases/tag/v1.0.2)

### Added

- 新增 RedNote 國際版官方網頁登入入口，與中國版小紅書登入分開。
- 遇到明確登入要求，優先使用已儲存嘅國際版登入憑證，自動嘗試一次；亦可由用戶完成官方登入後手動繼續解析。

### Fixed

- 正確識別 RedNote 跳轉至 `/login`，避免誤報為找不到筆記 ID。
- 改善登入憑證嘅網域隔離：唔會將國際版憑證交畀短網址或中國版網站，亦唔會傳送到假冒網域。
- 網絡逾時及連線中斷分開顯示，RedNote 拒絕存取或限制請求時停止，唔會循環重試。

### Testing

- GitHub Actions 自動測試及 ARM64 正式版編譯通過；簽名證書與 1.0.1 相同。
- Pixel 實機：由 1.0.1 透過 App 內置更新覆蓋安裝成功；首次 RedNote 解析逾時，第二次官方登入及原本無法解析嘅連結識別成功。
- 未進行完整跨平台或所有登入方式嘅實機回歸測試。

### Known Issues

- 部分作品仍可能因平台限制、訪問權限、登入或網絡問題而無法解析或下載。
- Instagram 作者作品列表可能返回 HTTP 400（伺服器標記為疑似 Spam）；暫不修改批量下載功能。
- 首次從 App 內置更新授予 Android 安裝權限後，可能需要返回 Updates 再撳 Install update。
- RedNote 登入頁面限制在官方 RedNote 網域，需要跳往其他網站嘅第三方登入方式未完整驗證。

## [1.0.1] — 2026-12-26

[GitHub Release](https://github.com/harrykeiichi/multi-platform-downloader-android/releases/tag/v1.0.1)

### Added

- 首個獨立正式簽名自訂版，永久金鑰由專案擁有人保管。
- 獨立 App 識別碼 `com.harrykeiichi.multiplatformdownloader.custom`，預設下載目錄 `Download/MultiPlatformDownloaderCustom/`。
- App 內置更新限制使用自訂 GitHub Releases，安裝前檢查版本、APK 檔案完整性及簽名。
- GitHub Actions 自動測試、編譯、簽名及正式發布。

### Fixed

- 修正 RedNote 國際版已知官方網域跳轉及 CDN HTTPS 兼容問題，保留簽名網址參數。
- 修正分享連結造成重複 App Instance 嘅問題（single-task 啟動模式）。

### Testing

- RedNote 測試版照片及影片下載經用戶實機確認；正式版自動測試、ARM64 編譯及 Android APK V3 簽名核對通過。
- 1.0.1 至 1.0.2 嘅正式覆蓋升級其後亦經實機確認。

### Known Issues

- 國際版免登入下載遇到官方登入要求時未完整支援（1.0.2 已改善）。
- Instagram 作者列表可能被平台限制；不影響已知可正常解析嘅單作品下載流程。
