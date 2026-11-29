package com.lifemetrics.backend.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 라이딩 훈련 목표. 라이딩 목표 화면에서 FTP·체중·케이던스 목표를 정해 저장한다.
 * 한 사용자당 ACTIVE 는 하나 — 새로 저장하면 이전 것은 ARCHIVED.
 */
@Entity
@Table(name = "ride_training_goal")
@Getter
@Setter
@NoArgsConstructor
public class RideTrainingGoal {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private String status;

    /** ENDURANCE | FTP | CLIMB | VO2 */
    @Column(nullable = false)
    private String focus;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "weekly_hours")
    private Double weeklyHours;

    @Column(name = "start_ftp")
    private Integer startFtp;

    @Column(name = "target_ftp", nullable = false)
    private Integer targetFtp;

    @Column(name = "start_weight")
    private Double startWeight;

    @Column(name = "target_weight")
    private Double targetWeight;

    @Column(name = "start_cadence")
    private Integer startCadence;

    @Column(name = "target_cadence")
    private Integer targetCadence;

    private String notes;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;
}
