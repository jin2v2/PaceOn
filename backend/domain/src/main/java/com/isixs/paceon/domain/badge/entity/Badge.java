package com.isixs.paceon.domain.badge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Entity
@Table(name = "badges")
public class Badge {

    @Id
    @Column(name = "badge_code", nullable = false, updatable = false, length = 60)
    private String badgeCode;

    @Column(name = "category", nullable = false, length = 30)
    private String category;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "description", nullable = false, length = 255)
    private String description;

    @Column(name = "criteria_type", nullable = false, length = 40)
    private String criteriaType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "criteria_params", nullable = false)
    private Map<String, Object> criteriaParams;

    protected Badge() {
    }

    private Badge(
            String badgeCode,
            String category,
            String name,
            String description,
            String criteriaType,
            Map<String, Object> criteriaParams
    ) {
        this.badgeCode = Objects.requireNonNull(badgeCode);
        this.category = Objects.requireNonNull(category);
        this.name = Objects.requireNonNull(name);
        this.description = Objects.requireNonNull(description);
        this.criteriaType = Objects.requireNonNull(criteriaType);
        this.criteriaParams = immutableCopy(criteriaParams);
    }

    public static Badge create(
            String badgeCode,
            String category,
            String name,
            String description,
            String criteriaType,
            Map<String, Object> criteriaParams
    ) {
        return new Badge(
                badgeCode,
                category,
                name,
                description,
                criteriaType,
                criteriaParams
        );
    }

    public String getBadgeCode() {
        return badgeCode;
    }

    public String getCategory() {
        return category;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getCriteriaType() {
        return criteriaType;
    }

    public Map<String, Object> getCriteriaParams() {
        return immutableCopy(criteriaParams);
    }

    private static Map<String, Object> immutableCopy(Map<String, Object> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(source)));
    }
}
