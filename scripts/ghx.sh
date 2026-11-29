#!/usr/bin/env bash
# SpektraShot GitHub 推播橋接 (ghx)
#
# 為什麼需要這個腳本：
#   本機 DSH 沙箱禁止進程建立 pipe，git 的 remote-helper 子進程
#   (git-remote-https / pack-objects) 一啟動就 EPERM，所以
#   `git ls-remote` / `git push` / `gh auth setup-git` 全部失敗。
#   但 `gh api`（同一把 ticket 的 HTTPS 請求，走 Windows TCP stack）完全正常。
#
# 這個腳本用 GitHub REST API 完成 push，完全不啟用任何 git 子進程。
#
# F04 (R07): 不再把 token 持久化到明文檔。憑證完全交給
# gh keyring（~/.config/gh/hosts.yml 或 OS 密鑰櫃）；ghx.sh 只從
# `gh auth token` 在記憶中取得 token、export 成 GH_TOKEN 供本次執行
# 使用，永不寫回檔案。
#
# 用法：
#   scripts/ghx.sh status        # 顯示權限與 repo 狀態
#   scripts/ghx.sh push <dir>    # 把資料夾內容同步到 main（每檔一個 blob → tree → commit → ref）
#   scripts/ghx.sh api <path>    # 轉發 gh api
set -euo pipefail

export PATH="/c/Program Files/GitHub CLI:/c/Program Files/Git:$PATH"
export GH_CONFIG_DIR="${GH_CONFIG_DIR:-/d/666/.gh-config}"

REPO="${SPEKTRASHOT_REPO:-juhjuhx/spektrashot-android}"

die() { echo "ERROR: $*" >&2; exit 1; }

load_token() {
  # F04: 只從 gh keyring 讀取，不做任何持久化。
  if gh auth token >/dev/null 2>&1; then
    GH_TOKEN="$(gh auth token 2>/dev/null | tr -d '\r\n')"
    [ -n "$GH_TOKEN" ] || die "gh auth token 回傳空值"
    export GH_TOKEN
  else
    die "沒有可用 token。請先執行： gh auth login --web（keyring 憑證）"
  fi
}

cmd_status() {
  load_token
  local login branch vis
  login=$(gh api user --jq .login 2>/dev/null || echo "?")
  branch=$(gh api "repos/$REPO" --jq .default_branch 2>/dev/null || echo "?")
  vis=$(gh api "repos/$REPO" --jq 'if .private then "PRIVATE" else "PUBLIC" end' 2>/dev/null || echo "?")
  echo "REPO   = $REPO"
  echo "VIS    = $vis"
  echo "BRANCH = $branch"
  echo "LOGIN  = $login"
  echo "TOKEN  = ${GH_TOKEN:0:4}…${#GH_TOKEN} chars (keyring, not persisted)"
  echo "HEAD   = $(gh api "repos/$REPO/commits/$branch" --jq '.sha[0:12] + "  " + .commit.message' 2>/dev/null | head -1 || echo '?')"
}

# 以 API 推送整個資料夾。只送內容有變的 blob。
cmd_push() {
  local src="${1:-.}"
  [ -d "$src" ] || die "目錄不存在: $src"
  load_token
  local py
  py="$(command -v python || command -v python3 || true)"
  [ -n "$py" ] || die "需要 python 產生 tree JSON"
  "$py" "$(dirname "$0")/ghx_push.py" "$src" "$REPO"
}

cmd_api() { load_token; gh api "$@"; }

case "${1:-}" in
  status) shift; cmd_status "$@" ;;
  push)   shift; cmd_push "$@" ;;
  api)    shift; cmd_api "$@" ;;
  auth)   echo "F04: 不再提供明文 token 持久化。請用 gh auth login --web（keyring）。"; exit 1 ;;
  *) sed -n '2,25p' "$0"; exit 1 ;;
esac
