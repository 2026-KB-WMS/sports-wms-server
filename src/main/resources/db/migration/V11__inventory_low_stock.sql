-- 안전 재고보다 가용 재고가 적은 (창고, SKU)만 담는다 (ADR-040). 재고 합계·안전 재고·SKU 상태·창고가 바뀌는 트랜잭션 안에서 다시 계산한다.
-- 재고가 없는 SKU도 가용 0으로 들어간다. 비활성 SKU와 안전 재고 0인 SKU는 들어가지 않는다.
CREATE TABLE `inventory_low_stock` (
  `inventory_low_stock_id` bigint NOT NULL AUTO_INCREMENT,
  `warehouse_id` bigint NOT NULL,
  `sku_id` bigint NOT NULL,
  `available_quantity` bigint NOT NULL,
  `shortage_quantity` bigint NOT NULL,
  PRIMARY KEY (`inventory_low_stock_id`),
  UNIQUE KEY `uk_inventory_low_stock_warehouse_sku` (`warehouse_id`,`sku_id`),
  KEY `idx_inventory_low_stock_warehouse_shortage` (`warehouse_id`,`shortage_quantity`,`sku_id`),
  KEY `idx_inventory_low_stock_sku` (`sku_id`),
  CONSTRAINT `fk_inventory_low_stock_warehouse` FOREIGN KEY (`warehouse_id`) REFERENCES `warehouse` (`warehouse_id`),
  CONSTRAINT `fk_inventory_low_stock_sku` FOREIGN KEY (`sku_id`) REFERENCES `product_sku` (`sku_id`)
);

-- 지금 합계로 채운다. 가용 수량은 SKU×창고 합계(ADR-036)의 값이다.
INSERT INTO `inventory_low_stock` (`warehouse_id`, `sku_id`, `available_quantity`, `shortage_quantity`)
SELECT w.`warehouse_id`, s.`sku_id`,
       COALESCE(iss.`available_quantity`, 0),
       s.`safety_stock_quantity` - COALESCE(iss.`available_quantity`, 0)
FROM `product_sku` s
CROSS JOIN `warehouse` w
LEFT JOIN `inventory_sku_summary` iss ON iss.`sku_id` = s.`sku_id` AND iss.`warehouse_id` = w.`warehouse_id`
WHERE s.`status` = 'ACTIVE'
  AND s.`safety_stock_quantity` > 0
  AND COALESCE(iss.`available_quantity`, 0) < s.`safety_stock_quantity`;
