"""Contract validation and independent policy boundary regressions, not ai2 tests."""
from pathlib import Path
from datetime import datetime,timedelta,timezone
import copy,json,re,unittest
import yaml
from jsonschema import Draft202012Validator,FormatChecker
from openapi_spec_validator import validate
import model_reference as m
import reference_formulas as f
import ranking_reference as rank
import badge_reference as badge

R=Path(__file__).resolve().parents[1]
API=yaml.safe_load((R/'contracts/openapi.yaml').read_text(encoding='utf-8'))
SCHEMAS=API['components']['schemas']
ID='11111111-1111-4111-8111-111111111111'
ID2='22222222-2222-4222-8222-222222222222'
NOW=datetime(2026,9,11,tzinfo=timezone.utc)

def deref(node):
    if isinstance(node,dict):
        if '$ref' in node:
            target=API
            for part in node['$ref'][2:].split('/'):target=target[part.replace('~1','/').replace('~0','~')]
            return deref(target)
        return {k:deref(v) for k,v in node.items()}
    return [deref(x) for x in node] if isinstance(node,list) else node

def validator(name):return Draft202012Validator(deref(SCHEMAS[name]),format_checker=FormatChecker())
def message(sequence=0):return dict(sessionId=ID,sequence=sequence,sentAt=1789084800000,state='ACTIVE')
def chunk():return dict(chunk_id=ID2,seq_from=0,seq_to=0,messages=[message()],phone_events=[])
def event(name):return json.loads((R/'contracts/schemas/kafka'/('gamification.v1' if name.startswith('BADGE') else name)/(name+'.json')).read_text(encoding='utf-8'))

class Contracts(unittest.TestCase):
    def test_openapi(self):validate(API)
    def test_all_json_schemas(self):
        paths=list((R/'contracts/schemas').rglob('*.json'))
        self.assertEqual(len(paths),18)
        for p in paths:
            with self.subTest(file=p.name):Draft202012Validator.check_schema(json.loads(p.read_text(encoding='utf-8')))
    def test_references_resolve(self):
        for name in SCHEMAS:
            with self.subTest(name=name):Draft202012Validator.check_schema(deref(SCHEMAS[name]))
    def test_no_retired_recommendation_api(self):
        self.assertFalse(any('recommendation' in p or 'phase-goal' in p or 'growth-preferences' in p for p in API['paths']))
        self.assertNotIn('GrowthFocus',SCHEMAS);self.assertNotIn('Recommendation',SCHEMAS)
        self.assertEqual(API['info']['version'],'2.0.1')
    def test_profile_required_and_null_rejected(self):
        v=validator('RunnerProfile');v.validate(dict(age=34,height_cm=175,weight_kg=72))
        for value in [dict(height_cm=175,weight_kg=72),dict(age=None,height_cm=175,weight_kg=72),dict(age=34,height_cm=0,weight_kg=72)]:self.assertFalse(v.is_valid(value))
    def test_screening_seven_boolean_answers(self):
        v=validator('Screening');v.validate(dict(answers=[False]*7,questionnaire_version='1'))
        for values in [[False]*6,[False]*8,[0]*7]:self.assertFalse(v.is_valid(dict(answers=values,questionnaire_version='1')))
    def test_watch_all_states_and_optional_metrics(self):
        v=validator('WatchMessage')
        for state in SCHEMAS['WatchMessage']['properties']['state']['enum']:
            obj=message();obj['state']=state;v.validate(obj)
        self.assertFalse(v.is_valid(dict(message(),state='RUNNING')))
    def test_measurement_timestamps_and_quality_not_http_rejection(self):
        v=validator('WatchMessage');obj=dict(message(),heartRate={'value':999,'sampledAt':1789084797000},speed={'metersPerSecond':9,'sampledAt':1789084800000},distance={'meters':1234,'calculatedAt':1789084800000})
        v.validate(obj)
        obj['heartRate'].pop('sampledAt');self.assertFalse(v.is_valid(obj))
    def test_phone_event_types(self):
        v=validator('PhoneEvent')
        for kind in SCHEMAS['PhoneEvent']['properties']['type']['enum']:v.validate(dict(run_id=ID,t_ms=100,type=kind,segment_idx=None,payload={}))
        self.assertFalse(v.is_valid(dict(run_id=ID,t_ms=100,type='SET_VDOT',segment_idx=None,payload={})))
    def test_chunk_nonempty_uuid_and_server_owned_user(self):
        v=validator('ChunkInput');v.validate(chunk())
        self.assertFalse(v.is_valid(dict(chunk(),messages=[])))
        self.assertFalse(v.is_valid(dict(chunk(),user_id='other')))
    def test_rpe_range_nullable_report_not_nullable_submission(self):
        v=validator('RpeInput')
        for n in [0,6.5,10]:v.validate({'rpe_cr10':n})
        for n in [-1,11,None,True]:self.assertFalse(v.is_valid({'rpe_cr10':n}))
    def test_snapshot_uuid5_not_run_uuid4(self):
        sv=Draft202012Validator(SCHEMAS['RunnerStateResponse']['properties']['snapshot_id'],format_checker=FormatChecker())
        sv.validate(ID.replace('-4111-','-5111-'));self.assertFalse(sv.is_valid(ID))
    def test_report_fields_full_guide(self):
        self.assertEqual(set(SCHEMAS['ReportJson']['properties']),{'verdict','summary','segments','splits','pauses','condition','level','next','data_notes','rpe'})
        obj={'value':None,'asked':True};Draft202012Validator(SCHEMAS['ReportJson']['properties']['rpe']).validate(obj)
        self.assertNotIn('acwr',json.dumps(SCHEMAS['StateJson']).lower())
    def test_report_pending_and_ready_relationships(self):
        obj=dict(run_id=ID,kind='daily',report_status='PENDING',report_revision=0,algo_version=None,config_hash=None,report_json=None,ingestion=dict(accepted_chunks=0,last_chunk_received_at=None,ended_at=None,end_reason=None),reward_status='PENDING',badge_status='PENDING',new_badges=[],error=None)
        v=validator('RunDetail');v.validate(obj)
        self.assertFalse(v.is_valid(dict(obj,report_status='READY')))
        self.assertFalse(v.is_valid(dict(obj,badge_status='READY')))
    def test_new_raw_envelope_exact_and_no_old_events(self):
        raw=event('run.raw');self.assertEqual(set(raw['properties']),{'run_id','user_id','chunk_id','seq_from','seq_to','messages','received_at'})
        obj=dict(run_id=ID,user_id='u',chunk_id=ID2,seq_from=0,seq_to=0,messages=[message()],received_at=NOW.isoformat())
        v=Draft202012Validator(raw,format_checker=FormatChecker());v.validate(obj)
        self.assertFalse(v.is_valid(dict(obj,eventType='RUN_STARTED')))
    def test_reprocess_reasons_and_version(self):
        v=Draft202012Validator(event('run.reprocess'),format_checker=FormatChecker())
        for reason in ['rpe_arrived','late_chunk','algo_change','manual']:v.validate(dict(run_id=ID,reason=reason,algo_version='2026.09.11-1'))
        self.assertFalse(v.is_valid(dict(run_id=ID,reason='rpe_arrived',algo_version='1.7.0')))
    def test_playback_only_client_upload(self):
        request=API['paths']['/events/batch']['post']['requestBody']['content']['application/json']['schema']
        expanded=deref(request)
        kinds={s['properties']['eventType']['const'] for s in expanded['properties']['events']['items']['oneOf']}
        self.assertEqual(kinds,{'TTS_PLAYED','TTS_PARTIAL','TTS_SKIPPED'})
    def test_catalog_codes_and_event_versions(self):
        self.assertEqual(len(badge.CATALOG),25);self.assertEqual(len({b['category'] for b in badge.CATALOG}),6)
        for name in ['BADGE_EARNED','BADGE_REVOKED']:
            e=event(name);self.assertEqual(e['properties']['schemaVersion']['const'],2)
            self.assertEqual(set(e['properties']['badgeCode']['enum']),{b['badgeCode'] for b in badge.CATALOG})
        self.assertEqual(event('BADGE_EARNED')['properties']['badgeCatalogVersion'],{'const':'2'})
        self.assertIn('1',event('BADGE_REVOKED')['properties']['badgeCatalogVersion']['enum'])
    def test_guide_all_nonlink_lines_preserved(self):
        guide=(R/'references/running_model_service_guide.md').read_text(encoding='utf-8')
        doc=next(R.glob('PaceOn_02_*.md')).read_text(encoding='utf-8')
        for line in guide.splitlines():
            if line.strip() and not re.search(r'\]\([^)]*\)',line):
                # Corrected self-reference labels do not change guide behavior.
                normalized=line.replace('**컴플라이언스(§7.10)','**컴플라이언스(이 문서 §6.5, 계산 명세 §7.10)').replace('**심박 상태 지표(§7.11)','**심박 상태 지표(이 문서 §6.5, 계산 명세 §7.11)')
                with self.subTest(line=line[:60]):self.assertIn(normalized,doc)
    def test_current_markdown_links_exist(self):
        for p in list(R.glob('*.md'))+list((R/'contracts').glob('*.md')):
            for link in re.findall(r'\]\(([^)]+)\)',p.read_text(encoding='utf-8')):
                if '://' in link or link.startswith('#'):continue
                with self.subTest(file=p.name,link=link):self.assertTrue((p.parent/link.split('#')[0]).exists())

class ModelPolicy(unittest.TestCase):
    def test_beginner_and_screening_gates(self):
        self.assertEqual(m.onboarding_path([],0),'STANDARD')
        self.assertEqual(m.onboarding_path([False]*7,180),'STANDARD')
        self.assertEqual(m.onboarding_path([False]*7,181),'BEGINNER')
        self.assertEqual(m.onboarding_path([True]+[False]*6,0),'BEGINNER')
    def test_test_effort_tolerance_and_pause(self):
        self.assertTrue(m.effort_valid(445,100,360,[(0,90)]))
        self.assertFalse(m.effort_valid(444,100,360))
        self.assertFalse(m.effort_valid(460,100,360,[(200,201)]))
    def test_hr_quality_requires_count_and_coverage(self):
        samples=[(150,0)]*8+[(39,0),(221,0)]
        self.assertEqual(m.hr_quality(samples,100,80),'ok')
        self.assertEqual(m.hr_quality(samples,100,79),'low')
        self.assertEqual(m.hr_quality([(150,16)]*10,100,100),'low')
        self.assertEqual(m.hr_quality([],100,0),'none')
    def test_compliance_boundaries(self):
        for score,completion,label in [(100,.59,'미완료'),(100,.6,'대체로'),(85,.9,'계획대로'),(84,.9,'대체로'),(70,.9,'대체로'),(69,.9,'벗어남')]:self.assertEqual(m.compliance_label(score,completion),label)
    def test_guide_condition_boundaries(self):
        for ratio,label in [(None,None),(.97,'낮음'),(1.02,'평소 수준'),(1.05,'조금 높음'),(1.051,'높음')]:self.assertEqual(m.condition_label(ratio),label)
        self.assertEqual(m.condition_label(1,5.01),'높음')
    def test_reward_separate_from_model(self):
        self.assertTrue(m.reward_eligible(1000))
        self.assertFalse(m.reward_eligible(999.9));self.assertFalse(m.reward_eligible(10000,source='manual'))
        self.assertFalse(m.reward_eligible(10000,gps_quality='low'));self.assertFalse(m.reward_eligible(10000,deleted=True))
    def test_chunk_relations_gaps_accepted(self):
        c=chunk();c['messages'].append(message(3));c['seq_to']=3;m.chunk_relations(ID,c)
        for broken in [dict(c,seq_to=4),dict(c,messages=[message(),message()])]:
            with self.assertRaises(ValueError):m.chunk_relations(ID,broken)
    def test_duplicate_does_not_extend_timeout(self):
        obj=m.Ingest();obj.receive(ID,chunk(),NOW)
        self.assertEqual(obj.receive(ID,chunk(),NOW+timedelta(minutes=9)),'DUPLICATE')
        self.assertFalse(obj.timeout(NOW+timedelta(minutes=9)))
        self.assertTrue(obj.timeout(NOW+timedelta(minutes=10)));self.assertFalse(obj.timeout(NOW+timedelta(minutes=11)))
    def test_chunk_conflict_and_late_reprocess(self):
        obj=m.Ingest();obj.receive(ID,chunk(),NOW);bad=chunk();bad['messages'][0]['state']='ENDING'
        with self.assertRaises(ValueError):obj.receive(ID,bad,NOW)
        obj.timeout(NOW+timedelta(minutes=10));late=chunk();late.update(chunk_id=ID,seq_from=1,seq_to=1,messages=[message(1)])
        obj.receive(ID,late,NOW+timedelta(minutes=11));self.assertEqual(obj.reprocess,['late_chunk'])
    def test_rpe_idempotency_and_deletion(self):
        obj=m.Ingest();obj.submit_rpe(6);obj.submit_rpe(6);self.assertEqual(obj.reprocess,['rpe_arrived'])
        with self.assertRaises(ValueError):obj.submit_rpe(7)
        obj.delete()
        with self.assertRaises(ValueError):obj.receive(ID,chunk(),NOW)
    def test_state_generation_and_revision_fences(self):
        obj=m.StateProjection();obj.input_arrived();self.assertFalse(obj.commit(0,1,{'vdot':40}))
        self.assertTrue(obj.commit(1,1,{'vdot':41}));obj.activate_version();self.assertFalse(obj.commit(1,1,{'vdot':39}))
        self.assertTrue(obj.commit(1,2,{'vdot':42}));obj.delete();self.assertFalse(obj.commit(1,2,{'vdot':42}))

class ReferenceFormula(unittest.TestCase):
    def test_supplied_runner_a(self):
        self.assertAlmostEqual(f.hrmax_tanaka(34),184.2)
        cs,dp=f.critical_speed(1380,360,2600,720);self.assertAlmostEqual(dp,160);self.assertAlmostEqual(cs,1220/360)
        self.assertAlmostEqual(f.vdot_from_effort(1380,6),40.05,places=1);self.assertAlmostEqual(f.vdot_from_effort(2600,12),40.10,places=1)
    def test_downgrade_short_quality(self):
        for zone in ['Z4','Z5']:self.assertEqual(f.build_session(20,zone,40.1,188,5,15)['zone'],'Z2')
    def test_distance_cap(self):
        for zone in ['Z2','Z3','Z4','Z5']:
            with self.subTest(zone=zone):self.assertLessEqual(f.build_session(60,zone,40.1,188,5,15)['dist_km'],5.51)
    def test_thirty_minute_example(self):self.assertAlmostEqual(f.build_session(30,'Z4',40.1,188,5,15)['dist_km'],5.19,places=2)

class RetainedAchievements(unittest.TestCase):
    def test_tier_boundaries_and_one_demotion(self):
        for meters,tier in [(0,1),(9999,1),(10000,2),(39999,4),(40000,5)]:self.assertEqual(rank.tier_for_distance(meters),tier)
        self.assertEqual(rank.next_tier(5,0),4);self.assertEqual(rank.next_tier(1,35000),4);self.assertEqual(rank.next_tier(1,35000,True),1)
    def test_seoul_week_boundary(self):
        self.assertEqual(rank.week_of('2026-09-13T14:59:59Z'),'2026-W37');self.assertEqual(rank.week_of('2026-09-13T15:00:00Z'),'2026-W38')
    def test_competition_ranking_and_all_tied_100th(self):
        rows=[dict(userId=str(i),tier=1,totalDistanceM=d,reachedAt='2026-09-11T00:00:00Z') for i,d in enumerate([4000,3000,3000,1000])]
        self.assertEqual([x['rank'] for x in rank.rank_entries(rows,1,'DISTANCE')],[1,2,2,4])
        rows=[dict(rank=i,displayOrder=i,userId=str(i)) for i in range(1,100)]+[dict(rank=100,displayOrder=i,userId=str(i)) for i in range(100,140)]
        self.assertEqual(len(rank.ranking_view(rows,'100')['top']),139)
    def test_full_distance_split_not_minute_split(self):
        r=dict(id=ID,valid=True,is_test=False,ended_at='2026-09-11T00:00:00Z',distance=1500,splits=[dict(type='PARTIAL',distance=500,pace=200,ended_at='2026-09-11T00:00:00Z',index=2),dict(type='FULL',distance=1000,pace=400,ended_at='2026-09-11T00:00:00Z',index=1)])
        self.assertEqual(rank.aggregate_ranking([r],'2026-W37')['bestPaceSecPerKm'],400)
        self.assertEqual(rank.aggregate_ranking([dict(r,is_test=True)],'2026-W37')['totalDistanceM'],0)
    def test_beginner_initialization_badge_without_distance(self):
        self.assertIn('ONBOARDING_COMPLETE',badge.qualify(badge.progress([],baseline_created=True)))
        self.assertNotIn('ONBOARDING_COMPLETE',badge.qualify(badge.progress([])))
    def test_prescription_badge_and_multiple_thresholds(self):
        r=badge.Run(ID,50000,'2026-09-11T06:00:00+09:00','2026-09-11T08:00:00+09:00',prescription_bound=True)
        earned=badge.qualify(badge.progress([r]));self.assertTrue({'FIRST_RECOMMENDED_RUN','DISTANCE_10','DISTANCE_50','LONG_RUN_HALF'} <= earned)
        self.assertNotIn('DISTANCE_100',earned)
    def test_badge_rollback_idempotency_and_tombstone(self):
        book=badge.BadgeBook();values=badge.progress([],baseline_created=True)
        with self.assertRaises(RuntimeError):book.evaluate(values,source_run=ID,fail_before_commit=True)
        self.assertFalse(book.badges);book.evaluate(values,source_run=ID);book.evaluate(values,source_run=ID);self.assertEqual(len(book.outbox),1)
        book.delete_account();book.evaluate(values,source_run=ID);self.assertFalse(book.badges)
    def test_badge_removal_keeps_earned_and_audited_revocation(self):
        book=badge.BadgeBook();book.evaluate(badge.progress([],baseline_created=True),source_run=ID);book.delete_run(ID)
        self.assertIsNone(book.badges['ONBOARDING_COMPLETE']['sourceRunId'])
        book.revoke('ONBOARDING_COMPLETE',confirmed=True);self.assertEqual(book.badges['ONBOARDING_COMPLETE']['status'],'EARNED')
        book.revoke('ONBOARDING_COMPLETE',confirmed=True,entitlement_failed=True);self.assertEqual(book.badges['ONBOARDING_COMPLETE']['status'],'REVOKED')

if __name__=='__main__':unittest.main()
