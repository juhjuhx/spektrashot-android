"""Offline contract tests; no DSH tokens, APK or device access needed."""
from datetime import datetime, timedelta, timezone
from pathlib import Path
import hashlib
import json
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from dsh_harness_router import ContractError, checkpoint, choose_model, resume, validate_task


class HarnessContractTest(unittest.TestCase):
    def task(self, **kw):
        val = dict(schemaVersion=1, taskId="SPK-TEST-1", kind="bugfix", riskLevel="medium",
                   mode="one_shot", allowedPaths=["app/src/main/java/X.kt"])
        val.update(kw)
        return val

    def profiles(self):
        now = datetime.now(timezone.utc).isoformat()
        return {"schemaVersion": 1, "profiles": [
            dict(id="economy", tier=1, provider="dsh", model="small", enabled=True, health="ready",
                 quota="ok", checkedAt=now, costRank=1, capabilities=["bugfix"], modes=["one_shot"]),
            dict(id="strong", tier=3, provider="dsh", model="large", enabled=True, health="ready",
                 quota="ok", checkedAt=now, costRank=3, capabilities=["bugfix","native"], modes=["one_shot","long_cycle"]),
            dict(id="architecture", tier=4, provider="dsh", model="xl", enabled=True, health="ready",
                 quota="ok", checkedAt=now, costRank=4, capabilities=["bugfix","native"], modes=["one_shot","long_cycle"])
        ]}

    def test_medium_bug_routes_to_eligible_strong_not_small(self):
        result = choose_model(self.task(), self.profiles())
        self.assertEqual(result["profile"], "strong")
        self.assertEqual(result["maxSlices"], 1)

    def test_critical_long_cycle_requires_architecture(self):
        result = choose_model(self.task(riskLevel="critical",mode="long_cycle"), self.profiles())
        self.assertEqual(result["profile"], "architecture")
        self.assertEqual(result["maxSlices"], 4)

    def test_fail_closed_on_stale_health(self):
        p = self.profiles()
        for row in p["profiles"]:
            row["checkedAt"] = (datetime.now(timezone.utc)-timedelta(days=3)).isoformat()
        with self.assertRaisesRegex(ContractError, "ROUTING_BLOCKED"):
            choose_model(self.task(), p)

    def test_fail_closed_on_missing_real_model_id(self):
        p = self.profiles()
        for row in p["profiles"]:
            row["model"] = None
        with self.assertRaisesRegex(ContractError, "ROUTING_BLOCKED"):
            choose_model(self.task(), p)

    def test_quota_exhaustion_switches_up_or_blocks(self):
        p = self.profiles()
        p["profiles"][1]["quota"] = "exhausted"
        self.assertEqual(choose_model(self.task(),p)["profile"], "architecture")
        p["profiles"][2]["quota"] = "exhausted"
        with self.assertRaisesRegex(ContractError,"ROUTING_BLOCKED"):
            choose_model(self.task(),p)

    def test_context_estimate_requires_known_headroom(self):
        p = self.profiles()
        self.assertRaises(ContractError,choose_model,self.task(estimatedContextTokens=20000),p)
        p["profiles"][1]["maxContextTokens"] = 100000
        self.assertEqual(choose_model(self.task(estimatedContextTokens=20000),p)["profile"],"strong")

    def test_write_set_must_be_relative_and_scoped(self):
        for bad in (["../AGENTS.md"], ["C:/secret"], [r"app\src\X.kt"], []):
            with self.subTest(bad=bad):
                with self.assertRaises(ContractError):
                    validate_task(self.task(allowedPaths=bad))

    def test_handoff_durable_and_resumable(self):
        with tempfile.TemporaryDirectory() as root:
            worktree = Path(root)/"repo"
            worktree.mkdir()
            def git(*args):
                p = subprocess.run(["git","-C",str(worktree),*args],capture_output=True,text=True,check=True)
                return p.stdout.strip()
            git("init")
            git("-c","user.name=Test","-c","user.email=test@example.invalid","commit","--allow-empty","-m","init")
            sha = git("rev-parse","HEAD")
            handoff = dict(schemaVersion=1,contextVersion=1,taskId="SPK-TEST-1",status="IMPLEMENTED_PARTIAL",
                           worktree=str(worktree),headSha=sha,branch="feat/test",nextExactAction="continue test",
                           commandsExecuted=[],openDefects=["SPK-P0-001"],invariants=["Never delete originals"])
            store = Path(root)/"store"
            path = checkpoint(handoff,store)
            self.assertTrue(path.is_file())
            restored = resume(store,"SPK-TEST-1")
            self.assertEqual(restored["handoff"]["headSha"],sha)
            self.assertTrue(restored["requiresBootReconcile"])
            self.assertEqual(restored["handoff"]["openDefects"],["SPK-P0-001"])
            self.assertTrue((store/"events.jsonl").is_file())

    def test_reject_false_head_or_unsubstantiated_pass(self):
        with tempfile.TemporaryDirectory() as root:
            worktree=Path(root)
            subprocess.run(["git","-C",root,"init"],capture_output=True,check=True)
            subprocess.run(["git","-C",root,"-c","user.name=X","-c","user.email=x@example.invalid","commit","--allow-empty","-m","init"],capture_output=True,check=True)
            data=dict(schemaVersion=1,taskId="SPK-TEST-2",status="IMPLEMENTED_AND_VERIFIED",
                      worktree=root,headSha="a"*40,branch="test",nextExactAction="next",commandsExecuted=[])
            with self.assertRaisesRegex(ContractError,"requires"):
                checkpoint(data,Path(root)/"state")
            data["status"]="IMPLEMENTED_PARTIAL"
            with self.assertRaisesRegex(ContractError,"RECONCILIATION_REQUIRED"):
                checkpoint(data,Path(root)/"state")

    def test_corrupted_checkpoint_is_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            folder=Path(root)
            packet={"payload":{"taskId":"SPK-TEST-4","foo":"bar"},"sha256":"incorrect"}
            (folder/"SPK-TEST-4.json").write_text(json.dumps(packet),encoding="utf-8")
            with self.assertRaisesRegex(ContractError,"corrupted"):
                resume(folder,"SPK-TEST-4")


if __name__=="__main__":
    unittest.main()
