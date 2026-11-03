# ADR-003：Reprint 失效判定以 Native 為權威

- 狀態：Accepted
- 日期：2026-11-03
- 相關：R8-F03、`render/RenderCoordinator.kt`、`render/SpectralSession.kt`、`cpp/spektralab/jni/spektralab_jni.cpp`

## 脈絡

R7 的 `RenderCoordinator` 用 Kotlin 端的 `FilmRecipe.filmFingerprint()`
（一個整數雜湊）判斷「底片側參數是否改變」。
沒變就呼叫 `spk_reprint()` 重用 Native 保存的負片，只重跑印相；
變了就 `spk_render()` 全光譜重算。

問題是：**這個判斷是 Kotlin 猜的。**
SpektraLab 引擎自己知道哪些參數會讓負片失效
（例如 `filmExposure`、`developmentGamma`、`dirCouplers` 會，
`printExposure`、`magenta`、`yellow` 不會），但這個知識沒有回傳。

`spk_engine.h:210` 其實早就提供了介面：

```c
/* out_json receives {"invalidated": ..., "params": {...}}. */
spk_status spk_set_params(spk_session* session, const char* params_delta_json, char** out_json);
```

但 JNI 層傳的是 `nullptr`，把引擎的答案丟掉了。

## 決定

改由 Native 回報失效。新增 `nativeSetParamsWithInvalidation()`：

```cpp
JNI(jstring, nativeSetParamsWithInvalidation)(JNIEnv* env, jclass, jlong sessionHandle, jstring paramsJson) {
    char* outJson = nullptr;
    spk_status st = spk_set_params(session, json, &outJson);
    // failure: free then throw_status
    // success: NewStringUTF(outJson) then spk_string_free
}
```

Kotlin 側 `SpectralSession.applyRecipeWithInvalidation()` 回傳
`Boolean?` 語意（true=失效、false=可重用、null=沒問到）。
`RenderCoordinator` 的判定變成：

```kotlin
canReprint = hasRenderedOnce
    && lastFilmFingerprint == filmFp
    && persistentSourceKey == sourceKey
    && !nativeInvalidated
```

## 理由

1. **單一真相來源。** 失效規則寫在引擎裡，跟實際的計算依賴在一起。
   Kotlin 端的雜湊是它的複製品，兩者必然漂移——R7 就是漂移了。

2. **保留既有架構。** 沒有重寫渲染器，只把一個被丟棄的回傳值接回來。
   舊的 `nativeSetParams` 仍然存在，ABI 不變。

3. **失敗時優雅退化。** 若 `applyRecipeWithInvalidation` 拋例外，
   回落到舊的 `setParams`，`checkNativeInvalidation()` 在
   「沒問過」時回傳 false，行為與 R7 一致。不會因為 JNI 出錯而崩。

## 後果

- Kotlin 端**不引入 JSON 解析函式庫**。`parseInvalidated()` 用字串掃描
  找 `"invalidated"` 之後的 `true` 或 `1`。這是刻意的：
  為了一個布林值引入 gson/kotlinx-serialization 不值得（見 R8-F14 的教訓）。

- `filmFingerprint()` **保留**，作為第二道防線。兩者同時同意才走 reprint。

- 這個功能無法在本環境驗證是否真的判斷正確——需要實機拖動
  print 側滑桿，觀察 render route 徽章是否顯示「Paper Reprint」。
  標 `DEVICE_PENDING`。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 完全移除 `filmFingerprint()`，只信 Native | Native 若回報不準就無法發現；保留雙重檢查成本近乎零 |
| 在 Kotlin 端複製引擎的失效規則表 | 必然漂移，且引擎改規則時 Kotlin 不會被提醒 |
| 每次都 `spk_render()` 全重算 | 拖 slider 時從 ~hundreds ms 變成秒級，不可接受 |
