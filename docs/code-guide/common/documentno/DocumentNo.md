# documentno

`common/documentno/` · 입고·창고 발주·공급처 발주서·출고·지점 발주 번호를 서버가 발급한다. 형식은 `접두어-yyyyMMdd-일련번호4자리`. 결정 배경은 [ADR-034](../../../adr/034-document-no-sequence.md).

## 흐름

서비스 → `DocumentNoIssuer.issue(type)` → 번호표 행 잠금 → 날짜 확인(바뀌었으면 1부터) → 번호 증가 → `IB-20261206-0007`

## DocumentNoType

| 값 | 접두어 | 쓰는 곳 |
|---|---|---|
| `INBOUND` | `IB` | `InboundService.registerInbound` |
| `PURCHASE_ORDER` | `PO` | `PurchaseOrderService.registerPurchaseOrder` |
| `SUPPLIER_ORDER` | `SO` | `PurchaseOrderService.confirmPurchaseOrder` (공급처마다 한 건) |
| `OUTBOUND` | `OB` | `OutboundService.createOutbound` |
| `STORE_ORDER` | `SO` | `StoreOrderService.registerStoreOrder` |

지점 발주와 공급처 발주서가 같은 `SO` 접두어를 쓰므로 번호표 행의 키는 접두어가 아니라 값의 이름이다.

## DocumentNoIssuer

| 메서드 | 설명 |
|---|---|
| `issue(type)` | `type.name()` 키의 번호표 행을 비관적 락으로 읽고(없으면 `saveAndFlush`로 생성), 락을 잡은 뒤 오늘 날짜를 읽어 `next(today)`로 번호를 올려 `%s-%s-%04d`로 만든다. 호출자의 트랜잭션이 필요하다(`Propagation.MANDATORY`) |

잠금은 호출자의 트랜잭션이 끝날 때 풀리므로 저장 직전에 호출한다.

## DocumentNoSequence

| 항목 | 내용 |
|---|---|
| 용도 | 종류별 마지막 발급 날짜와 일련번호를 저장하는 JPA 엔티티 |
| 테이블 | `document_no_sequence` (`V2__document_no_sequence.sql`이 5개 행을 미리 채운다) |
| 필드 | `sequenceKey`(PK, 길이 30), `lastDate`, `lastNo` |
| `next(today)` | `today`가 `lastDate`와 다르면 날짜를 바꾸고 `lastNo`를 0으로 되돌린 뒤 1 올린다 |
