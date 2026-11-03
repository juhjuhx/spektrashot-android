#!/usr/bin/env python3
"""從指定 commit 還原被誤刪的 blob 到本機路徑。

用法: python ghx_restore.py <commit_sha> <path1> [path2 ...]
"""
import base64
import json
import os
import sys
import urllib.request

TOKEN_PATH = r"D:\666\.spektrashot\gh_token"
REPO = "juhjuhx/spektrashot-android"
ROOT = r"D:\666\spektrashot-canonical"


def api(path):
    with open(TOKEN_PATH, encoding="utf-8") as f:
        tok = f.read().strip()
    req = urllib.request.Request("https://api.github.com" + path)
    req.add_header("Authorization", "Bearer " + tok)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "spektrashot-ghx")
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read())


def main():
    sha = sys.argv[1]
    paths = sys.argv[2:]
    tree = api("/repos/%s/git/trees/%s?recursive=1" % (REPO, sha))
    wanted = {e["path"]: e["sha"] for e in tree["tree"]
              if e["type"] == "blob" and e["path"] in paths}
    missing = [p for p in paths if p not in wanted]
    if missing:
        print("警告：以下路徑在該 commit 不存在:", missing)

    for path, blob_sha in wanted.items():
        blob = api("/repos/%s/git/blobs/%s" % (REPO, blob_sha))
        raw = base64.b64decode(blob["content"])
        dest = os.path.join(ROOT, path.replace("/", os.sep))
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        with open(dest, "wb") as f:
            f.write(raw)
        print("  restored %6d bytes  %s" % (len(raw), path))


if __name__ == "__main__":
    main()
