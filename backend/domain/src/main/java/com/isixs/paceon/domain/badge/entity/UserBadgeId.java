package com.isixs.paceon.domain.badge.entity;

import java.io.Serializable;
import java.util.Objects;

public class UserBadgeId implements Serializable {

    private Integer userId;
    private String badgeCode;

    public UserBadgeId() {
    }

    public UserBadgeId(Integer userId, String badgeCode) {
        this.userId = userId;
        this.badgeCode = badgeCode;
    }

    public Integer getUserId() {
        return userId;
    }

    public String getBadgeCode() {
        return badgeCode;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof UserBadgeId that)) {
            return false;
        }
        return Objects.equals(userId, that.userId)
                && Objects.equals(badgeCode, that.badgeCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, badgeCode);
    }
}
