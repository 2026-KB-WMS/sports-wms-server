-- 월×창고 입고·출고 완료 합계(ADR-042). 본사 대시보드가 월별 완료 건수·수량을 원본 전체 집계 없이 읽도록
-- 입고 완료·배송 완료 트랜잭션에서 더한다. 완료된 입고·출고는 바뀌지 않으므로 지난달 행은 다시 고치지 않는다.
CREATE TABLE `inbound_monthly_summary` (
  `inbound_monthly_summary_id` bigint NOT NULL AUTO_INCREMENT,
  `month_start` date NOT NULL,
  `warehouse_id` bigint NOT NULL,
  `inbound_count` bigint NOT NULL DEFAULT '0',
  `received_quantity` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`inbound_monthly_summary_id`),
  UNIQUE KEY `uk_inbound_monthly_summary_month_warehouse` (`month_start`,`warehouse_id`),
  KEY `idx_inbound_monthly_summary_warehouse` (`warehouse_id`),
  CONSTRAINT `fk_inbound_monthly_summary_warehouse` FOREIGN KEY (`warehouse_id`) REFERENCES `warehouse` (`warehouse_id`)
);

CREATE TABLE `outbound_monthly_summary` (
  `outbound_monthly_summary_id` bigint NOT NULL AUTO_INCREMENT,
  `month_start` date NOT NULL,
  `warehouse_id` bigint NOT NULL,
  `outbound_count` bigint NOT NULL DEFAULT '0',
  `shipped_quantity` bigint NOT NULL DEFAULT '0',
  PRIMARY KEY (`outbound_monthly_summary_id`),
  UNIQUE KEY `uk_outbound_monthly_summary_month_warehouse` (`month_start`,`warehouse_id`),
  KEY `idx_outbound_monthly_summary_warehouse` (`warehouse_id`),
  CONSTRAINT `fk_outbound_monthly_summary_warehouse` FOREIGN KEY (`warehouse_id`) REFERENCES `warehouse` (`warehouse_id`)
);

-- 기존 완료 건으로 채운다. 입고는 검수 완료 시각, 출고는 배송 완료 시각이 속한 달이다.
INSERT INTO inbound_monthly_summary (month_start, warehouse_id, inbound_count, received_quantity)
SELECT DATE_FORMAT(i.received_at, '%Y-%m-01'), i.warehouse_id,
       COUNT(DISTINCT i.inbound_id), COALESCE(SUM(il.received_quantity), 0)
FROM inbound i
LEFT JOIN inbound_line il ON il.inbound_id = i.inbound_id
WHERE i.status = 'COMPLETED'
GROUP BY DATE_FORMAT(i.received_at, '%Y-%m-01'), i.warehouse_id;

-- 출고에는 창고 컬럼이 없어 지점 발주의 담당 창고로 센다.
INSERT INTO outbound_monthly_summary (month_start, warehouse_id, outbound_count, shipped_quantity)
SELECT DATE_FORMAT(o.delivered_at, '%Y-%m-01'), so.warehouse_id,
       COUNT(DISTINCT o.outbound_id), COALESCE(SUM(ol.shipped_quantity), 0)
FROM outbound o
JOIN store_order so ON so.store_order_id = o.store_order_id
LEFT JOIN outbound_line ol ON ol.outbound_id = o.outbound_id
WHERE o.status = 'DELIVERED'
GROUP BY DATE_FORMAT(o.delivered_at, '%Y-%m-01'), so.warehouse_id;
