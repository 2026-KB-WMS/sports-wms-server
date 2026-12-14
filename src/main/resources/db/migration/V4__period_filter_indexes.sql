-- 기간 필터(필수)와 그 범위의 건수 조회를 인덱스 범위 스캔으로 처리하기 위한 인덱스 (#394)
ALTER TABLE inbound ADD KEY idx_inbound_arrived_at (arrived_at);
ALTER TABLE purchase_order ADD KEY idx_purchase_order_created_at (created_at);
ALTER TABLE supplier_order ADD KEY idx_supplier_order_created_at (created_at);
