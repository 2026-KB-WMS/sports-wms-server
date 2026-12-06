-- 업무 번호(입고·창고 발주·공급처 발주서·출고·지점 발주) 번호표 (이슈 #370).
-- 번호를 "당일 개수 + 1"로 만들면 동시에 등록할 때 같은 번호를 읽어 한쪽이 409로 실패한다.
-- 종류별로 한 행을 두고 잠근 채 올린다. 날짜가 바뀌면 애플리케이션이 1부터 다시 센다.

CREATE TABLE `document_no_sequence` (
  `sequence_key` varchar(30) NOT NULL,
  `last_date` date NOT NULL,
  `last_no` bigint NOT NULL,
  PRIMARY KEY (`sequence_key`)
);

-- 이미 오늘 발급된 번호가 있으면 그 최댓값에서 이어 간다(없으면 0). 오늘 번호가 없는 종류도 오늘 날짜로 시작한다.
INSERT INTO document_no_sequence (sequence_key, last_date, last_no)
SELECT 'INBOUND', CURDATE(),
       COALESCE(MAX(CAST(SUBSTRING_INDEX(inbound_no, '-', -1) AS UNSIGNED)), 0)
FROM inbound
WHERE inbound_no LIKE CONCAT('IB-', DATE_FORMAT(CURDATE(), '%Y%m%d'), '-%');

INSERT INTO document_no_sequence (sequence_key, last_date, last_no)
SELECT 'PURCHASE_ORDER', CURDATE(),
       COALESCE(MAX(CAST(SUBSTRING_INDEX(purchase_order_no, '-', -1) AS UNSIGNED)), 0)
FROM purchase_order
WHERE purchase_order_no LIKE CONCAT('PO-', DATE_FORMAT(CURDATE(), '%Y%m%d'), '-%');

INSERT INTO document_no_sequence (sequence_key, last_date, last_no)
SELECT 'SUPPLIER_ORDER', CURDATE(),
       COALESCE(MAX(CAST(SUBSTRING_INDEX(supplier_order_no, '-', -1) AS UNSIGNED)), 0)
FROM supplier_order
WHERE supplier_order_no LIKE CONCAT('SO-', DATE_FORMAT(CURDATE(), '%Y%m%d'), '-%');

INSERT INTO document_no_sequence (sequence_key, last_date, last_no)
SELECT 'OUTBOUND', CURDATE(),
       COALESCE(MAX(CAST(SUBSTRING_INDEX(outbound_no, '-', -1) AS UNSIGNED)), 0)
FROM outbound
WHERE outbound_no LIKE CONCAT('OB-', DATE_FORMAT(CURDATE(), '%Y%m%d'), '-%');

INSERT INTO document_no_sequence (sequence_key, last_date, last_no)
SELECT 'STORE_ORDER', CURDATE(),
       COALESCE(MAX(CAST(SUBSTRING_INDEX(order_no, '-', -1) AS UNSIGNED)), 0)
FROM store_order
WHERE order_no LIKE CONCAT('SO-', DATE_FORMAT(CURDATE(), '%Y%m%d'), '-%');
