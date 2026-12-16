-- 배정의 창고 (ADR-039). 배정 목록의 창고 조건과 기간 정렬을 (창고, 배정 일시, 배정) 인덱스로 처리한다.
-- 값은 배정할 때의 지점 발주 창고이고 이후 바뀌지 않는다(배정은 그 창고의 재고만 고른다).
-- 해제된 배정만 남은 발주를 다른 창고로 재배정하면, 기존 배정은 원래 창고에 남는다.
ALTER TABLE `stock_allocation` ADD COLUMN `warehouse_id` bigint NULL AFTER `inventory_lot_id`;

UPDATE `stock_allocation` a
JOIN `store_order_line` sl ON sl.`store_order_line_id` = a.`store_order_line_id`
JOIN `store_order` o ON o.`store_order_id` = sl.`store_order_id`
SET a.`warehouse_id` = o.`warehouse_id`;

ALTER TABLE `stock_allocation`
  MODIFY COLUMN `warehouse_id` bigint NOT NULL,
  ADD KEY `idx_stock_allocation_warehouse_allocated_at` (`warehouse_id`, `allocated_at`, `allocation_id`),
  ADD CONSTRAINT `fk_stock_allocation_warehouse` FOREIGN KEY (`warehouse_id`) REFERENCES `warehouse` (`warehouse_id`);
