#!/usr/bin/env python3
"""Independent regression probes for V21 delivery.py. All fixtures are temporary.
Usage: python test_delivery_regression.py /path/to/scripts/build_delivery.py
Original version is expected to fail. No real APK, remote or user data is touched.
"""
import hashlib, importlib.util, io, json, os, pathlib, subprocess, sys, tarfile, tempfile, unittest
# Discoverable from `unittest discover` (the ci-local tooling gate) as well as runnable
# standalone with an explicit builder path. Under discover, sys.argv belongs to unittest,
# so never pop it: fall back to this repo's own builder.
_arg = sys.argv[1] if len(sys.argv) > 1 and sys.argv[1].endswith(".py") else None
_default = pathlib.Path(__file__).resolve().parent.parent / "build_delivery.py"
BUILDER = pathlib.Path(_arg).resolve() if _arg else _default
if _arg:
    # Standalone invocation: strip the builder path so unittest.main() below does not
    # try to interpret it as a test name.
    sys.argv = sys.argv[:1]
if not BUILDER.is_file():
    raise SystemExit('Usage: python test_delivery_regression.py /path/to/scripts/build_delivery.py')
spec = importlib.util.spec_from_file_location('delivery_under_test', BUILDER)
m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
def digest(b): return hashlib.sha256(b).hexdigest()
class DeliveryRegression(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(); self.addCleanup(self.temp.cleanup)
        self.root = pathlib.Path(self.temp.name); self.repo = self.root/'repo'; self.repo.mkdir()
        old = pathlib.Path.cwd(); self.addCleanup(os.chdir, old); os.chdir(self.repo)
        self.git('init','-q'); self.git('config','user.name','Fixture'); self.git('config','user.email','fixture@example.invalid')
        files = {x for xs in m.COPY_MAP.values() for x in xs}|{src for _,src in m.SINGLE_FILES}|{'docs/release/SOURCE_README.md','docs/release/DELIVERY_START_HERE.md','app/src/main/sample.txt','settings.gradle.kts'}
        for n in files: self.put(self.repo/n,('fixture: '+n).encode())
        self.put(self.repo/'RELEASE_MANIFEST.json',b'{}')
        self.put(self.repo/'INTERNAL_QA_MANIFEST.json',json.dumps({'apk':{'sha256':digest(b'qa')}}).encode())
        self.put(self.repo/'.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json',json.dumps({'exitCode':0,'sourceSha':'','apkSummary':{'sha256':digest(b'release')}}).encode())
        self.git('add','.'); self.git('commit','-qm','fixture'); self.sha=self.git('rev-parse','HEAD').strip()
        # Deliberately isolate packaging verification from gate parsing and Android tool availability.
        # Tests below cover only packaging functions; fake APK bytes are hash fixtures, not real APKs.
        self.original_resolve=m.resolve_receipt; self.addCleanup(setattr,m,'resolve_receipt',self.original_resolve)
        m.resolve_receipt=lambda c:{'exitCode':0,'sourceSha':self.sha,'apkSummary':{'sha256':digest(b'release')}}
        for k,(_,path,_) in m.APK_SPECS.items(): self.put(self.repo/path,b'qa' if k=='internalqa' else b'release')
        self.out=self.root/'out'; m.build(str(self.out),self.sha)
    def git(self,*args): return subprocess.check_output(['git','-C',str(self.repo),*args],stderr=subprocess.STDOUT).decode()
    def put(self,p,data): p.parent.mkdir(parents=True,exist_ok=True); p.write_bytes(data)
    def rejects(self):
        try: rc=m.check(str(self.out),self.sha)
        except (SystemExit, ValueError, OSError, tarfile.TarError): return
        self.assertNotEqual(rc,0,'modified or incomplete delivery accepted')
    def test_baseline(self): self.assertEqual(m.check(str(self.out),self.sha),0)
    def test_tar_content_mutation(self):
        tar=self.out/'source/corresponding-source.tar.gz'; buf=io.BytesIO()
        with tarfile.open(tar,'r:gz') as src,tarfile.open(fileobj=buf,mode='w:gz') as dst:
            for member in src:
                if member.name=='app/src/main/sample.txt':
                    data=b'MODIFIED CONTENT'; member.size=len(data); dst.addfile(member,io.BytesIO(data))
                else: dst.addfile(member,src.extractfile(member) if member.isfile() else None)
        tar.write_bytes(buf.getvalue()); self.rejects()
    def test_manifest_mutation(self):
        (self.out/'release/RELEASE_MANIFEST.json').write_text('{"modified":true}'); self.rejects()
    def test_entrypoint_mutation(self):
        (self.out/'START_HERE.md').write_text('modified'); self.rejects()
    def test_handoff_mutation(self):
        (self.out/'NEXT_AGENT_HANDOFF.json').write_text('{"tampered":true}'); self.rejects()
    def test_unexpected_file(self):
        (self.out/'unexpected.txt').write_text('extra'); self.rejects()
    def test_missing_qa_build_fails(self):
        (self.repo/m.APK_SPECS['internalqa'][1]).unlink()
        try: m.build(str(self.root/'missing'),self.sha)
        except (SystemExit,ValueError,OSError): return
        self.fail('builder returned normally without required QA APK')
    def test_existing_output_preserved(self):
        p=self.root/'occupied'; p.mkdir(); marker=p/'keep.txt'; marker.write_text('keep')
        try: m.build(str(p),self.sha)
        except (SystemExit,ValueError,OSError): pass
        self.assertTrue(marker.is_file(),'existing unrelated file was removed')
    def test_root_build_change_invalidates_equivalence(self):
        (self.repo/'settings.gradle.kts').write_text('changed'); self.git('add','settings.gradle.kts'); self.git('commit','-qm','changed build graph')
        new=self.git('rev-parse','HEAD').strip()
        self.assertFalse(m.product_code_identical(self.sha,new),'root build config omitted from product equivalence')
if __name__=='__main__': unittest.main(verbosity=2)
