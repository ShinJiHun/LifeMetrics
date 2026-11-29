-- 라이딩 훈련 목표 (2026-11-29)
-- 라이딩 목표 화면(/plan/ride-goal)에서 정한 FTP·체중·케이던스 목표. 새로 저장하면 이전 ACTIVE 는 ARCHIVED 로.
-- ddl-auto=none 이라 수동 적용. 스키마 이름을 넣지 않았으니 USE riding_db; (dev 는 USE riding_db_dev;) 뒤에 실행한다.
-- 멱등: 여러 번 실행해도 안전.
CREATE TABLE IF NOT EXISTS ride_training_goal (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id          BIGINT        NOT NULL DEFAULT 1,
    status           VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE | ARCHIVED',
    focus            VARCHAR(20)   NOT NULL DEFAULT 'FTP' COMMENT 'ENDURANCE | FTP | CLIMB | VO2',
    start_date       DATE          NOT NULL,
    target_date      DATE          NOT NULL,
    weekly_hours     DECIMAL(4, 1) NULL COMMENT '주당 훈련 시간',
    start_ftp        INT           NULL,
    target_ftp       INT           NOT NULL,
    start_weight     DECIMAL(5, 1) NULL,
    target_weight    DECIMAL(5, 1) NULL,
    start_cadence    INT           NULL COMMENT '설정 당시 최근 90일 평균 케이던스',
    target_cadence   INT           NULL COMMENT '평지·지구력 주행 목표 케이던스',
    notes            TEXT          NULL,
    created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_ride_training_goal_user_status (user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='라이딩 훈련 목표';
