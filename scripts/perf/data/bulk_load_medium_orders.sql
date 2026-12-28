-- 성능 테스트용 SQL 대량 적재 2단계: 업무 문서(발주·배정·출고·입고·창고 발주) (docs/scenario/performance.md §3, §9 1번 결정).
-- 개발 DB가 아닌 측정 전용 DB(wms_perf)에서만 실행한다. bulk_load_medium.sql(SKU·로트·재고·재고 이력) 뒤에 실행한다.
-- 이 파일 다음에 rebuild_derived.sql로 파생 데이터(합계·로트 소속·재고 부족)를 다시 만든다.
--
--   docker exec -i wms-db mysql -uroot -p<비밀번호> wms_perf < scripts/perf/data/bulk_load_medium_orders.sql
--
-- 건수는 재고 이력 1천만 건 규모에 맞춘 가정이다(문서에 정해진 값이 없다). 이력 약 20건당 업무 1건, 업무 1건당 라인 2~3개.
--   지점 발주 20만(라인 3개씩 60만) / 재고 배정 약 51만 / 출고 약 17만(라인은 배정당 1개) /
--   창고 발주 5만(라인 2개씩 10만) / 입고 약 9만(라인 1개씩) / 상태 이력은 문서마다 1~2건
-- 지점 발주 상태 비율: 완료 80%, 배정됨 5%, 요청됨 5%, 반려 5%, 취소 5%. 출고·배정은 완료·배정됨 발주에만 만든다.
-- 창고 발주 상태 비율: 완료 90%, 요청됨 5%, 확정 5%. 입고는 완료된 창고 발주의 라인마다 1건씩 만든다.
--
-- 한계: 업무 문서만 만들고 재고(inventory_lot)와 재고 이력은 건드리지 않는다. 배정 수량이 재고의 allocated_quantity에
-- 반영되지 않고, 입고·출고가 재고 이력에 남지 않는다. 목록·단건 조회 성능을 보기 위한 데이터이며,
-- 재고 정합성 검사는 1단계 적재분(bulk_load_medium.sql)에 대해서만 의미가 있다.
-- 같은 DB에 두 번 실행하지 않는다(PSO·PPO 접두사 번호가 겹쳐 실패한다).

SET @n_so = 200000;                  -- 지점 발주 수
SET @lines_per_so = 3;
SET @n_po = 50000;                   -- 창고 발주 수
SET @lines_per_po = 2;

SET @orderer = (SELECT MIN(user_id) FROM users WHERE role = 'STORE_OWNER');
SET @manager = (SELECT MIN(user_id) FROM users WHERE role = 'WAREHOUSE_MANAGER');
SET @store_min = (SELECT MIN(store_id) FROM store), @store_cnt = (SELECT COUNT(*) FROM store);
SET @wh_min = (SELECT MIN(warehouse_id) FROM warehouse), @wh_cnt = (SELECT COUNT(*) FROM warehouse);
SET @sup_min = (SELECT MIN(supplier_id) FROM supplier), @sup_cnt = (SELECT COUNT(*) FROM supplier);

-- 앞 단계 적재가 끝난 뒤 새로 생긴 행만 골라내기 위한 기준 ID
SET @so_base = (SELECT COALESCE(MAX(store_order_id), 0) FROM store_order);
SET @sol_base = (SELECT COALESCE(MAX(store_order_line_id), 0) FROM store_order_line);
SET @alloc_base = (SELECT COALESCE(MAX(allocation_id), 0) FROM stock_allocation);
SET @ob_base = (SELECT COALESCE(MAX(outbound_id), 0) FROM outbound);
SET @po_base = (SELECT COALESCE(MAX(purchase_order_id), 0) FROM purchase_order);
SET @pol_base = (SELECT COALESCE(MAX(purchase_order_line_id), 0) FROM purchase_order_line);
SET @ib_base = (SELECT COALESCE(MAX(inbound_id), 0) FROM inbound);

SELECT @orderer AS orderer, @manager AS manager, @store_cnt AS stores, @wh_cnt AS warehouses,
       @so_base AS so_base, @po_base AS po_base;

SET FOREIGN_KEY_CHECKS = 0;
SET UNIQUE_CHECKS = 0;
SET @old_flush = @@GLOBAL.innodb_flush_log_at_trx_commit;
SET GLOBAL innodb_flush_log_at_trx_commit = 2;
SET SESSION cte_max_recursion_depth = 200000;

DROP TABLE IF EXISTS perf_seq;
CREATE TABLE perf_seq (n INT PRIMARY KEY);
INSERT INTO perf_seq
WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM s WHERE n < 100000) SELECT n FROM s;

-- 번호(1부터)로 실제 ID를 고르기 위한 조회 표. ID에 빈 곳이 있어도 안전하다.
DROP TABLE IF EXISTS perf_sku;
CREATE TABLE perf_sku (rn INT PRIMARY KEY, sku_id BIGINT NOT NULL);
INSERT INTO perf_sku SELECT ROW_NUMBER() OVER (ORDER BY sku_id), sku_id FROM product_sku;
SET @n_sku = (SELECT COUNT(*) FROM perf_sku);

DROP TABLE IF EXISTS perf_ilot;
CREATE TABLE perf_ilot (rn INT PRIMARY KEY, inventory_lot_id BIGINT NOT NULL);
INSERT INTO perf_ilot SELECT ROW_NUMBER() OVER (ORDER BY inventory_lot_id), inventory_lot_id FROM inventory_lot;
SET @n_ilot = (SELECT COUNT(*) FROM perf_ilot);

DROP TABLE IF EXISTS perf_lot;
CREATE TABLE perf_lot (rn INT PRIMARY KEY, lot_id BIGINT NOT NULL);
INSERT INTO perf_lot SELECT ROW_NUMBER() OVER (ORDER BY lot_id), lot_id FROM lot;
SET @n_lot = (SELECT COUNT(*) FROM perf_lot);

DROP TABLE IF EXISTS perf_sec;
CREATE TABLE perf_sec (rn INT PRIMARY KEY, section_id BIGINT NOT NULL);
INSERT INTO perf_sec SELECT ROW_NUMBER() OVER (ORDER BY section_id), section_id FROM warehouse_section;
SET @n_sec = (SELECT COUNT(*) FROM perf_sec);

DELIMITER //

-- 1. 지점 발주
DROP PROCEDURE IF EXISTS perf_fill_orders//
CREATE PROCEDURE perf_fill_orders()
BEGIN
  DECLARE done INT DEFAULT 0;
  WHILE done < @n_so DO
    INSERT INTO store_order (order_no, store_id, warehouse_id, status, requested_at, requested_delivery_at,
                             created_by, created_at)
    SELECT CONCAT('PSO', LPAD(done + n, 8, '0')),
           @store_min + MOD(done + n, @store_cnt),
           @wh_min + MOD(done + n, @wh_cnt),
           CASE MOD(done + n, 20) WHEN 16 THEN 'ASSIGNED' WHEN 17 THEN 'REQUESTED' WHEN 18 THEN 'REJECTED'
                WHEN 19 THEN 'CANCELED' ELSE 'COMPLETED' END,
           DATE_SUB('2026-12-14 00:00:00', INTERVAL MOD((done + n) * 7919, 525600) MINUTE),
           DATE_ADD(DATE_SUB('2026-12-14 00:00:00', INTERVAL MOD((done + n) * 7919, 525600) MINUTE), INTERVAL 3 DAY),
           @orderer,
           DATE_SUB('2026-12-14 00:00:00', INTERVAL MOD((done + n) * 7919, 525600) MINUTE)
    FROM perf_seq WHERE n <= LEAST(100000, @n_so - done);
    SET done = done + 100000;
  END WHILE;
END//

-- 2. 지점 발주 라인(발주당 3개, SKU는 서로 겹치지 않게 고른다)
DROP PROCEDURE IF EXISTS perf_fill_order_lines//
CREATE PROCEDURE perf_fill_order_lines()
BEGIN
  DECLARE lo BIGINT DEFAULT @so_base;
  DECLARE hi BIGINT DEFAULT (SELECT MAX(store_order_id) FROM store_order);
  WHILE lo < hi DO
    INSERT INTO store_order_line (store_order_id, sku_id, requested_quantity, allocated_quantity, shipped_quantity,
                                  requested_unit_supply_price, status, created_at)
    SELECT o.store_order_id, s.sku_id, 5 + MOD(o.i + k.n, 20),
           CASE WHEN o.status IN ('COMPLETED', 'ASSIGNED') THEN 5 + MOD(o.i + k.n, 20) ELSE 0 END,
           CASE WHEN o.status = 'COMPLETED' THEN 5 + MOD(o.i + k.n, 20) ELSE 0 END,
           13000,
           CASE WHEN o.status = 'COMPLETED' THEN 'COMPLETED' ELSE 'REQUESTED' END,
           o.requested_at
    FROM (SELECT store_order_id, status, requested_at, CAST(SUBSTRING(order_no, 4) AS UNSIGNED) AS i
          FROM store_order WHERE store_order_id > lo AND store_order_id <= lo + 33333) o
    JOIN perf_seq k ON k.n <= @lines_per_so
    JOIN perf_sku s ON s.rn = 1 + MOD(o.i * 7 + k.n * 13331, @n_sku);
    SET lo = lo + 33333;
  END WHILE;
END//

-- 3. 재고 배정(완료·배정됨 발주의 라인마다 1건)
DROP PROCEDURE IF EXISTS perf_fill_allocations//
CREATE PROCEDURE perf_fill_allocations()
BEGIN
  DECLARE lo BIGINT DEFAULT @sol_base;
  DECLARE hi BIGINT DEFAULT (SELECT MAX(store_order_line_id) FROM store_order_line);
  WHILE lo < hi DO
    INSERT INTO stock_allocation (store_order_line_id, inventory_lot_id, warehouse_id, allocated_quantity,
                                  picked_quantity, status, allocated_at, allocated_by, created_at)
    SELECT l.store_order_line_id, il.inventory_lot_id, o.warehouse_id, l.requested_quantity,
           CASE WHEN o.status = 'COMPLETED' THEN l.requested_quantity ELSE 0 END,
           CASE WHEN o.status = 'COMPLETED' THEN 'PICKED' ELSE 'ALLOCATED' END,
           DATE_ADD(o.requested_at, INTERVAL 1 HOUR), @manager, DATE_ADD(o.requested_at, INTERVAL 1 HOUR)
    FROM store_order_line l
    JOIN store_order o ON o.store_order_id = l.store_order_id
    JOIN perf_ilot il ON il.rn = 1 + MOD(l.store_order_line_id * 104729, @n_ilot)
    WHERE l.store_order_line_id > lo AND l.store_order_line_id <= lo + 100000
      AND o.status IN ('COMPLETED', 'ASSIGNED');
    SET lo = lo + 100000;
  END WHILE;
END//

-- 4. 출고(완료·배정됨 발주마다 1건)와 출고 라인(배정마다 1개)
DROP PROCEDURE IF EXISTS perf_fill_outbounds//
CREATE PROCEDURE perf_fill_outbounds()
BEGIN
  DECLARE lo BIGINT DEFAULT @so_base;
  DECLARE hi BIGINT DEFAULT (SELECT MAX(store_order_id) FROM store_order);
  WHILE lo < hi DO
    INSERT INTO outbound (outbound_no, store_order_id, status, shipped_at, shipped_by, delivered_at, created_at)
    SELECT CONCAT('POB', LPAD(CAST(SUBSTRING(o.order_no, 4) AS UNSIGNED), 8, '0')), o.store_order_id,
           CASE WHEN o.status = 'COMPLETED' THEN 'DELIVERED'
                WHEN MOD(CAST(SUBSTRING(o.order_no, 4) AS UNSIGNED) DIV 20, 2) = 0 THEN 'READY' ELSE 'PICKING' END,
           CASE WHEN o.status = 'COMPLETED' THEN DATE_ADD(o.requested_at, INTERVAL 1 DAY) END,
           CASE WHEN o.status = 'COMPLETED' THEN @manager END,
           CASE WHEN o.status = 'COMPLETED' THEN DATE_ADD(o.requested_at, INTERVAL 2 DAY) END,
           DATE_ADD(o.requested_at, INTERVAL 1 HOUR)
    FROM store_order o
    WHERE o.store_order_id > lo AND o.store_order_id <= lo + 100000 AND o.status IN ('COMPLETED', 'ASSIGNED');
    SET lo = lo + 100000;
  END WHILE;

  SET lo = @alloc_base;
  SET hi = (SELECT MAX(allocation_id) FROM stock_allocation);
  WHILE lo < hi DO
    INSERT INTO outbound_line (outbound_id, allocation_id, sku_id, shipped_quantity, confirmed_unit_supply_price, created_at)
    SELECT b.outbound_id, a.allocation_id, l.sku_id, a.picked_quantity,
           CASE WHEN a.status = 'PICKED' THEN 13000 END, a.created_at
    FROM stock_allocation a
    JOIN store_order_line l ON l.store_order_line_id = a.store_order_line_id
    JOIN outbound b ON b.store_order_id = l.store_order_id
    WHERE a.allocation_id > lo AND a.allocation_id <= lo + 100000;
    SET lo = lo + 100000;
  END WHILE;
END//

-- 5. 창고 발주와 라인(발주당 2개)
DROP PROCEDURE IF EXISTS perf_fill_purchase_orders//
CREATE PROCEDURE perf_fill_purchase_orders()
BEGIN
  DECLARE done INT DEFAULT 0;
  DECLARE lo BIGINT DEFAULT @po_base;
  DECLARE hi BIGINT;
  WHILE done < @n_po DO
    INSERT INTO purchase_order (purchase_order_no, warehouse_id, status, expected_at, created_by, created_at)
    SELECT CONCAT('PPO', LPAD(done + n, 8, '0')),
           @wh_min + MOD(done + n, @wh_cnt),
           CASE MOD(done + n, 20) WHEN 18 THEN 'REQUESTED' WHEN 19 THEN 'CONFIRMED' ELSE 'COMPLETED' END,
           DATE_ADD(DATE_SUB('2026-12-14 00:00:00', INTERVAL MOD((done + n) * 6203, 525600) MINUTE), INTERVAL 2 DAY),
           @manager,
           DATE_SUB('2026-12-14 00:00:00', INTERVAL MOD((done + n) * 6203, 525600) MINUTE)
    FROM perf_seq WHERE n <= LEAST(100000, @n_po - done);
    SET done = done + 100000;
  END WHILE;

  SET hi = (SELECT MAX(purchase_order_id) FROM purchase_order);
  WHILE lo < hi DO
    INSERT INTO purchase_order_line (purchase_order_id, sku_id, supplier_id, expected_quantity, received_quantity,
                                     line_amount, ordered_unit_price, status, created_at)
    SELECT p.purchase_order_id, s.sku_id, @sup_min + MOD(p.i, @sup_cnt),
           20 + MOD(p.i + k.n, 80),
           CASE WHEN p.status = 'COMPLETED' THEN 20 + MOD(p.i + k.n, 80) ELSE 0 END,
           (20 + MOD(p.i + k.n, 80)) * 10000, 10000,
           CASE WHEN p.status = 'COMPLETED' THEN 'COMPLETED' ELSE 'REQUESTED' END,
           p.created_at
    FROM (SELECT purchase_order_id, status, created_at, CAST(SUBSTRING(purchase_order_no, 4) AS UNSIGNED) AS i
          FROM purchase_order WHERE purchase_order_id > lo AND purchase_order_id <= lo + 50000) p
    JOIN perf_seq k ON k.n <= @lines_per_po
    JOIN perf_sku s ON s.rn = 1 + MOD(p.i * 11 + k.n * 7919, @n_sku);
    SET lo = lo + 50000;
  END WHILE;
END//

-- 6. 입고(완료된 창고 발주의 라인마다 1건)와 입고 라인
DROP PROCEDURE IF EXISTS perf_fill_inbounds//
CREATE PROCEDURE perf_fill_inbounds()
BEGIN
  DECLARE lo BIGINT DEFAULT @pol_base;
  DECLARE hi BIGINT DEFAULT (SELECT MAX(purchase_order_line_id) FROM purchase_order_line);
  WHILE lo < hi DO
    INSERT INTO inbound (inbound_no, purchase_order_id, warehouse_id, status, arrived_at, received_at, received_by,
                         created_at)
    SELECT CONCAT('PIB', LPAD(l.purchase_order_line_id, 8, '0')), l.purchase_order_id, p.warehouse_id, 'COMPLETED',
           DATE_ADD(p.created_at, INTERVAL 2 DAY), DATE_ADD(p.created_at, INTERVAL 2 DAY), @manager,
           DATE_ADD(p.created_at, INTERVAL 2 DAY)
    FROM purchase_order_line l
    JOIN purchase_order p ON p.purchase_order_id = l.purchase_order_id
    WHERE l.purchase_order_line_id > lo AND l.purchase_order_line_id <= lo + 100000 AND p.status = 'COMPLETED';
    SET lo = lo + 100000;
  END WHILE;

  SET lo = @ib_base;
  SET hi = (SELECT MAX(inbound_id) FROM inbound);
  WHILE lo < hi DO
    INSERT INTO inbound_line (inbound_id, purchase_order_line_id, lot_id, accepted_section_id, received_quantity,
                              accepted_quantity, defective_quantity, received_unit_price, line_amount, received_at,
                              received_by, created_at)
    SELECT b.inbound_id, l.purchase_order_line_id, lt.lot_id, sc.section_id, l.expected_quantity,
           l.expected_quantity, 0, l.ordered_unit_price, l.line_amount, b.received_at, @manager, b.received_at
    FROM inbound b
    JOIN purchase_order_line l
      ON l.purchase_order_line_id = CAST(SUBSTRING(b.inbound_no, 4) AS UNSIGNED)
    JOIN perf_lot lt ON lt.rn = 1 + MOD(l.purchase_order_line_id * 104729, @n_lot)
    JOIN perf_sec sc ON sc.rn = 1 + MOD(l.purchase_order_line_id, @n_sec)
    WHERE b.inbound_id > lo AND b.inbound_id <= lo + 100000;
    SET lo = lo + 100000;
  END WHILE;
END//

-- 7. 상태 이력(문서마다 최초 생성 1건 + 현재 상태로 바뀐 1건)
DROP PROCEDURE IF EXISTS perf_fill_history//
CREATE PROCEDURE perf_fill_history()
BEGIN
  DECLARE lo BIGINT;
  DECLARE hi BIGINT;

  SET lo = @so_base; SET hi = (SELECT MAX(store_order_id) FROM store_order);
  WHILE lo < hi DO
    INSERT INTO status_history (entity_type, entity_id, from_status, to_status, changed_by, changed_at)
    SELECT 'STORE_ORDER', store_order_id, NULL, 'REQUESTED', created_by, requested_at
    FROM store_order WHERE store_order_id > lo AND store_order_id <= lo + 100000
    UNION ALL
    SELECT 'STORE_ORDER', store_order_id, 'REQUESTED', status, @manager, DATE_ADD(requested_at, INTERVAL 1 HOUR)
    FROM store_order WHERE store_order_id > lo AND store_order_id <= lo + 100000 AND status <> 'REQUESTED';
    SET lo = lo + 100000;
  END WHILE;

  SET lo = @ob_base; SET hi = (SELECT MAX(outbound_id) FROM outbound);
  WHILE lo < hi DO
    INSERT INTO status_history (entity_type, entity_id, from_status, to_status, changed_by, changed_at)
    SELECT 'OUTBOUND', outbound_id, NULL, 'READY', @manager, created_at
    FROM outbound WHERE outbound_id > lo AND outbound_id <= lo + 100000
    UNION ALL
    SELECT 'OUTBOUND', outbound_id, 'READY', status, @manager, DATE_ADD(created_at, INTERVAL 1 HOUR)
    FROM outbound WHERE outbound_id > lo AND outbound_id <= lo + 100000 AND status <> 'READY';
    SET lo = lo + 100000;
  END WHILE;

  SET lo = @po_base; SET hi = (SELECT MAX(purchase_order_id) FROM purchase_order);
  WHILE lo < hi DO
    INSERT INTO status_history (entity_type, entity_id, from_status, to_status, changed_by, changed_at)
    SELECT 'PURCHASE_ORDER', purchase_order_id, NULL, 'REQUESTED', created_by, created_at
    FROM purchase_order WHERE purchase_order_id > lo AND purchase_order_id <= lo + 100000
    UNION ALL
    SELECT 'PURCHASE_ORDER', purchase_order_id, 'REQUESTED', status, @manager, DATE_ADD(created_at, INTERVAL 1 HOUR)
    FROM purchase_order WHERE purchase_order_id > lo AND purchase_order_id <= lo + 100000 AND status <> 'REQUESTED';
    SET lo = lo + 100000;
  END WHILE;

  SET lo = @ib_base; SET hi = (SELECT MAX(inbound_id) FROM inbound);
  WHILE lo < hi DO
    INSERT INTO status_history (entity_type, entity_id, from_status, to_status, changed_by, changed_at)
    SELECT 'INBOUND', inbound_id, NULL, 'ARRIVED', @manager, arrived_at
    FROM inbound WHERE inbound_id > lo AND inbound_id <= lo + 100000
    UNION ALL
    SELECT 'INBOUND', inbound_id, 'ARRIVED', 'COMPLETED', @manager, received_at
    FROM inbound WHERE inbound_id > lo AND inbound_id <= lo + 100000;
    SET lo = lo + 100000;
  END WHILE;
END//

DELIMITER ;

CALL perf_fill_orders();
CALL perf_fill_order_lines();
CALL perf_fill_allocations();
CALL perf_fill_outbounds();
CALL perf_fill_purchase_orders();
CALL perf_fill_inbounds();
CALL perf_fill_history();

DROP PROCEDURE perf_fill_orders;
DROP PROCEDURE perf_fill_order_lines;
DROP PROCEDURE perf_fill_allocations;
DROP PROCEDURE perf_fill_outbounds;
DROP PROCEDURE perf_fill_purchase_orders;
DROP PROCEDURE perf_fill_inbounds;
DROP PROCEDURE perf_fill_history;
DROP TABLE perf_seq;
DROP TABLE perf_sku;
DROP TABLE perf_ilot;
DROP TABLE perf_lot;
DROP TABLE perf_sec;

SET GLOBAL innodb_flush_log_at_trx_commit = @old_flush;
SET UNIQUE_CHECKS = 1;
SET FOREIGN_KEY_CHECKS = 1;

-- 건수 확인(정확한 수. 큰 테이블은 몇십 초 걸린다)
SELECT 'store_order' AS tbl, COUNT(*) AS cnt FROM store_order
UNION ALL SELECT 'store_order_line', COUNT(*) FROM store_order_line
UNION ALL SELECT 'stock_allocation', COUNT(*) FROM stock_allocation
UNION ALL SELECT 'outbound', COUNT(*) FROM outbound
UNION ALL SELECT 'outbound_line', COUNT(*) FROM outbound_line
UNION ALL SELECT 'purchase_order', COUNT(*) FROM purchase_order
UNION ALL SELECT 'purchase_order_line', COUNT(*) FROM purchase_order_line
UNION ALL SELECT 'inbound', COUNT(*) FROM inbound
UNION ALL SELECT 'inbound_line', COUNT(*) FROM inbound_line
UNION ALL SELECT 'status_history', COUNT(*) FROM status_history;
