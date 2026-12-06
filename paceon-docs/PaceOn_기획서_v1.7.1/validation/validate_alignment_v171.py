"""Regressions for contradictions found in the full guide-alignment review."""
import copy,json,re,unittest
from datetime import timedelta
from jsonschema import Draft202012Validator,FormatChecker
import validate_model_v170 as base
import model_reference as m

R=base.R;S=base.SCHEMAS
def doc(pattern):return next(R.glob(pattern)).read_text(encoding='utf-8')

class GuideAlignment(unittest.TestCase):
    def test_guide_precedence_in_active_document(self):
        text=doc('PaceOn_02_*');self.assertIn('최우선 기준은 02번 running_model_service_guide',text)
        self.assertNotIn('두 문서가 진실이고 이 문서를 고친다',text)
    def test_hr_endpoints_and_jump(self):
        for value in [40,220]:self.assertEqual(m.hr_quality([(value,15)],100,100),'ok')
        for value in [39.99,220.01]:self.assertEqual(m.hr_quality([(value,0)],100,100),'low')
        self.assertEqual(m.hr_quality([(150,15.01)],100,100),'low')
    def test_drift_exact_two_both_directions(self):
        self.assertTrue(m.drift_retest_due(42,40));self.assertTrue(m.drift_retest_due(38,40))
        self.assertFalse(m.drift_retest_due(41.999,40))
    def test_r1_duration_and_walking_combined(self):
        self.assertEqual(m.onboarding_path(None,180,1185),'STANDARD')
        self.assertEqual(m.onboarding_path(None,180,1184),'BEGINNER')
        self.assertEqual(m.onboarding_path(None,181,1200),'BEGINNER')
    def test_screening_optional_but_positive_branches(self):
        self.assertNotIn('SCREENING_REQUIRED',S['OnboardingState']['properties']['status']['enum'])
        self.assertEqual(m.onboarding_path(None,0),'STANDARD')
        self.assertEqual(m.onboarding_path([True]+[False]*6,0),'BEGINNER')
        with self.assertRaises(ValueError):m.onboarding_path([False],0)
    def test_effective_auto_pause_and_control_payload(self):
        self.assertFalse(S['UserSettings']['properties']['autoPauseEnabled']['default'])
        self.assertFalse(m.effective_auto_pause('daily',base.ID,True))
        self.assertFalse(m.effective_auto_pause('test_6min',None,True))
        self.assertTrue(m.effective_auto_pause('daily',None,True))
        schema=json.loads((R/'contracts/schemas/datalayer/RUN_CONTROL.json').read_text(encoding='utf-8'))
        v=Draft202012Validator(schema,format_checker=FormatChecker())
        obj=dict(type='RUN_CONTROL',schemaVersion=3,sessionId=base.ID,commandId=base.ID2,command='START',occurredAt=base.NOW.isoformat())
        self.assertFalse(v.is_valid(obj));v.validate(dict(obj,effective_auto_pause_enabled=False))
    def test_null_rpe_asked_relationship(self):
        v=Draft202012Validator(S['ReportJson']['properties']['rpe'])
        for obj in [dict(value=None,asked=True),dict(value=0,asked=False)]:v.validate(obj)
        for obj in [dict(value=None,asked=False),dict(value=6,asked=True)]:self.assertFalse(v.is_valid(obj))
    def test_uncertainty_is_half_width_not_interval(self):
        for schema in [S['StateJson']['properties']['vdot_band'],S['ReportJson']['properties']['level']['properties']['band']]:
            v=Draft202012Validator(schema);v.validate(1.5);self.assertFalse(v.is_valid([38.5,41.5]))
    def test_free_run_meta_defaults(self):
        obj=dict(kind='daily',tz_offset_min=540,device=dict(model='SM-R860',hr_sensor='none',distance_source='gps'))
        base.validator('SessionMeta').validate(obj)
        self.assertEqual(S['SessionMeta']['properties']['effort_start_s']['default'],0)
        self.assertIsNone(S['SessionMeta']['properties']['prescription_id']['default'])
    def test_watch_schema_copies_identical(self):
        watched=json.loads((R/'contracts/schemas/model/watch_message.schema.json').read_text(encoding='utf-8'))
        self.assertEqual(watched['properties'],S['WatchMessage']['properties'])
        for name in ['contracts/schemas/kafka/run.raw/run.raw.json','contracts/schemas/datalayer/RUN_METRICS_BATCH.json']:
            d=json.loads((R/name).read_text(encoding='utf-8'));self.assertEqual(d['properties']['messages']['items'],S['WatchMessage'])
        self.assertNotIn('altitude',S['WatchMessage']['properties'])
    def test_ending_without_post_end_does_not_timeout(self):
        obj=m.Ingest();c=base.chunk();c['messages'].append(dict(base.message(1),state='ENDING',sentAt=1789084801000));c['seq_to']=1
        obj.receive(base.ID,c,base.NOW)
        self.assertEqual(obj.ended,1789084801000);self.assertFalse(obj.timeout(base.NOW+timedelta(minutes=10)))
    def test_stale_ending_before_active_ignored(self):
        obj=m.Ingest();c=base.chunk();c['messages']=[dict(base.message(),state='ENDING'),base.message(1)];c['seq_to']=1
        obj.receive(base.ID,c,base.NOW);self.assertIsNone(obj.ended)
    def test_timeout_uses_device_end_not_scheduler_time(self):
        obj=m.Ingest();obj.receive(base.ID,base.chunk(),base.NOW)
        self.assertTrue(obj.timeout(base.NOW+timedelta(minutes=10)))
        self.assertEqual(obj.ended,base.message()['sentAt'])
    def test_rank_endpoint_and_distance_source(self):
        text=(R/'contracts/ranking-contract.md').read_text(encoding='utf-8')
        self.assertIn('/api/v2/rankings/weekly/current',text);self.assertNotIn('/api/v2/rankings/current',text)
        self.assertIn('/rankings/weekly/current',base.API['paths'])
        self.assertNotIn('서버 GPS 계산값',doc('PaceOn_04_*'))
        self.assertNotIn('GPS 이벤트\n',doc('PaceOn_03_*'))
        self.assertNotIn('심박 전용이며',doc('PaceOn_06_*'))
    def test_retired_growth_api_not_even_in_descriptions(self):
        self.assertNotIn('growth-preferences',json.dumps(base.API,ensure_ascii=False))
    def test_segment_key_and_nullable_verdict(self):
        self.assertIn('(run_id,algo_version,segment_idx)',doc('PaceOn_05_*'))
        schema=S['ReportJson']['properties']['verdict'];v=Draft202012Validator(schema)
        v.validate(dict(label=None,score=None,reason_keys=['no_prescription'],tags=[]))
        self.assertFalse(v.is_valid(dict(label=None,score=0,reason_keys=['no_prescription'],tags=[])))
    def test_jog_ungraded_and_overcompletion(self):
        schema=copy.deepcopy(S['ReportSegment']);v=Draft202012Validator(base.deref(schema))
        obj=dict(idx=0,label='jog',zone='Z1',planned_min=2,actual_min=3,planned_pace=None,actual_pace=None,tol=[0,0],pace_dev=None,completion=1.5,passed=None,avg_hr=None)
        v.validate(obj);self.assertFalse(v.is_valid(dict(obj,passed=True)))
    def test_pace_display_seconds_valid(self):
        v=Draft202012Validator(S['MinuteSplit']['properties']['pace'])
        v.validate('4:59');self.assertFalse(v.is_valid('4:99'))

if __name__=='__main__':unittest.main()
