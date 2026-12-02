-- 연금복권720+ draw_date 를 회차 기준으로 다시 맞춘다 (2026-12-02).
-- Schema: lotto_db / Table: pension_numbers
-- 1회 = 2020-05-07(목), 매주 목요일 → draw_date = 2020-05-07 + 7일 × (회차-1), 형식 yyyy-MM-dd.
-- 333~343회는 data_pipeline 시험 실행이 잘못된 기준(331=2024-09-03)으로 넣었고, 그 전 행들도 스크래핑 값이 어긋나 있어
-- (PensionNumberRowDto 주석 참고) 전 회차를 계산값으로 맞춘다. 행 삭제 없음, 여러 번 실행해도 결과가 같다.

UPDATE `lotto_db`.`pension_numbers`
SET `draw_date` = DATE_FORMAT(DATE_ADD('2020-05-07', INTERVAL (`round_number` - 1) * 7 DAY), '%Y-%m-%d')
WHERE `round_number` >= 1
  AND (`draw_date` IS NULL
       OR `draw_date` <> DATE_FORMAT(DATE_ADD('2020-05-07', INTERVAL (`round_number` - 1) * 7 DAY), '%Y-%m-%d'));
