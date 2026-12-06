package com.isixs.paceon.domain.ranking.repository;

/** Bounded query result containing the top 100 and the viewer's surrounding rows. */
public interface RankingRow {
    Long getRank();
    Long getDisplayPosition();
    Integer getUserId();
    String getNickname();
    Short getTier();
    Long getDistanceM();
    Integer getBest1KmPace();
}
