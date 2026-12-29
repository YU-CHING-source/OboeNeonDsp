# OboeNeonDsp — Android Ultra-Low Latency (<10ms) 16-Band ARM NEON IIR DSP

以 **Google Oboe (C++)** 與 **ARM NEON SIMD** 打造的 Android 超低延遲雙聲道 16-Band IIR DSP 音訊處理與串流播放專案。

## 主要特色

- **雙聲道獨立 16-Band IIR（共 32 個 Biquad 濾波器）**
  - 支援 6 種濾波器：`Peaking`、`Low-Shelf`、`High-Shelf`、`LPF`、`HPF`、`Notch`
  - 雙精度 (`double`) RBJ Audio EQ Cookbook 係數計算，確保低頻濾波精準度
  - 支援左右聲道獨立調整與 Stereo Link 連動
- **ARM NEON 4-Band Systolic 管線向量化**
  - 每 4 個串聯頻段打包進單一 `float32x4_t` 向量，以 `vextq_f32` + `vfmaq_f32` / `vfmsq_f32` 達成 100% 128-bit NEON 暫存器利用率
  - 係數與濾波器狀態全程常駐 NEON 暫存器、無分支快速路徑、ARM64 Flush-to-Zero (FTZ) 與 NEON Padé `tanh` 軟限幅保護
  - Wait-Free Seqlock + 256-sample 平滑係數插值，即時拖曳 EQ 零爆音、零阻塞
  - 附帶 `x86_64` 純量回退實作以便模擬器除錯
- **Google Oboe 超低延遲音訊引擎 (< 10ms)**
  - `AAudio` + `PerformanceMode::LowLatency` + `SharingMode::Exclusive`
  - 動態緩衝區鎖定 `2 * framesPerBurst`，支援藍牙 / USB DAC / 耳機熱插拔自動重建
  - 內建粉紅噪音、雙音、20Hz–20kHz 對數掃頻測試訊號產生器
- **多平台串流與 YouTube / YouTube Music 雙模式整合**
  - **官方 YouTube / YouTube Music 系統級背景 DSP（免 Root、無回音）**：透過 `AudioSessionReceiver` 監聽串流 App Session 或掛載 Global Mix，將 C++ 雙精度 16-Band IIR 頻響曲線即時映射至每聲道 32-Band `DynamicsProcessing`（突破官方 YouTube 封鎖 `AudioPlaybackCapture` 限制）
  - **內建 YouTube / YT Music 播放器**：內嵌 WebView 並自動掛載獨立左右聲道 16-Band `BiquadFilterNode` 鏈，邊看影片邊調音
  - **Media3 ExoPlayer 橋接**：支援 HLS (`.m3u8`)、MPEG-DASH (`.mpd`)、FLAC/AAC/MP3/Icecast 串流，透過 `SonicAudioProcessor` 自動對齊 Oboe 取樣率並以 `DirectByteBuffer` 零拷貝送入 C++ 無鎖環形緩衝區
  - **Android 10+ 外部 App 音訊擷取**：透過 `AudioPlaybackCapture` 前景服務即時處理支援擷取之串流平台音訊
- **Jetpack Compose Pro DSP Studio UI**
  - 即時對數頻響曲線（20Hz–20kHz）、延遲 / NEON / XRun 遙測與 L/R Peak 電平表

- **Google Chrome 擴充功能 (`chrome-extension/`)**
  - Manifest V3 `chrome.tabCapture` + Offscreen Document 背景音訊引擎，關閉彈出視窗或切換分頁時持續運作
  - 支援 **YouTube、YouTube Music、Spotify Web、SoundCloud、Netflix、Twitch** 等所有瀏覽器分頁，無 CORS 靜音問題、零回音
  - 完整雙聲道獨立 16-Band IIR（Peaking / Lo-Shelf / Hi-Shelf / LPF / HPF / Notch）、即時 L/R 電平表與**可滑鼠拖曳的 20Hz–20kHz 對數頻響圖**

## Chrome 擴充功能安裝方式

1. 開啟 Google Chrome，網址列輸入 `chrome://extensions/`
2. 開啟右上角「**開發人員模式**」
3. 點擊「**載入未封裝項目**」，選擇本專案中的 `chrome-extension` 資料夾（或解壓 Release 中的 `OboeNeonDsp-ChromeExtension-v1.0.0.zip`）
4. 開啟任意 YouTube / YT Music / Spotify 網頁，點擊工具列擴充圖示並按「**連線此分頁**」即可即時調音

## 開發環境需求

- Android Studio Ladybug+
- Android SDK API 35 (`minSdk 26`)
- Android NDK & CMake `3.22.1+`
- 建議於 ARM64 Android 實機執行以啟用完整 ARM NEON SIMD 與 AAudio Exclusive 低延遲路徑
