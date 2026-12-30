# MultiPlatform Downloader Custom — Changelog

本文件記錄自訂 Android fork 嘅正式版本。原作者版本歷史見[上游專案](https://github.com/Lyx10000/multi-platform-downloader-android)。版本由新到舊排列；實機測試同自動測試分開記錄。

## [Unreleased]

暫無下一版功能。

## [1.1.3] — 統一檔案／資料夾多選及觸感回饋（Build 59）

- Local Files 長按任何檔案或資料夾進入同一套多選模式，支援 Folder／File 混合選取、Select All 及 Clear All。Copy／Move／Delete 支援批量操作；Rename 只限單一項目，Share 仍只支援檔案。
- 搜尋結果同時選中父目錄及子目錄時，只操作父目錄一次；保留防覆寫、禁止移入自身及子目錄、刪除確認等安全檢查。Download History 唔會被本地檔案操作改寫。
- 長按、勾選／取消勾選、Select All／Clear All 使用 Android 原生觸感回饋，遵守手機系統設定；普通導航及預覽不額外震動。
- Build 57 多選及 Build 58 觸感回饋通過自動測試、簽名核對及用戶 Pixel 實機驗收。正式 Build 59 發布流程重新驗證編譯、簽名、App ID 及版本相容性；正式版經 Settings 覆蓋升級嘅實機確認尚待進行。
- 正式版本升至 1.1.3，已安裝 V1.1.2（Build 56、57、58）可直接檢查更新；保留原有 App 識別碼、下載根目錄及永久簽名。

## [1.1.2] — 資料夾管理（Build 56）

- Local Files 新增長按子資料夾 Rename、Copy、Move、Delete。支援整個巢狀資料夾，刪除前需要確認，根目錄受保護。
- Copy／Move 共用目的地導航，禁止移入自身或子目錄；同名檔案及資料夾唔會覆寫。供應商不支援原位 Move 時先驗證副本再處理來源。
- 保留原有檔案多選、預覽及 Download History 機制；本地檔案及資料夾操作唔主動修改下載歷史。
- Build 55 自動測試、編譯及簽名比對通過；用戶批准合併正式版，Build 56 重新驗證並保留相同簽名。新資料夾操作及內置升級嘅 Pixel 實機測試待確認。

## [1.1.1] — V1.1 首個正式版（Build 54）

### Added

- Settings 新增 **Folder Management**：Automatic（預設）／Manual。原有選擇下載根目錄功能不變。
- 解析作品後提供 **Organize by Author**：已知作者預設選取，新作者預設取消；取消選取只影響本次下載，唔會取消收藏。
- Manual 可選 Original Author Folder 或 Other Folder；其他資料夾由根目錄開始逐層導航、搜尋、Refresh、選擇已存在目錄或建立新目錄。同一作者可按完整平台 ID 及下載根目錄記住多個目的地。
- 本地下載頁新增 **Download History** 同 **Local Files**。Local Files 直接掃描授權目錄，顯示實際資料夾及直接子資料夾／檔案數量、縮圖、相片及媒體預覽、長按多選、Rename、Copy、Move、Delete、Share；Refresh 反映由 PC 加入、搬移或刪除嘅檔案，唔建立虛構下載任務。

### Changed

- 作者共用媒體目錄以作品發佈時間命名（如缺少則使用下載時間），遇到同名檔案分配新名稱；刪除任務唔會清理共用資料夾。
- 舊作品、文件和 Bilibili 多分 P 保留兼容結構；文件及多分 P 不提供 Other Folder。
- 正式版本升至 1.1.1（Build 54），令已安裝 1.1.0 測試版亦可由 Settings 偵測升級；App 識別碼、原有下載根目錄及簽名金鑰保持不變。

### Testing

- V1.1.0 測試分支嘅自動測試、編譯及簽名比對通過；用戶確認主要功能實機驗收。
- 正式版發布前重新執行單元測試、編譯裝置測試、ARM64 APK 簽名，並比對 V1.0.2 證書及 App ID。
- 正式 V1.1.1 透過 Settings 安裝嘅實機驗證待確認。

### Known Issues

- 未授予所有檔案存取、或 SAF 供應商只提供部分資料時，Local Files／Other Folder 清單會標明部分存取，可能未顯示空目錄、未索引或無權讀取嘅檔案。
- Local Files 搬移、改名或刪除不會改寫 Download History；舊歷史項目可能仍指向原本位置。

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
