-- 로트 목록의 기본 정렬(유통기한 임박순)을 인덱스로 처리하려고 정렬용 유통기한을 로트에 둔다(ADR-037, #413).
-- 유통기한이 없는 로트는 9999-12-31로 둬 오름차순에서 맨 뒤에 온다. 로트 유통기한은 바뀌지 않아 행을 만들 때만 쓴다.
ALTER TABLE `lot`
  ADD COLUMN `expiry_sort_date` date NOT NULL DEFAULT '9999-12-31';

-- updated_at을 그대로 둬, 복사 때문에 로트의 수정 시각이 바뀌지 않게 한다.
UPDATE `lot`
SET `expiry_sort_date` = `expiry_date`,
    `updated_at` = `updated_at`
WHERE `expiry_date` IS NOT NULL;

ALTER TABLE `lot`
  ADD KEY `idx_lot_expiry_sort` (`expiry_sort_date`, `lot_id`);
