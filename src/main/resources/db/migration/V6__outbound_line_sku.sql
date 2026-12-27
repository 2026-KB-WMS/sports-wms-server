-- 출고 항목에 배정된 발주 항목의 SKU를 직접 저장한다(ADR-044).
-- 상위 출고 SKU 집계가 출고 항목마다 재고 배정 → 지점 발주 항목을 따라가지 않고 인덱스만 읽게 한다.
ALTER TABLE `outbound_line` ADD COLUMN `sku_id` bigint NULL AFTER `allocation_id`;

UPDATE `outbound_line` ol
JOIN `stock_allocation` sa ON sa.`allocation_id` = ol.`allocation_id`
JOIN `store_order_line` sol ON sol.`store_order_line_id` = sa.`store_order_line_id`
SET ol.`sku_id` = sol.`sku_id`;

ALTER TABLE `outbound_line`
    MODIFY COLUMN `sku_id` bigint NOT NULL,
    ADD KEY `idx_outbound_line_outbound_sku` (`outbound_id`, `sku_id`, `shipped_quantity`),
    ADD KEY `idx_outbound_line_sku_id` (`sku_id`),
    ADD CONSTRAINT `fk_outbound_line_sku` FOREIGN KEY (`sku_id`) REFERENCES `product_sku` (`sku_id`);
