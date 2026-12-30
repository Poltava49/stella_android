"""Three independent actual code counterexamples on immutable21c58; fake IO/time."""
import copy,importlib.util,json,pathlib,shutil,sys,unittest
from unittest.mock import patch
ROOT=pathlib.Path('/private/tmp/107-h2-budget-tests');TARGET=pathlib.Path('/Users/trofimchukden/Desktop/projects/samantha-107-h2-budget-independent-worktree/tools/quality')
spec=importlib.util.spec_from_file_location('fixture107',ROOT/'green_fixture.py');fx=importlib.util.module_from_spec(spec);sys.modules[spec.name]=fx;spec.loader.exec_module(fx)
OUT=ROOT/'green-6c869-three-fences';OUT.mkdir();OBS={}
class Suite(unittest.TestCase):
 def test_late_dispatch_is_refused_before_launcher(self):
  with fx.fixture(TARGET,OUT/'late')as x:
   x['clock'].publisher_due=None;original=x['ctl']._save
   def save(path,obj):
    original(path,obj)
    if path.name=='invocation.intent.json':x['clock'].advance(1201)
   with patch.object(x['ctl'],'_save',save):result=x['c'].run()
   OBS['late']={'launches':x['launches'],'result':result,'virtual_time':x['clock'].now};self.assertEqual([],x['launches'],'forbidden launch after original1200')
 def test_full_PREPARING_cannot_lose_known_pin(self):
  with fx.fixture(TARGET,OUT/'nullable')as x:
   c=x['c'];c.phase='poll';h={'process':x['Process']()};c.collect_committed(h)
   changed=copy.deepcopy(x['initial']);changed['pins']['app_apk_sha256']=None
   x['remote_overrides']['checkpoint-002.json']=fx.enc(changed);x['remote_overrides']['run.json']=fx.enc(changed)
   # Unchanged validator accepts PREPARING progression; collector must preserve knownpin.
   c.validate_checkpoints([fx.enc(x['history'][0]),fx.enc(x['history'][1]),fx.enc(changed)])
   error=None
   try:c.collect_committed(h)
   except x['ctl'].CollectionFailure as e:error=e.receipt
   OBS['nullable']={'refusal':error,'latest_app_pin':c.latest['pins']['app_apk_sha256'],'saved_checkpoints':sorted(c.saved)}
   self.assertIsNotNone(error,'collector accepted previously known app pin becoming None')
 def test_loaded_dependency_digest_must_be_checked(self):
  with fx.fixture(TARGET,OUT/'dependency')as x:
   mirror=x['evidence']/'tool-source-mirror';mirror.mkdir()
   for name in ('h2_control.py','h2_collector.py','h2_publish.py','h2_budget.py'):shutil.copyfile(TARGET/name,mirror/name)
   budget=mirror/'h2_budget.py';budget.write_bytes(budget.read_bytes().replace(b'"publisher": 46',b'"publisher": 1'))
   # Only source-file observation location changes. Actual load_packet is unmodified.
   error=None
   with patch.object(x['col'],'__file__',str(mirror/'h2_collector.py')),patch.object(x['col'].h2_budget,'__file__',str(budget)):
    try:x['col'].load_packet(pathlib.Path(x['packet_entry']['path']),x['packet_entry']['sha256'])
    except x['ctl'].CollectionFailure as e:error=e.receipt
   OBS['dependency']={'refusal':error,'original_budget_sha256':fx.sha((TARGET/'h2_budget.py').read_bytes()),'changed_budget_sha256':fx.sha(budget.read_bytes()),'note':'changed dependency file in observed helper source directory is accepted by unmodified old load_packet; no changed dependency code executed'}
   self.assertIsNotNone(error,'packet accepted unpinned changed executable dependency file')
if __name__=='__main__':
 suite=unittest.defaultTestLoader.loadTestsFromTestCase(Suite);r=unittest.TextTestRunner(verbosity=2).run(suite)
 report={'target':'6c869704088ae24dd4078bc2e199dac4d58a3339','test_sha256':fx.sha(pathlib.Path(__file__).read_bytes()),'fixture_sha256':fx.sha((ROOT/'green_fixture.py').read_bytes()),'source_pins':{p.name:fx.sha(p.read_bytes())for p in TARGET.glob('h2_*.py')},'tests':r.testsRun,'failures':[(str(t),e)for t,e in r.failures],'errors':[(str(t),e)for t,e in r.errors],'observations':OBS,'real_network_ADB_native_model_process_sleep':0}
 (OUT/'result.json').write_bytes(fx.enc(report));print(json.dumps({'tests':r.testsRun,'failures':len(r.failures),'errors':len(r.errors),'result':str(OUT/'result.json'),'sha256':fx.sha((OUT/'result.json').read_bytes())}));raise SystemExit(not r.wasSuccessful())
