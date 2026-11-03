#!/usr/bin/env python3
"""比對兩個 GitHub tree 的差異（用於驗證 ghx push 沒有誤刪檔案）。"""
import json
import os
import sys
import urllib.request

TOKEN_PATH = r"D:\666\.spektrashot\gh_token"
REPO = "juhjuhx/spektrashot-android"


def api(path):
    with open(TOKEN_PATH, encoding="utf-8") as f:
        tok = f.read().strip()
    req = urllib.request.Request("https://api.github.com" + path)
    req.add_header("Authorization", "Bearer " + tok)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "spektrashot-ghx")
    with urllib.request.urlopen(req, timeout=90) as r:
        return json.loads(r.read())


def blobs(treeish):
    t = api("/repos/%s/git/trees/%s?recursive=1" % (REPO, treeish))
    return {e["path"]: e["sha"] for e in t["tree"] if e["type"] == "blob"}


def main():
    old, new = sys.argv[1], sys.argv[2]
    a, b = blobs(old), blobs(new)
    print("old blobs: %d   new blobs: %d" % (len(a), len(b)))
    removed = sorted(set(a) - set(b))
    added = sorted(set(b) - set(a))
    modified = sorted(p for p in set(a) & set(b) if a[p] != b[p])
    print("\n=== REMOVED (%d) ===" % len(removed))
    for p in removed:
        print("  -", p)
    print("\n=== ADDED (%d) ===" % len(added))
    for p in added:
        print("  +", p)
    print("\n=== MODIFIED (%d) ===" % len(modified))
    for p in modified:
        print("  ~", p)


if __name__ == "__main__":
    main()
