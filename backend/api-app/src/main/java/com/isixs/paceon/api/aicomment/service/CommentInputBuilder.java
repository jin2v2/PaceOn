package com.isixs.paceon.api.aicomment.service;

import com.isixs.paceon.api.aicomment.config.AiCommentProperties;
import com.isixs.paceon.domain.aicomment.repository.RecentRunFact;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 러닝 리포트와 러너 상태를 LLM 입력 JSON 으로 바꾼다.
 *
 * <p>규격은 ai-comment-io-spec.md §2·§3 이고, 참조 구현은
 * {@code data/ai-comment-eval/build_samples.py} 다. 두 구현의 출력은 같아야 한다.
 *
 * <p>설계 원칙 두 가지를 지킨다.
 * <ul>
 *   <li><b>계산은 서버가 한다.</b> 평균·차이·단위 변환을 모델에게 시키지 않는다.
 *   <li><b>말하면 안 되는 것은 주지 않는다.</b> 근거가 없는 블록은 {@code null} 로 두지 않고
 *       키 자체를 뺀다. {@code null} 이면 모델이 그 자리를 채우려 든다.
 * </ul>
 */
@Component
public class CommentInputBuilder {

    /** {@code RunReportStrings.segmentLabels} 와 같은 매핑. 앱 표기와 어긋나면 안 된다. */
    private static final Map<String, String> SEGMENT_LABELS = Map.of(
            "WU", "준비 러닝",
            "CD", "마무리 러닝",
            "E", "편안한 러닝",
            "M", "지속 러닝",
            "T", "템포 러닝",
            "I", "인터벌",
            "jog", "회복 조깅"
    );

    private static final Set<String> HR_UNAVAILABLE_NOTES = Set.of("hr_quality_low", "hr_quality_none");
    private static final Set<String> DISTANCE_UNRELIABLE_NOTES =
            Set.of("gps_quality_low", "distance_manual", "distance_non_monotonic");
    private static final Set<String> ALIGNMENT_ESTIMATED_NOTES =
            Set.of("alignment_planned", "session_truncated");
    private static final Set<String> RETEST_FLAGS = Set.of("retest_due", "retest_overdue");

    /** 기본 정책 상수 (규격 §8-1). 기획서 부록 B 의 "질 세션 최소 25분" 에서 온다. */
    private static final int MIN_QUALITY_MINUTES = 25;
    private static final int MIN_MINUTES = 20;
    private static final int MAX_MINUTES = 60;

    private final AiCommentProperties properties;

    public CommentInputBuilder(AiCommentProperties properties) {
        this.properties = properties;
    }

    public Map<String, Object> build(CommentInputContext context) {
        Map<String, Object> report = context.reportJson();
        Map<String, Object> state = context.stateJson();
        Map<String, Object> summary = obj(report, "summary");
        boolean hasPlan = str(obj(report, "verdict"), "label") != null;
        boolean hasHeartRate = hasHeartRate(report, summary);

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("meta", meta(context, hasPlan));
        input.put("today", today(report, summary, hasPlan, hasHeartRate));
        put(input, "plan_vs_actual", hasPlan ? planVsActual(report) : null);
        put(input, "splits", splits(report, hasHeartRate));
        put(input, "pace_summary", paceSummary(report));
        put(input, "pauses", pauses(report));
        put(input, "vs_usual", vsUsual(context, summary, hasHeartRate));
        put(input, "trend", trend(context, report, state));
        put(input, "next_session", nextSession(state));
        input.put("caution", caution(report));
        return input;
    }

    // ---------------------------------------------------------------- 블록별 조립

    private Map<String, Object> meta(CommentInputContext context, boolean hasPlan) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("run_type", runType(context, hasPlan));
        meta.put("has_prescription", hasPlan);
        meta.put("run_date", context.runDate().toString());
        meta.put("run_count", context.runCount());
        put(meta, "days_since_last_run", context.daysSinceLastRun());
        return meta;
    }

    private String runType(CommentInputContext context, boolean hasPlan) {
        if (context.testRun()) {
            return "테스트 러닝";
        }
        return hasPlan ? "목표 러닝" : "자유 러닝";
    }

    private Map<String, Object> today(
            Map<String, Object> report,
            Map<String, Object> summary,
            boolean hasPlan,
            boolean hasHeartRate
    ) {
        Map<String, Object> verdict = obj(report, "verdict");
        Map<String, Object> condition = obj(report, "condition");

        Map<String, Object> today = new LinkedHashMap<>();
        put(today, "distance_km", PaceFormat.round1(num(summary, "distance_m").doubleValue() / 1000.0));
        put(today, "duration", PaceFormat.minutes(num(summary, "duration_s")));
        put(today, "elapsed", PaceFormat.minutes(num(summary, "elapsed_s")));
        put(today, "avg_pace", PaceFormat.pace(num(summary, "avg_pace_sec_km")));
        put(today, "avg_hr", hasHeartRate ? num(summary, "avg_hr") : null);
        // 자유 러닝은 판정과 사유를 함께 뺀다. 하나만 남으면 모델이 계획 얘기를 꺼낸다.
        put(today, "verdict", str(verdict, "label"));
        put(today, "verdict_reasons", hasPlan ? emptyToNull(strings(verdict, "reason_keys")) : null);
        put(today, "condition", hasHeartRate ? str(condition, "label") : null);
        put(today, "hr_drift_pct", hasHeartRate ? num(condition, "decoupling_pct") : null);
        put(today, "rpe", num(obj(report, "rpe"), "value"));
        return today;
    }

    private List<Map<String, Object>> planVsActual(Map<String, Object> report) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> segment : objects(report, "segments")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", segmentLabel(str(segment, "label")));
            put(row, "planned_min", num(segment, "planned_min"));
            put(row, "actual_min", num(segment, "actual_min"));
            put(row, "planned_pace", PaceFormat.pace(num(segment, "planned_pace")));
            put(row, "actual_pace", PaceFormat.pace(num(segment, "actual_pace")));
            // passed 가 null 이면 판정 대상이 아니다(회복 조깅 등). 필드를 뺀다.
            put(row, "in_range", segment.get("passed"));
            Number completion = num(segment, "completion");
            put(row, "completion_pct", completion == null
                    ? null : PaceFormat.roundToLong(completion.doubleValue() * 100.0));
            rows.add(row);
        }
        return emptyToNull(rows);
    }

    private List<Map<String, Object>> splits(Map<String, Object> report, boolean hasHeartRate) {
        Map<Number, String> labelByIndex = new LinkedHashMap<>();
        for (Map<String, Object> segment : objects(report, "segments")) {
            labelByIndex.put(num(segment, "idx"), segmentLabel(str(segment, "label")));
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> split : objects(report, "splits")) {
            Map<String, Object> row = new LinkedHashMap<>();
            put(row, "min", num(split, "min"));
            put(row, "pace", PaceFormat.pace(num(split, "pace")));
            put(row, "hr", hasHeartRate ? num(split, "hr") : null);
            put(row, "segment", labelByIndex.get(num(split, "segment_idx")));
            rows.add(row);
        }
        return emptyToNull(rows);
    }

    /**
     * 스플릿 원본에서 모델이 직접 평균을 내면 틀린다. 서버가 계산해 함께 준다.
     *
     * <p>판정은 하지 않는다. "후반 가속" 같은 라벨은 붙이지 않고 숫자만 준다.
     */
    private Map<String, Object> paceSummary(Map<String, Object> report) {
        List<Double> paces = new ArrayList<>();
        for (Map<String, Object> split : objects(report, "splits")) {
            Number pace = num(split, "pace");
            if (pace != null) {
                paces.add(pace.doubleValue());
            }
        }
        if (paces.size() < 2) {
            return null;
        }

        int half = paces.size() / 2;
        double first = mean(paces.subList(0, half));
        double second = mean(paces.subList(half, paces.size()));

        Map<String, Object> pace = new LinkedHashMap<>();
        pace.put("first_half_pace", PaceFormat.pace(first));
        pace.put("second_half_pace", PaceFormat.pace(second));
        pace.put("half_diff_sec", PaceFormat.roundToLong(second - first));
        pace.put("first_split_pace", PaceFormat.pace(paces.get(0)));
        pace.put("fastest_split_pace", PaceFormat.pace(paces.stream().min(Comparator.naturalOrder()).orElseThrow()));
        pace.put("slowest_split_pace", PaceFormat.pace(paces.stream().max(Comparator.naturalOrder()).orElseThrow()));
        return pace;
    }

    private List<Map<String, Object>> pauses(Map<String, Object> report) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> pause : objects(report, "pauses")) {
            Map<String, Object> row = new LinkedHashMap<>();
            put(row, "at", PaceFormat.aroundMinute(num(pause, "start_active_s")));
            put(row, "duration", PaceFormat.seconds(num(pause, "duration_s")));
            String type = str(pause, "type");
            put(row, "type", type == null ? null : type.toLowerCase());
            rows.add(row);
        }
        return emptyToNull(rows);
    }

    /**
     * 평소 대비. 평균이 아니라 <b>중앙값</b>을 쓴다.
     *
     * <p>러닝 5건 중 유난히 느린 하루 하나가 기준선을 망가뜨리는 것을 막는다.
     */
    private Map<String, Object> vsUsual(
            CommentInputContext context,
            Map<String, Object> summary,
            boolean hasHeartRate
    ) {
        List<RecentRunFact> recent = context.recentRuns();
        if (recent.size() < properties.minSamplesForCompare()) {
            return null;
        }

        double usualPace = median(recent.stream()
                .map(RecentRunFact::averagePaceSecondsPerKm)
                .filter(java.util.Objects::nonNull)
                .map(Integer::doubleValue)
                .toList());
        double usualDistance = median(recent.stream()
                .map(RecentRunFact::distanceM)
                .filter(java.util.Objects::nonNull)
                .map(java.math.BigDecimal::doubleValue)
                .toList());

        Map<String, Object> block = new LinkedHashMap<>();
        block.put("sample_count", recent.size());
        block.put("usual_pace", PaceFormat.pace(usualPace));
        Number todayPace = num(summary, "avg_pace_sec_km");
        put(block, "pace_diff_sec", todayPace == null
                ? null : PaceFormat.roundToLong(todayPace.doubleValue() - usualPace));
        block.put("usual_distance_km", PaceFormat.round1(usualDistance / 1000.0));
        block.put("distance_diff_km",
                PaceFormat.round1((num(summary, "distance_m").doubleValue() - usualDistance) / 1000.0));

        List<Double> heartRates = recent.stream()
                .map(RecentRunFact::averageHeartRateBpm)
                .filter(java.util.Objects::nonNull)
                .map(Short::doubleValue)
                .toList();
        Number todayHr = num(summary, "avg_hr");
        if (hasHeartRate && todayHr != null && !heartRates.isEmpty()) {
            double usualHr = median(heartRates);
            block.put("usual_hr", PaceFormat.roundToLong(usualHr));
            block.put("hr_diff_bpm", PaceFormat.roundToLong(todayHr.doubleValue() - usualHr));
        }
        return block;
    }

    private Map<String, Object> trend(
            CommentInputContext context,
            Map<String, Object> report,
            Map<String, Object> state
    ) {
        if (context.runCount() < properties.minRunsForTrend()) {
            return null;
        }
        Map<String, Object> next = obj(report, "next");
        Map<String, Object> level = obj(report, "level");

        Map<String, Object> block = new LinkedHashMap<>();
        Number weekKm = num(next, "week_km");
        put(block, "week_km", weekKm == null ? null : PaceFormat.round1(weekKm.doubleValue()));
        put(block, "week_sessions", num(next, "week_sessions"));
        // 0 은 "지난주 기록 없음"이다. 그대로 주면 "지난주엔 안 뛰셨네요"를 유도한다.
        Number previousWeek = num(state, "weekly_km_prev");
        put(block, "weekly_km_prev",
                previousWeek == null || previousWeek.doubleValue() == 0.0 ? null : previousWeek);

        // 변화가 없으면 예상 기록을 주지 않는다. 주면 매번 추세를 말하려 든다.
        if (Boolean.TRUE.equals(level.get("changed"))) {
            put(block, "race_5k_before", PaceFormat.raceTime(num(obj(level, "race_equiv_before"), "5k")));
            put(block, "race_5k_after", PaceFormat.raceTime(num(obj(level, "race_equiv_after"), "5k")));
        }
        return block;
    }

    /**
     * 다음 세션 제안. 존과 시간은 <b>룰이</b> 정한다. LLM 은 문장만 쓴다.
     *
     * <p>규격 §3-9. {@code flags} 만 보면 부족하다. 심박이 평소보다 높은 러닝은
     * {@code passive_drift_gt_2} 로 재테스트가 앞당겨져 {@code days_to_test} 가 0 이 되는데,
     * 이때 {@code flags} 에는 {@code retest_due} 가 없다.
     */
    private Map<String, Object> nextSession(Map<String, Object> state) {
        List<String> flags = strings(state, "flags");
        Number daysToTest = num(state, "days_to_test");
        boolean retestDue = flags.stream().anyMatch(RETEST_FLAGS::contains)
                || (daysToTest != null && daysToTest.intValue() <= 0);
        if (retestDue) {
            return null;
        }

        String zone = defaultZone(state);
        int minutes = sessionMinutes(state, zone);
        List<String> reasons = List.of();

        // 플래그는 강등을 뜻한다. 존은 Z2 로 낮추고 시간에는 상한을 건다.
        if (flags.contains("hard_within_48h")) {
            zone = "Z2";
            minutes = Math.min(minutes, 30);
            reasons = List.of("hard_within_48h");
        } else if (flags.stream().anyMatch(flag -> flag.startsWith("detraining_applied"))) {
            zone = "Z2";
            minutes = Math.min(minutes, 25);
            reasons = List.of("detraining_applied");
        } else if (flags.contains("weekly_increase_gt_20pct")) {
            zone = "Z2";
            minutes = Math.min(minutes, 30);
            reasons = List.of("weekly_increase_gt_20pct");
        } else if ("low".equals(str(state, "confidence"))) {
            zone = "Z2";
            minutes = Math.min(minutes, 30);
            reasons = List.of("confidence_low");
        }

        Map<String, Object> block = new LinkedHashMap<>();
        // zone 코드("Z3")는 넘기지 않는다. 문장에 그대로 노출된다.
        block.put("zone_label", zoneLabel(state, zone));
        block.put("minutes", minutes);
        put(block, "reason_keys", emptyToNull(reasons));
        return block;
    }

    /**
     * 플래그가 하나도 없는 평범한 날의 존 (규격 §8-1).
     *
     * <p>입문자는 쉬운 강도로 기초를 쌓는다. 그 밖에는 기본 유산소 자극인 Z3 를 쓰되,
     * <b>계산된 시간이 25분 미만이면 Z2 로 내린다.</b> 기획서 부록 B 의 "질 세션 최소 25분"
     * 과 처방 플래그 {@code insufficient_time_for_Z3} 때문에 모델이 어차피 Z2 로 강등하고,
     * 그러면 제안 문장과 실제 처방이 어긋난다.
     */
    private String defaultZone(Map<String, Object> state) {
        if ("beginner".equals(str(state, "tier"))) {
            return "Z2";
        }
        return sessionMinutes(state, "Z3") < MIN_QUALITY_MINUTES ? "Z2" : "Z3";
    }

    /**
     * 편한 거리를 해당 존 페이스로 달리는 시간.
     *
     * <p>고정값을 쓰면 입문자에게는 과하고 숙련자에게는 시시하다. 5분 단위로 맞추고
     * 상·하한을 건다.
     */
    private int sessionMinutes(Map<String, Object> state, String zone) {
        List<Number> band = paceBand(state, zone);
        Number comfortable = num(state, "comfortable_km");
        if (band == null || band.size() < 2 || comfortable == null || comfortable.doubleValue() <= 0) {
            return properties.fallbackMinutes();
        }

        Number cap = num(state, "max_session_km");
        double distance = cap == null
                ? comfortable.doubleValue()
                : Math.min(comfortable.doubleValue(), cap.doubleValue());
        double pace = (band.get(0).doubleValue() + band.get(1).doubleValue()) / 2.0;

        int minutes = (int) PaceFormat.roundToLong(distance * pace / 60.0 / 5.0) * 5;
        return Math.max(MIN_MINUTES, Math.min(MAX_MINUTES, minutes));
    }

    @SuppressWarnings("unchecked")
    private List<Number> paceBand(Map<String, Object> state, String zone) {
        for (Map<String, Object> row : objects(state, "zones")) {
            if (zone.equals(str(row, "zone")) && row.get("pace_sec_km") instanceof List<?> band) {
                return (List<Number>) band;
            }
        }
        return null;
    }

    private Map<String, Object> caution(Map<String, Object> report) {
        List<String> notes = strings(report, "data_notes");
        Map<String, Object> caution = new LinkedHashMap<>();
        caution.put("distance_unreliable", notes.stream().anyMatch(DISTANCE_UNRELIABLE_NOTES::contains));
        caution.put("plan_alignment_estimated", notes.stream().anyMatch(ALIGNMENT_ESTIMATED_NOTES::contains));
        return caution;
    }

    // ---------------------------------------------------------------- 보조

    private boolean hasHeartRate(Map<String, Object> report, Map<String, Object> summary) {
        if (strings(report, "data_notes").stream().anyMatch(HR_UNAVAILABLE_NOTES::contains)) {
            return false;
        }
        return num(summary, "avg_hr") != null;
    }

    private String segmentLabel(String code) {
        return code == null ? null : SEGMENT_LABELS.getOrDefault(code, code);
    }

    private String zoneLabel(Map<String, Object> state, String zone) {
        for (Map<String, Object> row : objects(state, "zones")) {
            if (zone.equals(str(row, "zone"))) {
                return str(row, "label");
            }
        }
        return zone;
    }

    private static double mean(List<Double> values) {
        double total = 0.0;
        for (double value : values) {
            total += value;
        }
        return total / values.size();
    }

    /** 짝수 개면 가운데 두 값의 평균. 파이썬 {@code statistics.median} 과 같다. */
    private static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int size = sorted.size();
        int middle = size / 2;
        return size % 2 == 1
                ? sorted.get(middle)
                : (sorted.get(middle - 1) + sorted.get(middle)) / 2.0;
    }

    // ---------------------------------------------------------------- JSON 접근

    /** {@code null} 은 넣지 않는다. 규격 §2-1 — 키 자체를 빼야 모델이 채우려 들지 않는다. */
    private static void put(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                rows.add((Map<String, Object>) map);
            }
        }
        return rows;
    }

    private static List<String> strings(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> rows = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String text) {
                rows.add(text);
            }
        }
        return rows;
    }

    private static Number num(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof Number number ? number : null;
    }

    private static String str(Map<String, Object> source, String key) {
        Object value = source == null ? null : source.get(key);
        return value instanceof String text ? text : null;
    }

    private static <T> List<T> emptyToNull(List<T> values) {
        return values == null || values.isEmpty() ? null : values;
    }
}
