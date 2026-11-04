#!/usr/bin/env python3
"""Per-file Contents-API pusher for SpektraShot R8 feature branch.
GETs current blob sha (if any), then PUTs each changed file (bypasses trees API 404 quirk)."""
import base64, json, os, sys, urllib.request, urllib.error

API = "https://api.github.com"
REPO = "juhjuhx/spektrashot-android"
BRANCH = "feat/r8-batch-development"

def load_token():
    t = os.environ.get("GH_TOKEN", "").strip()
    if not t:
        for p in (os.path.expanduser("~/.spektrashot/gh_token"), "/d/666/.spektrashot/gh_token"):
            if os.path.exists(p):
                with open(p, encoding="utf-8") as f:
                    t = f.read().strip()
                if t:
                    break
    if not t:
        sys.exit("ERROR: no GH_TOKEN")
    return t

TOKEN = load_token()
HEADERS = {"Authorization": "token " + TOKEN, "Accept": "application/vnd.github+json"}

def api_get(path):
    url = f"https://api.github.com/repos/{REPO}/contents/{path}?ref={BRANCH}"
    req = urllib.request.Request(url, headers=HEADERS)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return 404, None
        return e.code, None

def api_put(path, payload):
    url = f"https://api.github.com/repos/{REPO}/contents/{path}"
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers={**HEADERS, "Content-Type": "application/json"}, method="PUT")
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()[:500]

def main():
    src = sys.argv[1] if len(sys.argv) > 1 else "."
    msg = sys.argv[2] if len(sys.argv) > 2 else "R8: sync"
    files = []
    for root, dirs, fs in os.walk(src):
        dirs[:] = [d for d in dirs if d not in (".git", "build", ".gradle", ".cxx", ".idea", "node_modules")]
        for f in fs:
            full = os.path.join(root, f)
            rel = os.path.relpath(full, src).replace(os.sep, "/")
            if any(ext in rel for ext in (".apk", ".dex", ".o", ".a", ".so", ".png", ".jpg", ".jar", ".zip", ".tar.gz")):
                continue
            files.append(rel)
    files.sort()
    print(f"{len(files)} files to check on {REPO}/{BRANCH}")
    changed = 0
    skipped = 0
    for rel in files:
        full = os.path.join(src, rel)
        with open(full, "rb") as fh:
            raw = fh.read()
        b64 = base64.b64encode(raw).decode("ascii")
        code, cur = api_get(rel)
        if code == 200 and cur is not None:
            # Compare actual content (Contents API stores base64-encoded raw file)
            import base64 as _b64
            remote_raw = _b64.b64decode(cur.get("content", ""))
            if remote_raw == raw:
                skipped += 1
                continue
            payload = {"message": msg, "content": b64, "branch": BRANCH, "sha": cur.get("sha")}
        else:
            payload = {"message": msg, "content": b64, "branch": BRANCH}
        code, body = api_put(rel, payload)
        if code in (200, 201):
            changed += 1
            print(f"  OK   {rel} ({code})")
        else:
            print(f"  FAIL {rel} ({code}) {body[:120]}")
    print(f"\nDone: {changed} changed, {skipped} unchanged on {BRANCH}")

if __name__ == "__main__":
    main()
