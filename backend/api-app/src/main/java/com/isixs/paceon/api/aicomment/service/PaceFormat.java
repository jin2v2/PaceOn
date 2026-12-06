package com.isixs.paceon.api.aicomment.service;

/**
 * LLM 입력에 쓰는 표시 문자열을 만든다.
 *
 * <p>모델에게 단위 변환을 시키지 않는다. {@code 358} 을 넘기면 "5분 58초"로 바꾸다 틀리므로
 * 서버가 {@code "5:58/km"} 로 만들어 넘긴다. 규격은 ai-comment-io-spec.md §1 이다.
 *
 * <p>반올림은 {@link Math#rint} 를 쓴다. 참조 구현이 파이썬이고 파이썬 {@code round()} 가
 * 짝수 반올림이라, {@code Math.round} 를 쓰면 .5 에서 값이 갈린다.
 */
public final class PaceFormat {

    private PaceFormat() {
    }

    /** 초/km → {@code "5:58/km"}. */
    public static String pace(Number secondsPerKm) {
        if (secondsPerKm == null) {
            return null;
        }
        long total = (long) Math.rint(secondsPerKm.doubleValue());
        return "%d:%02d/km".formatted(total / 60, total % 60);
    }

    /** 초 → {@code "31분"}. */
    public static String minutes(Number seconds) {
        if (seconds == null) {
            return null;
        }
        return "%d분".formatted((long) Math.rint(seconds.doubleValue() / 60.0));
    }

    /** 초 → {@code "45초"}. */
    public static String seconds(Number seconds) {
        if (seconds == null) {
            return null;
        }
        return "%d초".formatted((long) Math.rint(seconds.doubleValue()));
    }

    /** 활동 시간 초 → {@code "18분경"}. 정지 시점 표시에 쓴다. */
    public static String aroundMinute(Number seconds) {
        if (seconds == null) {
            return null;
        }
        return "%d분경".formatted((long) Math.rint(seconds.doubleValue() / 60.0));
    }

    /** 초 → {@code "27:40"} / {@code "1:05:12"}. 예상 기록 표시에 쓴다. */
    public static String raceTime(Number seconds) {
        if (seconds == null) {
            return null;
        }
        long total = (long) Math.rint(seconds.doubleValue());
        long hours = total / 3600;
        long minutes = (total % 3600) / 60;
        long secs = total % 60;
        return hours > 0
                ? "%d:%02d:%02d".formatted(hours, minutes, secs)
                : "%d:%02d".formatted(minutes, secs);
    }

    /** 소수 1자리 반올림. 미터 → 킬로미터 변환에 쓴다. */
    public static double round1(double value) {
        return Math.rint(value * 10.0) / 10.0;
    }

    /** 정수 반올림. */
    public static long roundToLong(double value) {
        return (long) Math.rint(value);
    }
}
