/// Model-contract fixture. Test-only; never stored as a user's run.
Map<String, dynamic> reportFixture({
  int revision = 1,
  bool prescribed = true,
}) => {
  'run_id': 'server-report-run',
  'report_status': 'READY',
  'report_revision': revision,
  'error': null,
  'report_json': {
    'summary': {
      'distance_m': 3050,
      'duration_s': 1122,
      'avg_pace_sec_km': 368,
      'avg_hr': 148,
    },
    'verdict': {
      'label': prescribed ? '계획대로' : null,
      'score': 97.3,
      'reason_keys': ['all_segments_in_range'],
      'tags': ['too_fast'],
    },
    'condition': {
      'label': '높음',
      'reason_key': 'hr_well_above_usual',
      'excluded_from_vdot': true,
      'hr_cost_ratio': 1.237,
    },
    'level': {
      'changed': false,
      'vdot_after': 45.6,
      'race_equiv_before': {'5k': 1660, '10k': 3400},
      'race_equiv_after': {'5k': 1640, '10k': 3390},
    },
    'segments': [
      {
        'label': '준비 러닝',
        'planned_pace': 400,
        'actual_pace': 390,
        'tol': null,
        'passed': null,
      },
      {
        'label': '본 러닝',
        'planned_pace': 360,
        'actual_pace': 362,
        'tol': [-0.04, 0.04],
        'passed': true,
      },
    ],
    'splits': [
      {'min': 1, 'pace': 390, 'hr': 140},
      {'min': 2, 'pace': 385, 'hr': 143},
      {'min': 3, 'pace': null, 'hr': null},
      {'min': 4, 'pace': 370, 'hr': 148},
      {'min': 6, 'pace': 362, 'hr': 150},
      {'min': 7, 'pace': 365, 'hr': 151},
    ],
    'pauses': [
      {'start_active_s': 200, 'duration_s': 25, 'type': 'user'},
    ],
    'next': {
      'max_session_km': 5.5,
      'week_km': 12.4,
      'week_sessions': 3,
      'days_to_test': 12,
    },
    'data_notes': [
      'hr_quality_low',
      'gps_quality_low',
      'session_truncated',
      'rpe_missing',
      'alignment_planned',
      'no_update:debug',
      'unknown_internal',
    ],
    'rpe': {'value': null, 'asked': true},
  },
};
