-- 로트별 재고의 기본 정렬(유통기한 임박순)을 인덱스로 처리하려고 로트 유통기한을 재고 행에 복사한다(ADR-037).
-- 유통기한이 없는 로트는 9999-12-31로 둬 오름차순에서 맨 뒤에 온다. 로트 유통기한은 바뀌지 않아 행을 만들 때만 쓴다.
ALTER TABLE `inventory_lot`
  ADD COLUMN `lot_expiry_sort_date` date NOT NULL DEFAULT '9999-12-31';

-- updated_at을 그대로 둬, 복사 때문에 재고 행의 수정 시각이 바뀌지 않게 한다.
UPDATE `inventory_lot` il
JOIN `lot` l ON l.`lot_id` = il.`lot_id`
SET il.`lot_expiry_sort_date` = l.`expiry_date`,
    il.`updated_at` = il.`updated_at`
WHERE l.`expiry_date` IS NOT NULL;

ALTER TABLE `inventory_lot`
  ADD KEY `idx_inventory_lot_expiry_sort` (`lot_expiry_sort_date`, `inventory_lot_id`);
