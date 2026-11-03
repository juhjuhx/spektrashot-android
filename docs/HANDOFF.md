# Handoff — SpektraShot Android

**交棒時間**：2026-11-03
**目前里程碑**：R8.0 完成（審查 + P0/P1 修正），R8.1–R8.4 資料層就緒但 UI 未接線

---

## 1. 起點

| 項目 | 值 |
| --- | --- |
| Repo | https://github.com/juhjuhx/spektrashot-android（PRIVATE） |
| 基線 main | `8f36a4a30d3dd2dd413885f942d53f5ad728e9d2`（R7 交付） |
| R7 APK commit | `cea60d2` |
| R7 APK SHA-256 | `062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358` |
| R7 CI | run [41556719918](https://github.com/juhjuhx/spektrashot-android/actions/runs/41556719918) SUCCESS |
| 工作目錄 | `D:\666\spektrashot-canonical` |

---

## 2. 這一輪做了什麼

### 2.1 審查

產出 `docs/R8_REVIEW_FINDINGS.md`，14 條 finding：

| 級別 | 總數 | 已修 | 未解 |
| --- | --- | --- | --- |
| P0 | 2 | 2 | 0 |
| P1 | 7 | 7 | 0 |
| P2 | 5 | 3 | 2 |

兩條未解的 P2 都是**刻意**不改：
- **R8-F10** JNI 全域 result slot：目前所有渲染都走同一個 `renderExecutor`，
  序列化本身就保證安全。在還沒有平行渲染需求時改 ABI 是負收益。
- **R8-F14** `DeviceBenchmark` 用了 `gson`，而 R7 沒有這個依賴。
  需要改用 `org.json`，但該檔尚未接進任何路徑，所以暫不阻塞。

OCR（Alibaba Open Code Review）標記 `NOT_RUN`：npm 安裝被封鎖（EPERM），
且沒有可授權的 Provider 處理私有原始碼。改用本地獨立審查，**不計入 OCR**。

### 2.2 P0 修正

**P0-A MediaStore 假成功**（`ui/SpektraShotViewModel.kt`）
`openOutputStream()` 回傳 null 時，原本仍會把 item 標成成功並發布。
現在：取不到 stream 就清理該 MediaStore entry 並回傳 false；
寫入包在 `out.use{}` 內並 `flush()`；`IS_PENDING=0` 只在寫入成功後才更新；
catch 分支也清理未完成的 entry。

> 注意：這個修法的第一版本身有型別錯誤（用 `Boolean` 冒充 `OutputStream`），
> 是型別檢查抓出來的。見 R8_REVIEW_FINDINGS 的註記。

**P0-B README / 授權**（`README.md`、`THIRD_PARTY_NOTICES.md`）
原本寫「Camera2 MVP / OpenGL ES 3.0 LUT / Apache-2.0」。實際是
CameraX + Camera2 Interop、Vulkan Compute、SpektraLab C++20。
授權改為分層說明：App 骨架 Apache-2.0、SpektraLab 與 JNI 橋接
GPL-3.0-or-later、spektrafilm profiles CC BY-SA 4.0、libjpeg-turbo
IJG/BSD/zlib、volk MIT。發行的 APK 整體以 GPL-3.0-or-later 散布。

### 2.3 P1 修正

| ID | 內容 | 檔案 |
| --- | --- | --- |
| R8-F03 | Reprint 判定改由 Native `spk_set_params` 的 `out_json` 決定 | `spektralab_jni.cpp`、`SpektraLabEngine.java`、`SpectralSession.kt`、`RenderCoordinator.kt` |
| R8-F04 | Source cache 加位元組預算與 `trimSourceCache()` | `RenderCoordinator.kt` |
| R8-F05 | `RecipeRepository.rename()` 同步 `recipeJson` 內的 `recipeName` | `RecipeRepository.kt` |
| R8-F06 | 匯出前以 `inJustDecodeBounds` + `inSampleSize` 套用像素預算 | `RenderCoordinator.kt` |
| R8-F07 | `DngCreator` 補上 `CaptureResult`（原本用錯建構子，DNG 色彩資料全預設） | `DngCaptureSession.kt` |
| R8-F08 | `FilmRollRepository` 的 `withContext` 誤用在非 suspend 函式 | `FilmRollRepository.kt` |
| R8-F09 | `RawCaptureCapabilities` 把 `List` 當 `Array` 用 | `RawCaptureCapabilities.kt` |

R8-F03 的關鍵：`spk_engine.h:210` 早就寫明 `out_json` 會回
`{"invalidated": ..., "params": {...}}`，但 JNI 傳的是 `nullptr`，
把引擎權威的失效判斷丟掉了。新增 `nativeSetParamsWithInvalidation()`，
舊的 `nativeSetParams` 保留以維持 ABI 相容。

### 2.4 R8 新增模組

| 里程碑 | 檔案 | 狀態 |
| --- | --- | --- |
| R8.1 | `library/FilmRollEntity.kt`、`FilmRollDao.kt`、`FilmRollDatabase.kt`、`FilmRollRepository.kt` | CODE_DONE |
| R8.2 | `library/ContactSheetCompositor.kt`、`ContactSheetRepository.kt`、`ContactSheetEntity.kt` | CODE_DONE |
| R8.3 | `model/FilmRecipe.kt`（schema v3）、`finish/OutputComposition.kt` | CODE_DONE |
| R8.4 | `camera/RawCaptureCapabilities.kt`、`DngCaptureSession.kt`、`RawInputModule.kt` | CODE_DONE |

---

## 3. 驗證狀態

| 檢查 | 結果 |
| --- | --- |
| `python scripts/kotlin_check.py` | **PASS**（32 Kotlin + 1 Java；1318 條診斷全歸因於 11 個未快取的 AndroidX/Compose 函式庫） |
| `python scripts/bracecheck.py` | PASS |
| `./gradlew assembleDebug` | **BLOCKED** — 沙箱拒絕 `CreatePipe` |
| NDK build | **BLOCKED** — 同上 |
| 實機測試 | **DEVICE_PENDING** |

Gradle 的 `CreatePipe error=5` 是**執行環境**限制，不是專案缺陷。
在一般機器或 CI 上不會發生。判定方式見 `docs/BUILDING.md` §7.1。

**因此：本輪沒有任何 APK 產出。** 不要把它寫成已建置。

---

## 4. 下一步（明確的單一動作）

> 把 Film Roll、Contact Sheet、OutputComposition 接進
> `SpektraShotViewModel` 與 `MainActivity` 導航，
> 讓使用者真的能走完「建立底片卷 → 拍攝 → 加入 Frame → 查看整卷 → 出接觸印相」。

具體切片順序：

1. `MainActivity` 導航加 `roll_list` / `roll_detail` / `contact_sheet` 路由
2. `SpektraShotViewModel` 持有 `FilmRollRepository`、`ContactSheetRepository`
3. `processCapturedFile` 成功後呼叫 `addPhotoToRoll()`（需有 active roll）
4. `renderExport()` 接 `OutputComposition.compose()`
5. Roll 詳情頁用 Coil 讀縮圖
6. 每步跑 `python scripts/kotlin_check.py`

---

## 5. 送上去

```sh
bash scripts/ghx.sh status
bash scripts/ghx.sh push
python scripts/ghx_tree_diff.py 8f36a4a30d3d <new_sha>
```

`ghx_push.py` 走 GitHub Git Data API，不需要 git 子行程。
推完一定核對 diff，確認沒有誤刪。

---

## 6. 會被問到的三個問題

**Q：為什麼沒有 APK？**
A：本執行環境封鎖子行程管道（`CreatePipe error=5`），Gradle 守護行程
無法啟動。這與專案本身無關。`ghx.sh` 能推送、`kotlin_check.py` 能驗型別，
但編譯成 APK 需要一個正常環境或 CI。

**Q：R8.1 算完成了嗎？**
A：不算。資料層完成且通過型別檢查，但使用者點不到那個畫面。
依 `AGENTS.md` §9，要有第 5 條（使用者能走到）才算完成。

**Q：效能有變好嗎？**
A：不知道。沒有實機，所有效能數字都是 `DEVICE_PENDING`。
本輪做的是**記憶體安全**（像素預算、快取上限），不是速度優化。
