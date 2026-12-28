-- 성능 테스트용 SQL 대량 적재 (docs/scenario/performance.md §3 중규모 단계, §9 1번 결정).
-- 개발 DB가 아닌 측정 전용 DB(wms_perf)에서만 실행한다. API 시드(seed_perf_small.py) 뒤에 실행한다.
-- 순서: seed_perf_small.py → 이 파일 → bulk_load_medium_orders.sql → rebuild_derived.sql(파생 데이터. 빼먹으면 목록이 틀린 결과를 낸다)
--
--   docker exec -i wms-db mysql -uroot -p<비밀번호> wms_perf < scripts/perf/data/bulk_load_medium.sql
--
-- 만드는 것(기본값): SKU가 합쳐서 5만 개가 되도록 상품·SKU를 채우고, 새 SKU마다 로트 8개와 재고 행,
-- 재고 이력 합계가 1천만 건이 되도록 로트마다 같은 수의 이력을 만든다.
-- 값을 바꾸려면 아래 SET을 고친다. 같은 DB에 두 번 실행하지 않는다(PERF 접두사 코드가 겹쳐 실패한다).
--
-- 정합성: 새 재고 행마다 이력은 입고 1건(+) 뒤에 출고 N건(-)이고 합계가 현재 수량과 같다.
-- 앱의 용량 검사를 거치지 않으므로 구역 수용량은 무시된다(측정용 데이터).

SET @target_skus = 50000;            -- 전체 SKU 목표(API 시드로 만든 수 포함)
SET @lots_per_sku = 8;               -- 새 SKU당 로트 수
SET @target_tx = 10000000;           -- 전체 재고 이력 목표(API 시드로 만든 수 포함)
SET @skus_per_product = 4;
SET @batch_lots = 20000;             -- 이력은 로트 2만 개 단위로 나눠 넣는다

SET @admin_id = (SELECT MIN(user_id) FROM users WHERE role = 'HQ_ADMIN');
SET @existing_skus = (SELECT COUNT(*) FROM product_sku);
SET @existing_tx = (SELECT COUNT(*) FROM inventory_transaction);
SET @new_skus = GREATEST(@target_skus - @existing_skus, 0);
SET @new_lots = @new_skus * @lots_per_sku;
SET @tx_per_lot = CEILING((@target_tx - @existing_tx) / GREATEST(@new_lots, 1));

SELECT @admin_id AS admin_id, @existing_skus AS existing_skus, @existing_tx AS existing_tx,
       @new_skus AS new_skus, @new_lots AS new_lots, @tx_per_lot AS tx_per_lot;

SET FOREIGN_KEY_CHECKS = 0;
SET UNIQUE_CHECKS = 0;
SET SESSION cte_max_recursion_depth = 200000;
SET @old_flush = @@GLOBAL.innodb_flush_log_at_trx_commit;
SET GLOBAL innodb_flush_log_at_trx_commit = 2;

DROP TABLE IF EXISTS perf_seq;
CREATE TABLE perf_seq (n INT PRIMARY KEY);
INSERT INTO perf_seq
WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM s WHERE n < 100000) SELECT n FROM s;

-- 1. 상품·SKU
SET @brand_min = (SELECT MIN(brand_id) FROM brand), @brand_cnt = (SELECT COUNT(*) FROM brand);
SET @cat_min = (SELECT MIN(category_id) FROM category), @cat_cnt = (SELECT COUNT(*) FROM category);
SET @new_products = CEILING(@new_skus / @skus_per_product);

INSERT INTO product (brand_id, category_id, product_code, name, status)
SELECT @brand_min + MOD(n, @brand_cnt), @cat_min + MOD(n, @cat_cnt),
       CONCAT('PERF-P', LPAD(n, 7, '0')), CONCAT('성능테스트 상품 ', n), 'ACTIVE'
FROM perf_seq WHERE n <= @new_products;

SET @first_perf_product = (SELECT MIN(product_id) FROM product WHERE product_code LIKE 'PERF-P%');

INSERT INTO product_sku (product_id, sku_code, name, current_purchase_price, current_supply_price, unit,
                         safety_stock_quantity, status)
SELECT @first_perf_product + FLOOR((n - 1) / @skus_per_product), CONCAT('PERF-S', LPAD(n, 7, '0')),
       CONCAT('성능테스트 SKU ', n), 10000 + MOD(n, 90) * 1000, 13000 + MOD(n, 90) * 1000, 'EA',
       MOD(n, 50), 'ACTIVE'
FROM perf_seq WHERE n <= @new_skus;

SET @first_perf_sku = (SELECT MIN(sku_id) FROM product_sku WHERE sku_code LIKE 'PERF-S%');

-- 2. 로트: SKU마다 @lots_per_sku개. 공급처는 기존 공급처에 돌려 가며 배정
SET @sup_min = (SELECT MIN(supplier_id) FROM supplier), @sup_cnt = (SELECT COUNT(*) FROM supplier);

INSERT INTO lot (sku_id, supplier_id, lot_number, manufactured_date, status, unit_cost)
SELECT @first_perf_sku + FLOOR((n - 1) / @lots_per_sku), @sup_min + MOD(n, @sup_cnt),
       CONCAT('PL', LPAD(n, 9, '0')), DATE_SUB('2026-12-01', INTERVAL MOD(n, 900) DAY), 'AVAILABLE',
       10000 + MOD(n, 90) * 1000
FROM perf_seq WHERE n <= LEAST(@new_lots, 100000);

-- perf_seq는 10만까지라 새 로트가 그보다 많으면 반복해서 채운다
DROP PROCEDURE IF EXISTS perf_fill_lots;
DELIMITER //
CREATE PROCEDURE perf_fill_lots()
BEGIN
  DECLARE done BIGINT DEFAULT 100000;
  WHILE done < @new_lots DO
    INSERT INTO lot (sku_id, supplier_id, lot_number, manufactured_date, status, unit_cost)
    SELECT @first_perf_sku + FLOOR((done + n - 1) / @lots_per_sku), @sup_min + MOD(done + n, @sup_cnt),
           CONCAT('PL', LPAD(done + n, 9, '0')), DATE_SUB('2026-12-01', INTERVAL MOD(done + n, 900) DAY),
           'AVAILABLE', 10000 + MOD(done + n, 90) * 1000
    FROM perf_seq WHERE done + n <= @new_lots;
    SET done = done + 100000;
  END WHILE;
END //
DELIMITER ;
CALL perf_fill_lots();
DROP PROCEDURE perf_fill_lots;

-- 3. 재고 행: 새 로트마다 한 행, 구역은 기존 구역에 돌려 가며 배정. 수량은 10~509
SET @first_perf_lot = (SELECT MIN(lot_id) FROM lot WHERE lot_number LIKE 'PL%');
SET @sec_cnt = (SELECT COUNT(*) FROM warehouse_section);
DROP TABLE IF EXISTS perf_sec;
CREATE TABLE perf_sec (rn INT PRIMARY KEY, section_id BIGINT NOT NULL);
INSERT INTO perf_sec SELECT ROW_NUMBER() OVER (ORDER BY section_id) - 1, section_id FROM warehouse_section;

DROP PROCEDURE IF EXISTS perf_fill_inventory;
DELIMITER //
CREATE PROCEDURE perf_fill_inventory()
BEGIN
  -- 자동 증가 번호는 문장 사이에 건너뛸 수 있어 로트 번호 구간으로 나눠 로트 테이블에서 읽는다
  DECLARE lo BIGINT DEFAULT @first_perf_lot;
  DECLARE hi BIGINT DEFAULT (SELECT MAX(lot_id) FROM lot);
  WHILE lo <= hi DO
    INSERT INTO inventory_lot (section_id, lot_id, on_hand_quantity, allocated_quantity, quality_status)
    SELECT sec.section_id, l.lot_id, 10 + MOD(l.lot_id * 7919, 500), 0, 'AVAILABLE'
    FROM lot l JOIN perf_sec sec ON sec.rn = MOD(l.lot_id, @sec_cnt)
    WHERE l.lot_id >= lo AND l.lot_id < lo + 100000 AND l.lot_number LIKE 'PL%';
    COMMIT;
    SET lo = lo + 100000;
  END WHILE;
END //
DELIMITER ;
CALL perf_fill_inventory();
DROP PROCEDURE perf_fill_inventory;

-- 4. 재고 이력: 재고 행마다 입고 1건(+수량 합) 뒤 출고 (@tx_per_lot - 1)건(각 d개).
--    이력 합계 = 현재 수량이 되도록 입고량 = 현재 수량 + (출고 건수 × d). 시각은 최근 3년에 흩뿌린다.
SET @first_perf_inv = (SELECT MIN(inventory_lot_id) FROM inventory_lot WHERE lot_id >= @first_perf_lot);
SET @last_perf_inv = (SELECT MAX(inventory_lot_id) FROM inventory_lot);

DROP PROCEDURE IF EXISTS perf_fill_tx;
DELIMITER //
CREATE PROCEDURE perf_fill_tx()
BEGIN
  DECLARE lo BIGINT DEFAULT @first_perf_inv;
  WHILE lo <= @last_perf_inv DO
    INSERT INTO inventory_transaction (inventory_lot_id, transaction_type, quantity_delta, before_quantity,
                                       after_quantity, reference_type, reference_id, created_by, created_at)
    SELECT il.inventory_lot_id,
           IF(k.n = 1, 'INBOUND', 'OUTBOUND'),
           IF(k.n = 1, il.on_hand_quantity + (@tx_per_lot - 1) * d.d, -d.d),
           IF(k.n = 1, 0, il.on_hand_quantity + (@tx_per_lot - k.n + 1) * d.d),
           il.on_hand_quantity + (@tx_per_lot - k.n) * d.d,
           IF(k.n = 1, 'INBOUND', 'OUTBOUND'),
           il.inventory_lot_id * 100 + k.n,
           @admin_id,
           DATE_ADD(DATE_SUB('2026-12-01', INTERVAL 1095 DAY),
                    INTERVAL (MOD(il.inventory_lot_id * 7919, 1090) * 86400 + k.n * 3600) SECOND)
    FROM inventory_lot il
    JOIN perf_seq k ON k.n <= @tx_per_lot
    JOIN (SELECT 1 AS d UNION ALL SELECT 2 UNION ALL SELECT 3) d ON d.d = 1 + MOD(il.inventory_lot_id, 3)
    WHERE il.inventory_lot_id >= lo AND il.inventory_lot_id < lo + @batch_lots;
    COMMIT;
    SET lo = lo + @batch_lots;
  END WHILE;
END //
DELIMITER ;
CALL perf_fill_tx();
DROP PROCEDURE perf_fill_tx;

DROP TABLE perf_seq;
DROP TABLE perf_sec;
SET GLOBAL innodb_flush_log_at_trx_commit = @old_flush;
SET UNIQUE_CHECKS = 1;
SET FOREIGN_KEY_CHECKS = 1;

ANALYZE TABLE product, product_sku, lot, inventory_lot, inventory_transaction;

SELECT 'product_sku' AS tbl, COUNT(*) AS cnt FROM product_sku
UNION ALL SELECT 'lot', COUNT(*) FROM lot
UNION ALL SELECT 'inventory_lot', COUNT(*) FROM inventory_lot
UNION ALL SELECT 'inventory_transaction', COUNT(*) FROM inventory_transaction;
