#!/usr/bin/env python3
"""SpektraShot ghx_push — 用 GitHub Git Data API 推送資料夾，完全不呼叫 git。

為什麼：DSH 沙箱禁止建立 pipe，git 的 remote-helper 與 pack-objects 一啟動
就 EPERM。gh api（HTTPS 直連）正常，所以改用 REST Git Data API 推送。

優化要点：
  * 先用 remote tree 的 blob sha 比對，只有內容不同的檔案才上傳 blob。
  * 樹太大時 GitHub 會回 502，所以分批建立子樹後再合成根樹。
  * 自動刪除遠端已消失的檔案。

用法: python ghx_push.py <src_dir> [owner/repo] [branch] [commit_message]
環境: GH_TOKEN
"""
import base64
import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.request

API = "https://api.github.com"
BATCH_FILES = 150


def load_token():
    t = os.environ.get("GH_TOKEN", "").strip()
    if not t:
        for p in (os.path.expanduser("~/.spektrashot/gh_token"),
                  "/d/666/.spektrashot/gh_token"):
            if os.path.exists(p):
                with open(p, encoding="utf-8") as f:
                    t = f.read().strip()
                if t:
                    break
    if not t:
        sys.exit("ERROR: 沒有 GH_TOKEN（先跑 scripts/ghx.sh auth）")
    return t


TOKEN = load_token()


def api(path, method="GET", payload=None, retries=4):
    url = API + path if path.startswith("/") else API + "/" + path
    data = None
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
    last = None
    for attempt in range(retries):
        req = urllib.request.Request(url, data=data, method=method)
        req.add_header("Authorization", "Bearer " + TOKEN)
        req.add_header("Accept", "application/vnd.github+json")
        req.add_header("X-GitHub-Api-Version", "2022-11-28")
        req.add_header("User-Agent", "spektrashot-ghx")
        if data:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                body = r.read().decode("utf-8")
                return json.loads(body) if body.strip() else {}
        except urllib.error.HTTPError as e:
            msg = e.read().decode("utf-8", "replace")[:600]
            last = "HTTP %s %s %s\n%s" % (e.code, method, path, msg)
            if e.code in (500, 502, 503, 504) or e.code == 429:
                time.sleep(2 * (attempt + 1))
                continue
            sys.exit(last)
        except Exception as e:  # noqa: BLE001
            last = "NET %s %s: %s" % (method, path, e)
            time.sleep(2 * (attempt + 1))
    sys.exit(last)


SKIP_DIRS = {".git", "build", ".gradle", ".cxx", ".idea", "node_modules",
             "__pycache__", ".kotlin", ".spektrashot"}
SKIP_EXT = {".apk", ".aab"}
# 只跳過「確定是產物」的副檔名。.jar / .so / .zip / .bin 可能是 repo 內容
# （gradle-wrapper.jar、libjpeg-turbo 的 javadoc zip、spektrafilm_constants.bin
#  都必須被追蹤），過去誤刪過一次，永遠不要只憑副檔名就排除。


def gitignore_patterns(root):
    pats = []
    p = os.path.join(root, ".gitignore")
    if os.path.exists(p):
        with open(p, encoding="utf-8", errors="replace") as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith("#") and not line.startswith("!"):
                    pats.append(line.rstrip("/"))
    return pats


def ignored(rel, pats):
    parts = rel.split("/")
    for pat in pats:
        if pat.startswith("*."):
            if parts[-1].endswith(pat[1:]):
                return True
        elif "/" not in pat and pat in parts:
            return True
        elif rel.startswith(pat):
            return True
    return False


def walk(root):
    pats = gitignore_patterns(root)
    out = []
    for dirpath, dirnames, filenames in os.walk(root):
        # 只跳過「頂層」的產物目錄；子目錄中的同名目錄可能是原始碼
        # （例如 libjpeg-turbo/build 已被上游 commit）→ 這裡用相對深度判斷。
        rel_dir = os.path.relpath(dirpath, root).replace("\\", "/")
        depth = 0 if rel_dir == "." else rel_dir.count("/") + 1
        keep = []
        for d in dirnames:
            if d == ".git":
                continue
            if d in (".spektrashot", ".kotlin", "__pycache__", ".idea"):
                continue
            # 頂層或第二層的 build/ 與 .gradle/ 視為產物；更深的保留
            if d in ("build", ".gradle", ".cxx") and depth <= 1:
                continue
            keep.append(d)
        dirnames[:] = keep
        for fn in filenames:
            if fn.lower().endswith("gh_token"):
                continue
            ext = os.path.splitext(fn)[1].lower()
            if ext in SKIP_EXT:
                continue
            full = os.path.join(dirpath, fn)
            rel = os.path.relpath(full, root).replace("\\", "/")
            if ignored(rel, pats):
                continue
            try:
                if os.path.getsize(full) > 40 * 1024 * 1024:
                    print("  skip large:", rel)
                    continue
            except OSError:
                continue
            out.append((rel, full))
    return sorted(out)


def git_blob_sha(data):
    """計算 git blob sha1，用於跳過未變更的檔案（不必上傳即可判斷）。"""
    h = hashlib.sha1()
    h.update(b"blob %d\0" % len(data))
    h.update(data)
    return h.hexdigest()


def main():
    src = sys.argv[1] if len(sys.argv) > 1 else "."
    repo = sys.argv[2] if len(sys.argv) > 2 else "juhjuhx/spektrashot-android"
    branch_arg = sys.argv[3] if len(sys.argv) > 3 else None
    msg = sys.argv[4] if len(sys.argv) > 4 else "R8: sync"

    info = api("repos/" + repo)
    branch = branch_arg or info["default_branch"]
    print("repo=%s branch=%s private=%s" % (repo, branch, info["private"]))

    ref = api("repos/%s/git/ref/heads/%s" % (repo, branch))
    parent_sha = ref["object"]["sha"]
    parent = api("repos/%s/git/commits/%s" % (repo, parent_sha))
    base_tree = parent["tree"]["sha"]
    print("parent=%s" % parent_sha[:12])

    base_items = {}
    tree = api("repos/%s/git/trees/%s?recursive=1" % (repo, base_tree))
    for e in tree.get("tree", []):
        if e["type"] == "blob":
            base_items[e["path"]] = e["sha"]

    files = walk(src)
    print("local=%d remote=%d" % (len(files), len(base_items)))

    entries = []
    uploaded = 0
    reused = 0
    for rel, full in files:
        with open(full, "rb") as f:
            raw = f.read()
        remote_sha = base_items.get(rel)
        want_sha = git_blob_sha(raw)
        if remote_sha == want_sha:
            entries.append({"path": rel, "mode": "100644", "type": "blob",
                            "sha": want_sha})
            reused += 1
            continue
        blob = api("repos/%s/git/blobs" % repo, "POST", {
            "content": base64.b64encode(raw).decode("ascii"),
            "encoding": "base64",
        })
        uploaded += 1
        entries.append({"path": rel, "mode": "100644", "type": "blob",
                        "sha": blob["sha"]})
    print("blobs: uploaded=%d reused=%d" % (uploaded, reused))

    if uploaded == 0 and len(entries) == len(base_items):
        print("✓ 無變更，跳過 commit")
        return

    # 根樹用 base_tree 繼承，只需送「新增/修改」與「刪除」。
    # 但 GitHub 對超大 tree payload 會 502，所以按目錄分組、分批送出。
    changed = [e for e in entries if base_items.get(e["path"]) != e["sha"]]
    deleted = [p for p in base_items if p not in {e["path"] for e in entries}]
    print("changed=%d deleted=%d" % (len(changed), len(deleted)))

    ops = list(changed)
    ops += [{"path": p, "mode": "100644", "type": "blob", "sha": None}
            for p in deleted]

    if deleted:
        # 安全閥：刪除超過 20 個檔案時停下來，避免又一次誤刪。
        print("將刪除 %d 個遠端檔案：" % len(deleted))
        for p in deleted[:30]:
            print("   -", p)
        if len(deleted) > 20 and os.environ.get("GHX_ALLOW_MASS_DELETE") != "1":
            sys.exit("ABORT: 刪除數量異常，設定 GHX_ALLOW_MASS_DELETE=1 才能繼續")

    tree_sha = None
    if len(ops) <= BATCH_FILES:
        payload = {"base_tree": base_tree if not deleted else None,
                   "tree": ops}
        if deleted:
            # 有刪除時不能用 base_tree 繼承（否則刪不掉），改送完整清單
            payload = {"tree": entries}
        res = api("repos/%s/git/trees" % repo, "POST", payload)
        tree_sha = res["sha"]
    else:
        # 大批次：完整樹分組建立
        res = api("repos/%s/git/trees" % repo, "POST", {"tree": entries[:BATCH_FILES]})
        tree_sha = res["sha"]
        idx = BATCH_FILES
        while idx < len(entries):
            chunk = entries[idx:idx + BATCH_FILES]
            res = api("repos/%s/git/trees" % repo, "POST",
                      {"base_tree": tree_sha, "tree": chunk})
            tree_sha = res["sha"]
            idx += BATCH_FILES
        # 最後補上刪除
        if deleted:
            res = api("repos/%s/git/trees" % repo, "POST",
                      {"base_tree": tree_sha,
                       "tree": [{"path": p, "mode": "100644", "type": "blob",
                                 "sha": None} for p in deleted]})
            tree_sha = res["sha"]

    if tree_sha == base_tree:
        print("✓ 樹內容相同，跳過 commit")
        return

    commit = api("repos/%s/git/commits" % repo, "POST", {
        "message": msg,
        "tree": tree_sha,
        "parents": [parent_sha],
    })
    api("repos/%s/git/refs/heads/%s" % (repo, branch), "PATCH",
        {"sha": commit["sha"], "force": False})
    print("✓ pushed: %d files, %d uploaded" % (len(entries), uploaded))
    print("  commit: %s" % commit["sha"])
    print("  url: https://github.com/%s/commit/%s" % (repo, commit["sha"]))


if __name__ == "__main__":
    main()
