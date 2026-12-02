-- 용어 퀴즈 (2026-12-02)
-- 용어 퀴즈 화면(/guide/glossary-quiz): 하루 한 용어, 뜻을 내 말로 적으면 AI 가 용어 사전 풀이와 비교해 채점한다.
-- 같은 날 여러 번 풀면 여러 줄이 쌓인다(화면은 마지막 것을 보여준다).
-- 여러 번 실행해도 안전하다.
CREATE TABLE IF NOT EXISTS `riding_db`.`glossary_quiz_attempt` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT,
    `user_id`     BIGINT       NOT NULL DEFAULT 1,
    `quiz_date`   DATE         NOT NULL COMMENT '푼 날 (KST)',
    `term`        VARCHAR(50)  NOT NULL COMMENT '용어 사전 term',
    `answer`      TEXT         NOT NULL COMMENT '내가 적은 뜻',
    `verdict`     VARCHAR(10)  NOT NULL COMMENT 'correct | partial | wrong',
    `score`       INT          NOT NULL DEFAULT 0 COMMENT '0~100',
    `feedback`    TEXT         NULL COMMENT 'AI 채점 설명',
    `missing`     TEXT         NULL COMMENT '빠진·틀린 부분',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_glossary_quiz_user_date` (`user_id`, `quiz_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='용어 퀴즈 풀이 기록';
