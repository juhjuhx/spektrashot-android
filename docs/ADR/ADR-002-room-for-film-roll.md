# ADR-002：Film Roll 用 Room，配方暫留 SharedPreferences

- 狀態：Accepted
- 日期：2026-11-03
- 相關：R8.1、`library/FilmRoll*.kt`、`model/RecipeRepository.kt`

## 脈絡

R7 的配方用 `SharedPreferences` 存一個 `JSONArray`：
key `saved_recipes_v2`，每個元素 `{id, name, recipeJson, createdAt, updatedAt}`。

R8.1 要引入 Film Roll：一卷有 ID、名稱、底片型號、ISO、片幅、配方、
建立時間、Frame 數、Frame 順序、封面、狀態；每格 Frame 又關聯一張照片
（原圖 URI、成片 URI、配方快照、拍攝時間、渲染狀態）。

若沿用同一手法（把整卷塞進一個 JSONArray），會遇到：
- 每次改一格要重寫整卷 JSON
- 無法查詢「這卷還缺哪幾格」
- 無法在 Contact Sheet 時只取縮圖欄位
- 資料量成長後 SharedPreferences 載入會阻塞主執行緒

## 決定

**Film Roll、照片、Frame、配方快照、Contact Sheet 全部用 Room。**

`RecipeRepository` **暫時不動**，保留 SharedPreferences 實作。

## 理由

1. **資料形狀不同。** 配方是幾十筆、整筆讀整筆寫、無關聯。
   Film Roll 是「卷 → Frame → 照片」的三層關聯，加上時間範圍查詢、
   聚合計數、部分欄位投影。這是關聯式資料庫的工作。

2. **遷移有風險但可控。** 配方是目前唯一有使用者資料的地方。
   同一個 release 同時改儲存引擎與資料模型，會讓「資料不見了」
   的排查變成兩件事（是遷移寫錯，還是模型對錯？）。
   先讓 Film Roll 在新的、空的資料表上跑穩，再回頭做配方遷移。

3. **相容層很便宜。** 兩套儲存並存不需要任何橋接程式碼——
   它們管的是不同資料。等 R9 再做一次性遷移。

## 實作要點

- `FilmRollDatabase` 是 `@Database(version = 2)` 的單例。
  `INSTANCE` 必須是 `@Volatile` 的 **companion 物件欄位**。
  第一版誤寫成實例欄位，導致每次 `getInstance()` 都開一條新連線
  （R8-F13）。
- `MIGRATION_1_2` 除了建 `recipe_snapshots` 與 `contact_sheets`，
  還補上了外鍵索引：`index_photos_rollId`、`index_photos_captureTimestamp`、
  `index_roll_frames_rollId`、`index_roll_frames_photoId`、
  `index_contact_sheets_rollId`。Room 會對未建索引的外鍵欄位發出警告。
- 外鍵策略：`photos.rollId → film_rolls` 用 `SET_NULL`（刪卷不刪照片），
  `roll_frames.rollId → film_rolls` 用 `CASCADE`（框架屬於卷）。
  這個差異是刻意的：照片是使用者資產，卷是組織方式。

## 後果

- 需要 `kotlin-kapt` 插件。缺它 Room 不會生成 `*_Impl`，
  而且**沒有編譯錯誤**，只有在執行時 `Room.databaseBuilder()` 才會炸。
  這是 R8-F12。
- `FilmRollRepository` 需要自己持有 `CoroutineScope` 給 MainSafe 包裝用，
  因為那些包裝函式不是 `suspend`（R8-F08）。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 繼續用 JSON 檔（不用 Room） | 關聯查詢與部分投影都做不到，Contact Sheet 會整卷載入記憶體 |
| 用 SQLite 裸 SQL | Room 的 migration 檢查與編譯期驗證有實際價值 |
| 同時遷移配方到 Room | 把兩件有風險的事綁在一起，排查成本翻倍 |
| 用 DataStore 存 Film Roll | DataStore 適合 key-value 單值，不適合關聯資料 |
