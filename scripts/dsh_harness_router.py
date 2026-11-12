#!/usr/bin/env python3
"""DSH Builder Harness H1: fail-closed model route + durable checkpoints.

This tool DOES NOT call an LLM, GitHub Actions, or DSH GUI. Use DSH's
documented Python SDK only after an operator configures real model ids.
Python 3.10+, standard library only.
"""
from __future__ import annotations

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone, timedelta
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tempfile

RISK_MIN_TIER = {"low": 1, "medium": 2, "high": 3, "critical": 4}
MODES = {"one_shot", "long_cycle"}
VERDICTS = {"IMPLEMENTED_AND_VERIFIED", "IMPLEMENTED_PARTIAL", "BLOCKED_WITH_HANDOFF"}
TASK_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.-]{0,99}$")
SHA_RE = re.compile(r"^[0-9a-f]{40}$")
SENSITIVE_RE = re.compile(r"(?i)(?:gh[opusr]_[A-Za-z0-9]{12,}|sk-[A-Za-z0-9_-]{12,}|bearer\s+[A-Za-z0-9._~-]{12,})")


class ContractError(ValueError):
    pass


def load_json(path: str | Path) -> dict:
    with Path(path).open("r", encoding="utf-8") as f:
        value = json.load(f)
    if not isinstance(value, dict):
        raise ContractError("JSON root must be an object")
    return value


def canonical_bytes(value: dict) -> bytes:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def validate_task(task: dict) -> None:
    if task.get("schemaVersion") != 1:
        raise ContractError("unsupported task schemaVersion")
    name = task.get("taskId")
    if not isinstance(name, str) or TASK_ID_RE.fullmatch(name) is None:
        raise ContractError("invalid taskId")
    if task.get("riskLevel") not in RISK_MIN_TIER:
        raise ContractError("invalid riskLevel")
    if task.get("mode") not in MODES:
        raise ContractError("invalid mode")
    if not isinstance(task.get("kind"), str) or not task["kind"]:
        raise ContractError("missing kind")
    allowed = task.get("allowedPaths")
    if not isinstance(allowed, list) or not allowed:
        raise ContractError("allowedPaths must have at least one repo-relative file")
    for p in allowed:
        if not isinstance(p, str) or not p or "\\" in p or ":" in p:
            raise ContractError("allowedPaths must use repo-relative POSIX syntax")
        path = PurePosixPath(p)
        if path.is_absolute() or ".." in path.parts or "." == p:
            raise ContractError("invalid allowedPath: " + p)


def parse_checked_at(s: object, now: datetime) -> bool:
    if not isinstance(s, str):
        return False
    try:
        t = datetime.fromisoformat(s.replace("Z", "+00:00"))
    except ValueError:
        return False
    if t.tzinfo is None:
        return False
    age = now - t.astimezone(timezone.utc)
    return timedelta(0) <= age <= timedelta(hours=24)


def choose_model(task: dict, registry: dict, *, now: datetime | None = None) -> dict:
    validate_task(task)
    if registry.get("schemaVersion") != 1 or not isinstance(registry.get("profiles"), list):
        raise ContractError("invalid model registry")
    now = now or datetime.now(timezone.utc)
    required = RISK_MIN_TIER[task["riskLevel"]]
    candidates = []
    for p in registry["profiles"]:
        if not isinstance(p, dict) or p.get("enabled") is not True:
            continue
        if p.get("tier") not in (1, 2, 3, 4) or p["tier"] < required:
            continue
        if task["kind"] not in p.get("capabilities", []):
            continue
        if task["mode"] not in p.get("modes", []):
            continue
        if not all(isinstance(p.get(k), str) and p[k].strip() for k in ("id", "provider", "model")):
            continue
        if p.get("health") != "ready" or p.get("quota") != "ok":
            continue
        if not parse_checked_at(p.get("checkedAt"), now):
            continue
        budget = task.get("estimatedContextTokens")
        cap = p.get("maxContextTokens")
        if budget is not None and (not isinstance(budget, int) or budget <= 0):
            raise ContractError("estimatedContextTokens must be positive")
        if budget is not None and (not isinstance(cap, int) or budget >= int(cap * 0.70)):
            continue  # no known safe headroom
        candidates.append(p)
    if not candidates:
        raise ContractError("ROUTING_BLOCKED: no fresh, eligible, quota-ready exact provider/model")
    winner = min(candidates, key=lambda p: (p.get("costRank", 999), p["tier"], p["id"]))
    return {
        "taskId": task["taskId"],
        "mode": task["mode"],
        "profile": winner["id"],
        "tier": winner["tier"],
        "provider": winner["provider"],
        "model": winner["model"],
        "reasoningEffort": winner.get("reasoningEffort"),
        "maxSlices": 1 if task["mode"] == "one_shot" else 4,
        "needsCheckpointBeforeRotation": True,
    }


@contextmanager
def exclusive_lock(path: Path):
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        fd = os.open(str(path), os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError as ex:
        raise ContractError(f"STATE_LOCKED: {path}; inspect stale lock before manual removal") from ex
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(f"pid={os.getpid()}\n")
        yield
    finally:
        path.unlink(missing_ok=True)


def write_atomic(path: Path, payload: bytes):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile(mode="wb", dir=path.parent, prefix=".checkpoint-", delete=False) as f:
            tmp_path = Path(f.name)
            f.write(payload)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp_path, path)
        tmp_path = None
        if hasattr(os, "O_DIRECTORY"):
            try:
                fd = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
                try:
                    os.fsync(fd)
                finally:
                    os.close(fd)
            except OSError:
                pass  # Windows / FS without directory sync; file is still flushed
    finally:
        if tmp_path:
            tmp_path.unlink(missing_ok=True)


def verify_current_git(worktree: str, expected_sha: str) -> None:
    if not isinstance(worktree, str) or not worktree:
        raise ContractError("missing worktree")
    if not isinstance(expected_sha, str) or SHA_RE.fullmatch(expected_sha) is None:
        raise ContractError("headSha must be full lowercase 40-char Git SHA")
    if not Path(worktree).is_dir():
        raise ContractError("worktree not found; cannot claim exact HEAD")
    try:
        proc = subprocess.run(
            ["git", "-C", worktree, "rev-parse", "HEAD"],
            capture_output=True, text=True, timeout=15, check=False
        )
    except (OSError, subprocess.TimeoutExpired) as ex:
        raise ContractError("git HEAD unavailable") from ex
    if proc.returncode != 0 or proc.stdout.strip() != expected_sha:
        raise ContractError("RECONCILIATION_REQUIRED: handoff headSha != real worktree HEAD")


def checkpoint(handoff: dict, store: str | Path) -> Path:
    if handoff.get("schemaVersion") != 1:
        raise ContractError("unsupported handoff schemaVersion")
    task_id = handoff.get("taskId")
    if not isinstance(task_id, str) or TASK_ID_RE.fullmatch(task_id) is None:
        raise ContractError("invalid handoff taskId")
    if handoff.get("status") not in VERDICTS:
        raise ContractError("invalid handoff status")
    if not isinstance(handoff.get("branch"), str) or not handoff["branch"]:
        raise ContractError("missing branch")
    if not isinstance(handoff.get("nextExactAction"), str) or not handoff["nextExactAction"].strip():
        raise ContractError("missing nextExactAction")
    if not isinstance(handoff.get("commandsExecuted"), list):
        raise ContractError("commandsExecuted must be an array (possibly empty)")
    if handoff["status"] == "IMPLEMENTED_AND_VERIFIED":
        commands = handoff["commandsExecuted"]
        if not commands or not any(isinstance(c, dict) and c.get("exitCode") == 0 for c in commands):
            raise ContractError("verified claim requires at least one successful recorded command")
    verify_current_git(handoff.get("worktree"), handoff.get("headSha"))
    if SENSITIVE_RE.search(json.dumps(handoff, ensure_ascii=False)):
        raise ContractError("handoff may contain a token; redact before checkpoint")
    store = Path(store)
    path = store / (task_id + ".json")
    wrapper = {
        "payload": handoff,
        "sha256": hashlib.sha256(canonical_bytes(handoff)).hexdigest(),
        "writtenAt": datetime.now(timezone.utc).isoformat(),
    }
    with exclusive_lock(store / (task_id + ".lock")):
        write_atomic(path, json.dumps(wrapper, ensure_ascii=False, indent=2).encode("utf-8") + b"\n")
        journal = store / "events.jsonl"
        event = {"taskId": task_id, "sha256": wrapper["sha256"], "headSha": handoff["headSha"], "writtenAt": wrapper["writtenAt"]}
        with journal.open("a", encoding="utf-8") as f:
            f.write(json.dumps(event, ensure_ascii=False) + "\n")
            f.flush()
            os.fsync(f.fileno())
    return path


def resume(store: str | Path, task_id: str) -> dict:
    if TASK_ID_RE.fullmatch(task_id) is None:
        raise ContractError("invalid taskId")
    record = load_json(Path(store) / (task_id + ".json"))
    payload = record.get("payload")
    if not isinstance(payload, dict) or hashlib.sha256(canonical_bytes(payload)).hexdigest() != record.get("sha256"):
        raise ContractError("checkpoint corrupted or modified")
    keep = ["schemaVersion", "contextVersion", "taskId", "status", "repo", "worktree",
            "branch", "headSha", "dirtyPaths", "modelRoute", "completedSlice",
            "changedPaths", "decisions", "invariants", "openDefects", "blockers",
            "lastFailure", "nextExactAction", "expectedResult", "evidenceUrls"]
    return {
        "sourceCheckpointSha256": record["sha256"],
        "requiresBootReconcile": True,
        "instruction": "Read AGENTS.md, check current Git HEAD/status and Issue #24 before coding; checkpoint before /compact.",
        "handoff": {k: payload[k] for k in keep if k in payload},
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    rt = sub.add_parser("route", help="choose a configured model; no API calls")
    rt.add_argument("--task", required=True)
    rt.add_argument("--registry", required=True)
    cp = sub.add_parser("checkpoint", help="validate Git HEAD and persist a handoff")
    cp.add_argument("--handoff", required=True)
    cp.add_argument("--store", required=True)
    rs = sub.add_parser("resume", help="emit deterministic compact context for next session")
    rs.add_argument("--task-id", required=True)
    rs.add_argument("--store", required=True)
    args = parser.parse_args(argv)
    try:
        if args.command == "route":
            result = choose_model(load_json(args.task), load_json(args.registry))
        elif args.command == "checkpoint":
            result = {"checkpointPath": str(checkpoint(load_json(args.handoff), args.store))}
        else:
            result = resume(args.store, args.task_id)
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    except (ContractError, OSError, ValueError, json.JSONDecodeError) as ex:
        print(json.dumps({"status": "BLOCKED_WITH_HANDOFF", "error": str(ex)}, ensure_ascii=False), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
