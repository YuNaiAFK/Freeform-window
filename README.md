# Freeform window

Freeform window 是一款 Android 側邊小窗工具。從螢幕右側選擇 App，可同時開啟最多 **四個不同 App**，各自移動、縮放、最小化或關閉。直接安裝 APK，**不用刷機或安裝模組**；未 Root 的手機也可透過 Shizuku 無線偵錯使用。

**[下載最新正式版 APK](https://github.com/YuNaiAFK/Freeform-window/releases/latest)** · [版本紀錄](https://github.com/YuNaiAFK/Freeform-window/releases)

## 安裝與更新

1. 從最新正式版的 **Assets** 下載並安裝 `Freeform-window-v…-Sidebar.apk`。
2. 啟動 [Shizuku](https://shizuku.rikka.app/guide/setup/)（需 v13 以上）。**Android 13 請使用無線偵錯**，即使裝置已 Root 也一樣。其他版本可依裝置選擇：未 Root 的 Android 11 以上可用無線偵錯；已 Root 的裝置可用 Root 模式。
3. 開啟 Freeform window，允許 **顯示在其他 App 上層**，再點 **授權 Shizuku**。看到「已授權」後，點 **顯示側邊按鈕**。
4. 點右側的 **‹**，選擇要開成小窗的 App。可用名稱或套件名稱搜尋；最近使用的 App 會保存在裝置上。清單閒置會自動收合，搜尋輸入時會保持開啟。

**App 內更新**：每次開啟或回到 Freeform window 主畫面時，會在背景檢查 GitHub 的最新正式版。有新版本可選 **更新** 或 **暫不更新**，也可手動點 **檢查更新**。選擇更新後，App 會下載並驗證 APK，再由 Android 顯示安裝確認；首次使用可能需要允許 Freeform window 安裝未知的應用程式。

**更新請直接覆蓋安裝，不要先解除安裝。** 開啟新版後，等「正在確認連線」結束即可使用既有授權，平常不用重啟 Shizuku。

## 介面語言

自 v0.7.10 起，介面會跟隨 Android 語言設定，支援**繁體中文、簡體中文及英文**；未支援的語言以英文顯示。若切換語言時側邊欄已啟用，請重新啟用側邊欄，讓已顯示的文字刷新。

## 側邊按鈕與小窗操作

收合時，**‹** 會貼齊右側螢幕邊緣；橫向使用時如果遇到前鏡頭開孔，按鈕會移到開孔上方或下方。展開的 App 清單仍留在安全區。按住收合的按鈕上下拖曳，可調整它的位置。

新增小窗時，可見的小窗會並排或排成格狀，之後仍可各自調整。再次選擇同一個 App 會還原現有小窗；若 App 已在 Android 的最近使用清單，會沿用原本的工作，不會另開一份。

| 操作 | 手勢或按鈕 |
| --- | --- |
| 移動 | 拖曳標題列的 **⠿**。小窗會跟著手指，可部分拖出螢幕。若要移回，從側邊清單選 **將小窗移回畫面**。 |
| 調整大小 | 拖曳外側四邊可單獨調整寬或高；從任一角落拖曳可同時調整寬高，對角保持不動。縮放觸控區不顯示圖示。 |
| 貼角縮小 | 用 **⠿** 將小窗拖到螢幕角落，放手後才會貼齊並縮小。 |
| 最小化 | 點 **−**。從側邊清單點 **還原最小化的小窗**，或再選一次該 App。 |
| 切換至全螢幕 | 點 **□**，將原本的 App 工作移到主螢幕，全螢幕顯示並關閉小窗。要切回小窗，再從側邊清單選同一個 App。 |
| 關閉 | 點 **×**，不影響其他小窗；關閉前請先儲存資料。 |

點小窗外可操作背景 App，小窗內容會變成 **85% 透明**，不會最小化，標題列也不受影響。點回小窗會恢復不透明；浮動鍵盤若正在輸入小窗，也會維持不透明。鍵盤切去輸入背景 App 時，小窗會變回透明。

從桌面或最近使用清單把同一個 App 切到主畫面時，只會關閉該 App 的小窗，不會結束主畫面上的 App。若要停用側邊按鈕，可在通知列點 **隱藏**，或在 Freeform window 點 **隱藏側邊按鈕**。手機重新開機後需手動啟用。

### 鍵盤與輸入焦點

點小窗內的輸入框，鍵盤會顯示在小窗前方。從小窗切到全螢幕、再從側邊清單切回小窗後，可點原本的輸入框繼續輸入。側邊清單只有在點選搜尋欄時才會取得輸入焦點。相關修正見 [v0.7.15](sidebar/RELEASE-v0.7.15.md) 和 [v0.7.16](sidebar/RELEASE-v0.7.16.md)。

## 實測相容性

| 裝置與 Shizuku 模式 | 已驗證的情境 |
| --- | --- |
| **Pixel 9 Pro XL** · Android 17 · 無線偵錯 | 覆蓋更新保留授權、直向同時開啟計算機與 AyuGram；橫向反覆開啟 AyuGram，修正後未再重現小窗閃暗或跳全螢幕。另已驗證橫向時側邊按鈕貼齊右緣、避開鏡頭，展開清單留在安全區。見 [v0.7.3](sidebar/RELEASE-v0.7.3.md) 和 [v0.7.13](sidebar/RELEASE-v0.7.13.md)。 |
| **OnePlus PJE110** · Root | 四個小窗同時開啟、切回主畫面只關閉對應小窗、Gboard 浮動鍵盤的透明度切換，以及覆蓋更新保留授權。另以 AyuGram 驗證小窗與全螢幕切換時沿用同一個工作，以及鍵盤顯示在小窗前方。見 [v0.7.1](sidebar/RELEASE-v0.7.1.md)、[v0.7.14](sidebar/RELEASE-v0.7.14.md) 和 [v0.7.16](sidebar/RELEASE-v0.7.16.md)。 |
| **OnePlus 8 Pro（IN2020）** · Android 13 · 無線偵錯 | 從 Root 切回無線偵錯後保留 Shizuku 授權；橫向從側邊欄重開 AyuGram，沿用同一個工作，沒有跳全螢幕，窗內可正常點擊。Android 13 Root 模式會提示切換，不會把 App 搬到主螢幕。見 [v0.7.12](sidebar/RELEASE-v0.7.12.md)。 |

App 在自己的私有虛擬顯示上執行，不鏡像主螢幕，也不變更全域狀態列或 DPI 設定。背景原本隱藏的狀態列不會因開小窗而顯示。小窗支援單指操作；是否能開啟特定 App、顯示受保護內容或使用軟鍵盤，取決於系統、App 與輸入法。舊版 Android 原生小窗模式已停用；若舊小窗仍留在畫面上，請先關閉它。

## 常見問題

- **Android 13 顯示要切換 Shizuku 模式**：先在 Shizuku 停止 Root 模式，再使用「透過無線偵錯啟動」。切換前，側邊欄不會啟動 App 或將它搬到主畫面。
- **Shizuku 顯示「尚未授權」或「已授權，但服務尚未確認」**：到 Shizuku 的 **應用程式管理**確認 Freeform window 已獲准。若清單沒有這個 App，再停止並重新啟動 Shizuku 後授權。重啟會暫時中斷其他正在使用 Shizuku 的 App。
- **Pixel 顯示「此顯示不屬於 Freeform window」**：更新到最新正式版。自 v0.6.3 起，私有顯示與 App 啟動都由同一個已授權的 Shizuku 服務處理，修正舊版在無線偵錯下的顯示擁有者不一致問題。
- **切換全螢幕或小窗後，鍵盤沒跟上或被小窗蓋住**：先確認已更新至 v0.7.16 以上，並重新點一次目前畫面上的輸入框。若仍發生，回報時請附 Android 版本、App、鍵盤名稱，以及是「全螢幕 → 小窗」還是「小窗 → 全螢幕」。
- **顯示「系統未將既有 App 移入小窗」**：此裝置未能將原本的工作移到獨立顯示。Freeform window 不會再開另一份；你仍可從系統的最近使用清單回到原本的 App。

## 從原始碼建置 APK

在 Windows 準備 **PowerShell 7、JDK 17 以上、Android SDK Platform 36、Build Tools 36.0.0、NDK 28.2.13676358**，然後在專案根目錄執行：

~~~powershell
./sidebar/build.ps1 -Sdk 'C:\Android\Sdk'
~~~

APK 會輸出到 `dist/`，包含 `arm64-v8a` 與 `x86_64`，由本機測試金鑰簽署。APK 建置與執行不需要 Python。使用 `-GeometryTest` 可一併在 `sidebar/out/` 建置 ARM64 幾何測試程式。

Java 處理介面、手勢與 Shizuku 連線；C++ 計算小窗框線、吸附與 DPI。拖曳時先更新畫面位置與大小，放手後才貼角或重新配置虛擬顯示。手勢流程參考 [Mi-Freeform 3.0-preview](https://github.com/sunshine0523/Mi-Freeform/blob/3.0-preview/freeform-server/src/main/java/io/sunshine0523/freeform/ui/freeform/TouchListener.kt)，由本專案獨立實作。

## 歷史版本

- [歷史 APK 封存](https://github.com/YuNaiAFK/Freeform-window/releases/tag/archive-apks)：舊 APK 也可在 [GitHub Releases](https://github.com/YuNaiAFK/Freeform-window/releases) 依 `archive-v` 標籤個別下載。這些封存標籤對應當時的 APK，不是該版本的原始碼快照。
- [舊版 Magisk／KernelSU 模組與 Shizuku 腳本](https://github.com/YuNaiAFK/Freeform-window/tree/v0.4.2/dist) 僅供查閱，安裝新版 APK 不需要它們。
