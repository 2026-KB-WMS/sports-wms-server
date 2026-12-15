-- 창고×로트 소속 (ADR-038). 그 창고에 재고 행이 한 번이라도 생긴 로트다. 창고 관리자의 로트 목록 범위와
-- 유통기한 정렬을 이 테이블의 (창고, 정렬용 유통기한, 로트) 인덱스로 처리한다.
-- 재고 행은 지워지지 않고 로트 유통기한은 바뀌지 않아, 행은 재고 행을 처음 만들 때 한 번만 넣는다.
CREATE TABLE `lot_warehouse` (
  `lot_warehouse_id` bigint NOT NULL AUTO_INCREMENT,
  `warehouse_id` bigint NOT NULL,
  `lot_id` bigint NOT NULL,
  `lot_expiry_sort_date` date NOT NULL,
  PRIMARY KEY (`lot_warehouse_id`),
  UNIQUE KEY `uk_lot_warehouse_warehouse_lot` (`warehouse_id`,`lot_id`),
  KEY `idx_lot_warehouse_expiry_sort` (`warehouse_id`,`lot_expiry_sort_date`,`lot_id`),
  KEY `idx_lot_warehouse_lot_id` (`lot_id`),
  CONSTRAINT `fk_lot_warehouse_warehouse` FOREIGN KEY (`warehouse_id`) REFERENCES `warehouse` (`warehouse_id`),
  CONSTRAINT `fk_lot_warehouse_lot` FOREIGN KEY (`lot_id`) REFERENCES `lot` (`lot_id`)
);

-- 기존 범위 조건(재고 행이 있거나 입고 완료 이력이 있는 창고)과 같은 결과가 되도록 두 경로로 채운다.
-- 앱에서는 입고 완료가 항상 입고 창고의 구역에 재고 행을 만들므로, 이후에는 재고 행 생성만으로 충분하다.
INSERT INTO `lot_warehouse` (`warehouse_id`, `lot_id`, `lot_expiry_sort_date`)
SELECT x.`warehouse_id`, x.`lot_id`, COALESCE(l.`expiry_date`, '9999-12-31')
FROM (
  SELECT ws.`warehouse_id`, il.`lot_id`
  FROM `inventory_lot` il
  JOIN `warehouse_section` ws ON ws.`section_id` = il.`section_id`
  UNION
  SELECT ib.`warehouse_id`, ibl.`lot_id`
  FROM `inbound_line` ibl
  JOIN `inbound` ib ON ib.`inbound_id` = ibl.`inbound_id`
  WHERE ib.`status` = 'COMPLETED'
) x
JOIN `lot` l ON l.`lot_id` = x.`lot_id`;
