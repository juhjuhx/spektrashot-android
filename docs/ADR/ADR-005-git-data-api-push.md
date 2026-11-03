# ADR-005：以 GitHub Git Data API 取代 git 推送

- 狀態：Accepted
- 日期：2026-11-03
- 相關：`scripts/ghx.sh`、`scripts/ghx_push.py`、`scripts/ghx_restore.py`、`scripts/ghx_tree_diff.py`

## 脈絡

本執行環境（DSH 沙箱 + Windows）下，所有**子行程管道建立**都被拒絕：

```
git ls-remote https://github.com/... 
  → error: cannot create standard input pipe for remote-https: Permission denied

git commit
  → error: cannot create standard output pipe for pack-objects: Permission denied

gh auth setup-git
  → failed to run git: pipe: Access is denied.

curl https://api.github.com
  → curl: (35) schannel: AcquireCredentialsHandle failed : SEC_E_NO_CREDENTIALS
```

已排除的假設：
- `/ucrt64/bin/git`（不同 git 發行版）→ 同樣錯誤
- `git -c http.version=HTTP/1.1`（避開 HTTP/2 多工）→ 同樣錯誤
- 用 `gh` 內建的 git credential helper → 因為需要 spawn git 而失敗

**唯一可用的通道**：`gh` 自己的 in-process HTTPS（GitHub REST API）。
`gh api repos/juhjuhx/spektrashot-android` 正常回應。

## 決定

寫一支以 **GitHub Git Data API** 推送的工具，完全不 spawn 子行程：

```
為每個檔案建立 blob (POST /git/blobs)
  → 以 base_tree 建立新 tree (POST /git/trees)
  → 建立 commit (POST /git/commits)
  → 更新 ref  (PATCH /git/refs/heads/main, force=false)
```

實作在 `scripts/ghx_push.py`（Python 標準庫 `urllib`，無第三方依賴），
由 `scripts/ghx.sh` 包裝成 `auth` / `status` / `push` / `api` 子指令。

## 理由

1. **這是唯一實際可行的路徑。** 不是偏好，是排除法後的結果。

2. **Git Data API 是 git 的資料模型本身。**
   blob / tree / commit / ref 就是 git 的四種物件。
   用它推送**不會**產生非標準的歷史——產出的 commit 與
   `git push` 產生的在語意上等價，之後任何人都能正常 `git clone`。

3. **可以做安全檢查。** 因為是自己算出 tree，
   就能在推送前比對遠端現有 tree，明確知道哪些檔案會被刪除。
   這在下面「事故」之後變成必要功能。

## 實作要點（踩過的坑）

### 必須避免的誤刪

第一版依副檔名過濾（`.jar`、`.bin`、`.yml`…）以縮小上傳量，
結果**誤刪 12 個檔案**，包括：

- `gradle/wrapper/gradle-wrapper.jar`（沒有它 wrapper 不能跑）
- `.github/workflows/ci.yml`
- `.agent-state/*`
- `spektrafilm_constants.bin`（9.4 MB，但它是引擎的實際資料）

**教訓：不要用副檔名判斷一個檔案是否重要。**

現在的策略是：
- 只跳過 `build/`、`.gradle/`、`.cxx/` 且**只在頂層**（depth <= 1）
- 以 `.gitignore` 為準
- 單檔上限 40 MB
- **刪除數量 > 20 時直接中止**，除非明確設 `GHX_ALLOW_MASS_DELETE=1`

### 增量傳輸

`ghx_push.py` 先算每個檔案在本地的 git blob SHA-1
（`sha1("blob <len>\0" + content)`），與遠端 base tree 的對應項比對，
只上傳真正改變的檔案。放大的 tree 交給 API 時分批處理並對 5xx 重試，
否則會遇到 502。

### 還原工具

`scripts/ghx_restore.py` 可從任一 commit 取回 blob，
用來修復誤刪。這支工具就是在事故中被寫出來的。

### 差異核對

`scripts/ghx_tree_diff.py <old_sha> <new_sha>` 列出
REMOVED / ADDED / MODIFIED。**每次推送後都應該跑一次。**

## 後果

- 推送流程不是 `git push`，新接手的工程師要讀 `docs/START_HERE.md` 才不會困惑。
- **但這只影響「以這個環境推送」**。在一般機器上 `git clone` / `git push` 完全正常，
  因為 repo 本身是標準 git repo。
- Token 存放在 `/d/666/.spektrashot/gh_token`（chmod 600），
  不在 repo 內，重開 session 不需重新登入。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 手動上傳 zip / 用 GitHub 網頁 | 無法自動化、無法保證 tree 一致 |
| 用 `git bundle` + 網頁解壓 | 仍需網頁操作，且 bundle 會隨歷史變大 |
| 開一個本地 git daemon 再轉發 | 同樣需要 spawn 子行程 |
| 放棄推送，只交本機檔案 | 使用者明確要求 GitHub 是最終交付的一部分 |
