-- 구역×SKU 재고 합계(ADR-041). 구역별 재고 목록이 재고 행을 매번 합산하지 않도록 재고 변경과 같은 트랜잭션에서 맞춘다.
-- 수량 기준은 inventory_sku_summary(ADR-036)와 같다.
CREATE TABLE `inventory_section_summary` (
  `inventory_section_summary_id` bigint NOT NULL AUTO_INCREMENT,
  `section_id` bigint NOT NULL,
  `sku_id` bigint NOT NULL,
  `total_quantity` bigint NOT NULL DEFAULT '0',
  `available_quantity` bigint NOT NULL DEFAULT '0',
  `allocated_quantity` bigint NOT NULL DEFAULT '0',
  `defective_quantity` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`inventory_section_summary_id`),
  UNIQUE KEY `uk_inventory_section_summary_section_sku` (`section_id`,`sku_id`),
  KEY `idx_inventory_section_summary_total` (`section_id`,`total_quantity`,`sku_id`),
  KEY `idx_inventory_section_summary_sku` (`sku_id`),
  CONSTRAINT `fk_inventory_section_summary_section` FOREIGN KEY (`section_id`) REFERENCES `warehouse_section` (`section_id`),
  CONSTRAINT `fk_inventory_section_summary_sku` FOREIGN KEY (`sku_id`) REFERENCES `product_sku` (`sku_id`)
);

-- 기존 재고 행으로 채운다. 재고 행이 있는 (구역, SKU)마다 한 행이다.
INSERT INTO inventory_section_summary
    (section_id, sku_id, total_quantity, available_quantity, allocated_quantity, defective_quantity)
SELECT il.section_id, l.sku_id,
       SUM(il.on_hand_quantity),
       SUM(CASE WHEN il.quality_status = 'AVAILABLE' AND l.status = 'AVAILABLE'
                THEN il.on_hand_quantity - il.allocated_quantity ELSE 0 END),
       SUM(il.allocated_quantity),
       SUM(CASE WHEN il.quality_status = 'DEFECTIVE' THEN il.on_hand_quantity ELSE 0 END)
FROM inventory_lot il
JOIN lot l ON l.lot_id = il.lot_id
GROUP BY il.section_id, l.sku_id
ORDER BY il.section_id, l.sku_id;
