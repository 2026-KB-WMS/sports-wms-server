-- SKU×창고 재고 합계 (ADR-036). 재고 행·로트 상태가 바뀔 때 같은 트랜잭션에서 차이만큼 더한다.
-- 행이 있으면 그 창고에 그 SKU의 재고 행이 하나 이상 있다는 뜻이다(수량 0 포함).
CREATE TABLE `inventory_sku_summary` (
  `inventory_sku_summary_id` bigint NOT NULL AUTO_INCREMENT,
  `sku_id` bigint NOT NULL,
  `warehouse_id` bigint NOT NULL,
  `total_quantity` bigint NOT NULL DEFAULT '0',
  `available_quantity` bigint NOT NULL DEFAULT '0',
  `allocated_quantity` bigint NOT NULL DEFAULT '0',
  `defective_quantity` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`inventory_sku_summary_id`),
  UNIQUE KEY `uk_inventory_sku_summary_sku_warehouse` (`sku_id`,`warehouse_id`),
  KEY `idx_inventory_sku_summary_warehouse` (`warehouse_id`),
  CONSTRAINT `fk_inventory_sku_summary_sku` FOREIGN KEY (`sku_id`) REFERENCES `product_sku` (`sku_id`),
  CONSTRAINT `fk_inventory_sku_summary_warehouse` FOREIGN KEY (`warehouse_id`) REFERENCES `warehouse` (`warehouse_id`)
);

-- 기존 재고로 채운다. 가용 수량 기준은 조회 쿼리와 같다(품질·로트 상태가 모두 AVAILABLE인 행의 on_hand - allocated).
INSERT INTO `inventory_sku_summary`
  (`sku_id`, `warehouse_id`, `total_quantity`, `available_quantity`, `allocated_quantity`, `defective_quantity`)
SELECT l.`sku_id`, ws.`warehouse_id`,
       SUM(il.`on_hand_quantity`),
       SUM(CASE WHEN il.`quality_status` = 'AVAILABLE' AND l.`status` = 'AVAILABLE'
                THEN il.`on_hand_quantity` - il.`allocated_quantity` ELSE 0 END),
       SUM(il.`allocated_quantity`),
       SUM(CASE WHEN il.`quality_status` = 'DEFECTIVE' THEN il.`on_hand_quantity` ELSE 0 END)
FROM `inventory_lot` il
JOIN `lot` l ON l.`lot_id` = il.`lot_id`
JOIN `warehouse_section` ws ON ws.`section_id` = il.`section_id`
GROUP BY l.`sku_id`, ws.`warehouse_id`;
