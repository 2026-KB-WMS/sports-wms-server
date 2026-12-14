-- 목록 조회 개선(#392): 목록 기본 정렬 컬럼에 인덱스를 둬 정렬 없이 앞 50건만 읽게 한다.
-- 지점 발주: requested_at, 출고: created_at, 재고 배정: allocated_at.
ALTER TABLE `store_order` ADD KEY `idx_store_order_requested_at` (`requested_at`);
ALTER TABLE `outbound` ADD KEY `idx_outbound_created_at` (`created_at`);
ALTER TABLE `stock_allocation` ADD KEY `idx_stock_allocation_allocated_at` (`allocated_at`);
