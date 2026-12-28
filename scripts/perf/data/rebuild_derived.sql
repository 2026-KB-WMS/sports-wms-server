-- 성능 테스트용 SQL 대량 적재 3단계: 앱이 서비스 코드에서 맞추는 파생 데이터를 원본으로 다시 만든다.
-- 개발 DB가 아닌 측정 전용 DB(wms_perf)에서만 실행한다. bulk_load_medium.sql, bulk_load_medium_orders.sql 뒤에 실행한다.
--
--   docker exec -i wms-db mysql -uroot -p<비밀번호> wms_perf < scripts/perf/data/rebuild_derived.sql
--
-- 왜 필요한가: DB를 새로 만들면 앱이 마이그레이션(V1__baseline.sql)을 먼저 적용해 빈 파생 테이블을 만든 뒤 적재한다.
-- 적재 SQL은 서비스 코드를 거치지 않아 아래 파생 데이터가 비고, 목록이 틀린 결과를 빠르게 돌려준다.
-- 채우는 식은 앱이 맞추는 기준과 같다. 지우고 다시 만들므로 여러 번 실행해도 된다.
--   - inventory_sku_summary  SKU×창고 재고 합계 (ADR-036, 로트 상태별 수량은 ADR-043)
--   - lot_warehouse          창고×로트 소속 (ADR-038)
--   - inventory_low_stock    재고 부족 (창고, SKU) (ADR-040). 합계 다음에 만든다
--   - inventory_section_summary  구역×SKU 재고 합계 (ADR-041)
--   - inbound_monthly_summary, outbound_monthly_summary  월×창고 입고·출고 완료 합계 (ADR-042)
-- 적재 SQL이 직접 채우는 것: 배정의 창고(ADR-039, bulk_load_medium_orders.sql).
-- 유통기한 정렬 컬럼(inventory_lot.lot_expiry_sort_date, lot.expiry_sort_date, ADR-037)은 적재 로트에 유통기한이 없어 기본값(9999-12-31)이 맞으므로 건드리지 않는다.
-- 앱이 이 DB에 붙어 있어도 되지만, 실행 중에는 요청을 보내지 않는다.

-- 1. SKU×창고 재고 합계. 가용 = 품질·로트 상태가 모두 AVAILABLE인 행의 on_hand - allocated
--    정상·격리·폐기·만료는 로트 상태별 보유 수량(ADR-043). 정상 = 가용 로트의 품질 가용 보유 수량
TRUNCATE TABLE `inventory_sku_summary`;
INSERT INTO `inventory_sku_summary`
  (`sku_id`, `warehouse_id`, `total_quantity`, `available_quantity`, `allocated_quantity`, `defective_quantity`,
   `sound_quantity`, `quarantined_quantity`, `disposed_quantity`, `expired_quantity`)
SELECT l.`sku_id`, ws.`warehouse_id`,
       SUM(il.`on_hand_quantity`),
       SUM(CASE WHEN il.`quality_status` = 'AVAILABLE' AND l.`status` = 'AVAILABLE'
                THEN il.`on_hand_quantity` - il.`allocated_quantity` ELSE 0 END),
       SUM(il.`allocated_quantity`),
       SUM(CASE WHEN il.`quality_status` = 'DEFECTIVE' THEN il.`on_hand_quantity` ELSE 0 END),
       SUM(CASE WHEN il.`quality_status` = 'AVAILABLE' AND l.`status` = 'AVAILABLE' THEN il.`on_hand_quantity` ELSE 0 END),
       SUM(CASE WHEN l.`status` = 'QUARANTINED' THEN il.`on_hand_quantity` ELSE 0 END),
       SUM(CASE WHEN l.`status` = 'DISPOSED' THEN il.`on_hand_quantity` ELSE 0 END),
       SUM(CASE WHEN l.`status` = 'EXPIRED' THEN il.`on_hand_quantity` ELSE 0 END)
FROM `inventory_lot` il
JOIN `lot` l ON l.`lot_id` = il.`lot_id`
JOIN `warehouse_section` ws ON ws.`section_id` = il.`section_id`
GROUP BY l.`sku_id`, ws.`warehouse_id`;

-- 2. 창고×로트 소속: 재고 행이 있었던 창고와 완료된 입고의 창고
TRUNCATE TABLE `lot_warehouse`;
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

-- 3. 재고 부족: 안전 재고보다 가용(합계 기준)이 적은 (창고, SKU). 재고가 없으면 가용 0
TRUNCATE TABLE `inventory_low_stock`;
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

-- 4. 구역×SKU 재고 합계. 수량 기준은 1번과 같다
TRUNCATE TABLE `inventory_section_summary`;
INSERT INTO `inventory_section_summary`
  (`section_id`, `sku_id`, `total_quantity`, `available_quantity`, `allocated_quantity`, `defective_quantity`)
SELECT il.`section_id`, l.`sku_id`,
       SUM(il.`on_hand_quantity`),
       SUM(CASE WHEN il.`quality_status` = 'AVAILABLE' AND l.`status` = 'AVAILABLE'
                THEN il.`on_hand_quantity` - il.`allocated_quantity` ELSE 0 END),
       SUM(il.`allocated_quantity`),
       SUM(CASE WHEN il.`quality_status` = 'DEFECTIVE' THEN il.`on_hand_quantity` ELSE 0 END)
FROM `inventory_lot` il
JOIN `lot` l ON l.`lot_id` = il.`lot_id`
GROUP BY il.`section_id`, l.`sku_id`
ORDER BY il.`section_id`, l.`sku_id`;

-- 5. 월×창고 입고·출고 완료 합계. 입고는 검수 완료 시각, 출고는 배송 완료 시각이 속한 달, 출고 창고는 지점 발주의 담당 창고
TRUNCATE TABLE `inbound_monthly_summary`;
INSERT INTO `inbound_monthly_summary` (`month_start`, `warehouse_id`, `inbound_count`, `received_quantity`)
SELECT DATE_FORMAT(i.`received_at`, '%Y-%m-01'), i.`warehouse_id`,
       COUNT(DISTINCT i.`inbound_id`), COALESCE(SUM(il.`received_quantity`), 0)
FROM `inbound` i
LEFT JOIN `inbound_line` il ON il.`inbound_id` = i.`inbound_id`
WHERE i.`status` = 'COMPLETED'
GROUP BY DATE_FORMAT(i.`received_at`, '%Y-%m-01'), i.`warehouse_id`;

TRUNCATE TABLE `outbound_monthly_summary`;
INSERT INTO `outbound_monthly_summary` (`month_start`, `warehouse_id`, `outbound_count`, `shipped_quantity`)
SELECT DATE_FORMAT(o.`delivered_at`, '%Y-%m-01'), so.`warehouse_id`,
       COUNT(DISTINCT o.`outbound_id`), COALESCE(SUM(ol.`shipped_quantity`), 0)
FROM `outbound` o
JOIN `store_order` so ON so.`store_order_id` = o.`store_order_id`
LEFT JOIN `outbound_line` ol ON ol.`outbound_id` = o.`outbound_id`
WHERE o.`status` = 'DELIVERED'
GROUP BY DATE_FORMAT(o.`delivered_at`, '%Y-%m-01'), so.`warehouse_id`;

SELECT (SELECT COUNT(*) FROM `inventory_sku_summary`) AS sku_summary_rows,
       (SELECT COUNT(*) FROM `lot_warehouse`) AS lot_warehouse_rows,
       (SELECT COUNT(*) FROM `inventory_low_stock`) AS low_stock_rows,
       (SELECT COUNT(*) FROM `inventory_section_summary`) AS section_summary_rows,
       (SELECT COUNT(*) FROM `inbound_monthly_summary`) AS inbound_monthly_rows,
       (SELECT COUNT(*) FROM `outbound_monthly_summary`) AS outbound_monthly_rows;
