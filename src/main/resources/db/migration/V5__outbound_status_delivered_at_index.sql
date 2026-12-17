-- 본사 대시보드 추이의 이번 달 출고 상위 SKU가 배송 완료 출고 전체를 읽은 뒤 배송 완료 시각으로 거르지 않고,
-- 해당 달의 배송 완료 출고만 찾도록 한다(ADR-033에서 보류했던 월 범위 인덱스).
CREATE INDEX `idx_outbound_status_delivered` ON `outbound` (`status`, `delivered_at`);
