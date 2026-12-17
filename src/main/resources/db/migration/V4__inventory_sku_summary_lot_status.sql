-- SKU×창고 재고 합계에 로트 상태별 보유 수량을 추가한다(ADR-043). 본사 대시보드의 재고 총량(정상·격리·폐기·만료·불량)을
-- 재고 행 전체 집계 없이 읽는다. 로트 상태가 우선이고, 가용 로트의 품질 가용 보유 수량이 정상이다.
ALTER TABLE `inventory_sku_summary`
  ADD COLUMN `sound_quantity` bigint NOT NULL DEFAULT '0',
  ADD COLUMN `quarantined_quantity` bigint NOT NULL DEFAULT '0',
  ADD COLUMN `disposed_quantity` bigint NOT NULL DEFAULT '0',
  ADD COLUMN `expired_quantity` bigint NOT NULL DEFAULT '0';

-- 기존 재고 행으로 채운다. 합계 행은 재고 행이 있는 (SKU, 창고)마다 이미 있다.
UPDATE inventory_sku_summary iss
JOIN (
  SELECT l.sku_id, ws.warehouse_id,
         SUM(CASE WHEN l.status = 'AVAILABLE' AND il.quality_status = 'AVAILABLE' THEN il.on_hand_quantity ELSE 0 END) AS sound,
         SUM(CASE WHEN l.status = 'QUARANTINED' THEN il.on_hand_quantity ELSE 0 END) AS quarantined,
         SUM(CASE WHEN l.status = 'DISPOSED' THEN il.on_hand_quantity ELSE 0 END) AS disposed,
         SUM(CASE WHEN l.status = 'EXPIRED' THEN il.on_hand_quantity ELSE 0 END) AS expired
  FROM inventory_lot il
  JOIN lot l ON l.lot_id = il.lot_id
  JOIN warehouse_section ws ON ws.section_id = il.section_id
  GROUP BY l.sku_id, ws.warehouse_id
) x ON x.sku_id = iss.sku_id AND x.warehouse_id = iss.warehouse_id
SET iss.sound_quantity = x.sound,
    iss.quarantined_quantity = x.quarantined,
    iss.disposed_quantity = x.disposed,
    iss.expired_quantity = x.expired;
