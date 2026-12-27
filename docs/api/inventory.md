# Inventory API 명세

> 기준은 레포. 2026-10-02 Notion(최종 수정 2026-09-24)에서 이전. 공통 규칙은 [conventions.md](conventions.md) 참고.
> Base path: `/api/v1/inventory`, `/api/v1/lots`. 목록 API 중 `GET /inventory`(#417), `/inventory/by-section`(#419), `/inventory/by-lot`(#407), `/inventory/low-stock`(#427), `/inventory/transactions`(#442)와 `/lots`(#413)는 커서 페이징(`size`·`sort`·`cursor`와 `data.cursorInfo`)이다. `/inventory/{inventoryId}/transactions`는 페이징 없음(`data.items`/`items[]`만). 404는 도메인별 코드 사용.

## 구현 대비 메모

- Notion 명세의 일반 `NOT_FOUND`는 현재 구현 기준(도메인별 404)과 다름 → conventions.md 기준 따름.
- 페이징·정렬은 5개 목록에만 적용했다(#292, 각 절의 "정렬" 참고). 안전 재고 미달 목록과 특정 재고 이력은 페이징 없이 고정 정렬을 쓴다(후자는 응답이 `inventoryLotId`와 `items[]`를 함께 담는 구조).
- 확정 필요(미결): 안전 재고를 창고별로 둘지 여부, `InventoryTransaction.reference_id`가 문서 헤더(Inbound/Outbound)인지 항목(Line)인지.
- 로트 상태 변경 `PATCH /lots/{lotId}/status`는 #215에서 추가했다(격리·해제·폐기). `EXPIRED`로 바꾸는 API와 만료를 자동 전환하는 작업은 없다(미결).
- 인가(#170): 재고 조정 처리자는 토큰 주체이며 `userId` 쿼리 파라미터는 받지 않는다. 담당 창고 검사는 서비스에서 한다: 목록은 `warehouseId`를 생략하면 담당 창고로 좁히고(본사는 전체), 지정한 `warehouseId`·`sectionId`(구역의 창고)가 담당이 아니면 403이다. 재고 상세·재고별 이력·조정은 재고 행의 창고가 담당이 아니면 403이다. 로트 목록은 담당 창고에 재고가 있거나 입고 완료 이력이 있는 로트만 보이며, 입고 중(검수 중)인 로트는 완료 전까지 창고 관리자 목록에 나타나지 않는다. 로트 상세는 응답을 담당 창고 항목으로 좁히고, 보이는 항목이 없으면 403이다.
- 수량은 BIGINT(정수). Lot은 별도 생성 API 없이 입고 검수 트랜잭션에서 find-or-create(UNIQUE(sku_id, supplier_id, lot_number), ADR-004 — Notion 원문 기준).

## 엔드포인트 목록 (8 + 3)

| Method | Path | 권한 | 설명 |
|---|---|---|---|
| GET | /inventory | WAREHOUSE_MANAGER, HQ_ADMIN | SKU 집계 재고 목록 |
| POST | /inventory/adjustments | WAREHOUSE_MANAGER | 재고 수량 조정 |
| GET | /inventory/by-section | WAREHOUSE_MANAGER, HQ_ADMIN | 구역 × SKU 단위 재고 목록 |
| GET | /inventory/by-lot | WAREHOUSE_MANAGER, HQ_ADMIN | 로트 단위 재고 목록 |
| GET | /inventory/low-stock | WAREHOUSE_MANAGER, HQ_ADMIN | 안전 재고 미만 SKU |
| GET | /inventory/transactions | WAREHOUSE_MANAGER, HQ_ADMIN | 전체 재고 증감 이력 |
| GET | /inventory/{inventoryId} | WAREHOUSE_MANAGER, HQ_ADMIN | 재고(InventoryLot) 상세 |
| GET | /inventory/{inventoryId}/transactions | WAREHOUSE_MANAGER, HQ_ADMIN | 특정 재고 증감 이력 |
| GET | /lots | WAREHOUSE_MANAGER, HQ_ADMIN | 로트 마스터 목록 |
| GET | /lots/{lotId} | WAREHOUSE_MANAGER, HQ_ADMIN | 로트 상세 |
| PATCH | /lots/{lotId}/status | HQ_ADMIN | 로트 상태 변경(격리·해제·폐기) |

## 공통 규칙

- 점주(STORE_OWNER)는 전 API 호출 불가(403). 공통 에러: 400 `VALIDATION_ERROR`, 401 `UNAUTHORIZED`, 403 `FORBIDDEN`.
- 데이터 범위: HQ_ADMIN은 전체 창고, WAREHOUSE_MANAGER는 본인이 배정된 창고(`WarehouseMember`)만. 비담당 창고·구역을 지정하면 403. `warehouseId` 생략 시 담당 창고 합산.
- 조회 API는 상태를 변경하지 않음.
- 품질 상태 `qualityStatus`: `AVAILABLE`(가용) / `DEFECTIVE`(불량). 검수 중은 `Inbound.status`, 할당은 `StockAllocation.status`/`allocated_quantity`로 관리(재고 행 상태에 두지 않음).
- 가용 수량 `availableQuantity`: `qualityStatus`와 로트 상태가 모두 `AVAILABLE`인 행만 `onHand - allocated`, 그 외 0.
- 코드 값: `transactionType`/`referenceType` = `INBOUND`/`OUTBOUND`/`ADJUSTMENT`; `Lot.status` = `AVAILABLE`/`EXPIRED`/`QUARANTINED`/`DISPOSED`(만료·격리·폐기 로트는 할당 불가).
- 원가(`unitCost`, `receivedUnitPrice`)는 HQ_ADMIN·WAREHOUSE_MANAGER에게만 제공.

## GET /inventory — SKU 집계 재고 (P1)

- Query: `skuId`, `warehouseId`, `keyword`(SKU 코드·명), `size`, `sort`, `cursor`. **커서 페이징**이다(2026-12-16, #417): 응답은 `data.items`와 `data.cursorInfo`이고 전체 건수와 페이지 번호는 없다. 다음·이전 페이지는 `cursorInfo.nextCursor`·`prevCursor`를 `cursor`로 보낸다([ADR-032](../adr/032-pagination-and-sorting.md), 공통 규칙은 [conventions.md](conventions.md)).
- 정렬: 기본은 `skuCode` 오름차순. `sort` 가능 필드: `skuCode`, `skuName`, `totalQuantity`, `availableQuantity`, `allocatedQuantity`, `defectiveQuantity`. 한 SKU가 한 행이다. 수량 정렬은 SKU×창고 합계를 SKU별로 묶어 정렬하므로 첫 페이지도 재고가 있는 SKU 전체를 읽는다.
- 응답 항목: `skuId, skuCode, skuName, unit, totalQuantity, availableQuantity, allocatedQuantity, defectiveQuantity`
- 집계: `totalQuantity`=보유 합, `allocatedQuantity`=할당 합, `defectiveQuantity`=DEFECTIVE 보유 합, `availableQuantity`=AVAILABLE 재고의 (보유−할당) 합. 재고가 없는 SKU는 목록 제외.
- 에러: 400(`size` 범위, 허용되지 않은 `sort` 포함, 읽을 수 없거나 다른 `sort`로 만든 `cursor`), 404(존재하지 않는 skuId/warehouseId 필터)

## POST /inventory/adjustments — 재고 조정 (P1)

- 권한: WAREHOUSE_MANAGER만, 담당 창고의 재고만.
- Body: `inventoryLotId`, `beforeQuantity`(화면에서 본 현재 수량), `afterQuantity`(≥0 정수), `reason`(≤500)
- 201. 응답: `transactionId, inventoryLotId, transactionType=ADJUSTMENT, quantityDelta, beforeQuantity, afterQuantity, reason, createdBy, createdAt, inventory{onHandQuantity, allocatedQuantity, availableQuantity}`
- 에러: 400(필수 누락, 음수, reason 누락/초과, before==after), 403(WAREHOUSE_MANAGER 아님/비담당 창고), 404(inventoryLot 없음), 409 `STALE_QUANTITY`(beforeQuantity ≠ 서버 현재값), 409 `BELOW_ALLOCATED_QUANTITY`(after < 할당 수량), 409 `SECTION_CAPACITY_EXCEEDED`(증량 시 구역 수용량 초과), 409 `SECTION_INACTIVE`(증량 시 구역이 비활성), 409 `WAREHOUSE_INACTIVE`(증량 시 구역의 창고가 비활성). 세 코드는 창고 도메인의 `WarehouseErrorCode`로, 구역 용량 증가(`WarehouseSectionCapacityService`)에서 던진다.
- 규칙:
  - `quantityDelta = after - before`(서버 계산, 0이면 400).
  - 수량 변경 + 구역 `current_capacity` 증감 + `InventoryTransaction` 기록은 단일 트랜잭션. 이력의 `transaction_type`=`reference_type`=`ADJUSTMENT`, `reference_id`=null.
  - 동시성: 재고 행을 비관적 락으로 잠근 뒤 `beforeQuantity` 비교. 잠금 순서 구역(section_id 오름차순) → 재고 행(inventory_lot_id 오름차순) — 입고·출고 차감(`ship`)과 동일(ADR-006). 출고 할당·해제(`allocate`/`release`)는 수용량을 바꾸지 않아 구역을 잠그지 않는다(2026-12-11 확정, [domain/outbound.md](../domain/outbound.md) "결정·미결" 2번). 할당과 입고 반영은 로트 상태를 확인하려고 재고 행보다 로트를 먼저 잠근다(#379).
  - 본사 승인 없이 창고 관리자가 즉시 반영. 성공 시 `last_counted_at`을 조정 시각으로 갱신(같은 트랜잭션).

## GET /inventory/by-section — 구역 × SKU 단위 재고

- Query: `warehouseId`(필수), `sectionId`(필수), `categoryId`, `skuId`, `keyword`(SKU 코드·명), `size`, `sort`, `cursor`. **커서 페이징**이다(2026-12-16, #419): 응답은 `data.items`와 `data.cursorInfo`이고 전체 건수와 페이지 번호는 없다. 다음·이전 페이지는 `cursorInfo.nextCursor`·`prevCursor`를 `cursor`로 보낸다([ADR-032](../adr/032-pagination-and-sorting.md), 공통 규칙은 [conventions.md](conventions.md)).
- **창고·구역 필수**(2026-12-15, #398): 둘 중 하나라도 없으면 400 `VALIDATION_ERROR`. 구역×SKU 조합이 재고 행 수만큼 많아 창고 전체를 묶으면 수십 초가 걸리기 때문이다. 화면은 창고와 그 창고의 첫 구역을 기본 선택한다.
- 정렬: 기본은 `warehouseId` → `sectionCode` → `skuCode` 오름차순(`sort`를 주면 그 필드 하나와 구역+SKU 순서를 보조 정렬로 쓴다). `sort` 가능 필드: `warehouseId`, `warehouseName`, `sectionCode`, `skuCode`, `skuName`, `categoryName`, `totalQuantity`, `availableQuantity`, `allocatedQuantity`, `defectiveQuantity`. 구역이 하나라 창고·구역 정렬은 결과 순서를 바꾸지 않는다. 수량 정렬은 구역의 재고 행을 SKU별로 모두 묶어 정렬하므로 다른 정렬보다 느리다.
- 응답 항목: `warehouseId, warehouseName, sectionId, sectionCode, sectionName, skuId, skuCode, skuName, unit, categoryId, categoryName, totalQuantity, availableQuantity, allocatedQuantity, defectiveQuantity`
- 집계: 구역과 SKU 조합마다 한 행. 수량 기준은 `GET /inventory`와 같다(`totalQuantity`=보유 합, `allocatedQuantity`=할당 합, `defectiveQuantity`=DEFECTIVE 보유 합, `availableQuantity`=AVAILABLE 재고의 (보유−할당) 합). 보유 0 행은 제외한다.
- `categoryId`는 SKU 상품의 카테고리와 정확히 일치하는 행만 걸러낸다(하위 카테고리 미포함).
- 구역×SKU 합계 테이블(ADR-041)을 읽는다. 재고 변경과 같은 트랜잭션에서 맞추므로 결과는 재고 행을 직접 합산한 값과 같다.
- 행을 눌러 로트별로 볼 때는 `GET /inventory/by-lot?warehouseId&sectionId&skuId`를 쓴다.
- 에러: 400(`warehouseId`·`sectionId` 누락, `size` 범위, 허용되지 않은 `sort` 포함, 읽을 수 없거나 다른 `sort`로 만든 `cursor`), 404(존재하지 않는 `warehouseId`/`sectionId`/`categoryId`/`skuId` 필터), 403(비담당 창고·구역)

## GET /inventory/by-lot — 로트 단위 재고

- Query: `skuId`, `warehouseId`, `sectionId`, `expiringBefore`(YYYY-MM-DD, 당일 포함), `qualityStatus`, `includeEmpty`(기본 false), `size`, `sort`, `cursor`. **커서 페이징**이다(2026-12-16, #407): 응답은 `data.items`와 `data.cursorInfo`이고 전체 건수와 페이지 번호는 없다. 다음·이전 페이지는 `cursorInfo.nextCursor`·`prevCursor`를 `cursor`로 보낸다. `page`는 받지 않는다([ADR-032](../adr/032-pagination-and-sorting.md), 공통 규칙은 [conventions.md](conventions.md)).
- 정렬: 기본은 `expiryDate` 오름차순(유통기한 없는 로트는 뒤, 같으면 `inventoryLotId` 오름차순). `sort` 가능 필드: `expiryDate`, `lotNumber`, `skuCode`, `sectionCode`, `onHandQuantity`, `allocatedQuantity`, `availableQuantity`, `qualityStatus`, `lastCountedAt`. `expiryDate`는 유통기한 없는 행을 먼 미래로 보고 정렬하므로 내림차순이면 없는 행이 앞에 온다. `lastCountedAt`은 실사 기록이 없는 행을 가장 이른 값으로 보고 정렬한다(오름차순이면 앞).
- 응답 항목: `inventoryLotId, lotId, lotNumber, skuId, skuCode, skuName, warehouseId, sectionId, sectionCode, sectionName, onHandQuantity, allocatedQuantity, availableQuantity, qualityStatus, expiryDate, lastCountedAt`
- Lot(마스터)과 InventoryLot(원장)을 조인. SKU 합산 없음. FEFO 피킹 기준 정렬. 기본적으로 보유 0 행 제외.
- 에러: 400(expiringBefore 형식, 읽을 수 없거나 다른 `sort`로 만든 `cursor` 등), 404(필터 대상 없음)

## GET /inventory/low-stock — 안전 재고 미만 (P2)

- Query: `warehouseId`(필수, 2026-12-15 #395), `keyword`, `size`, `sort`, `cursor`. `warehouseId`가 없으면 역할과 관계없이 400 `VALIDATION_ERROR`. 응답은 `data.items`와 `data.cursorInfo`이고 전체 건수는 없다(2026-12-16 #427, 이전에는 `page`와 `data.pageInfo`).
- 정렬: 기본은 `shortageQuantity` 내림차순(같으면 `skuCode` 오름차순, 그다음 `skuId`). `sort` 가능 필드: `skuCode`, `skuName`, `safetyStockQuantity`, `availableQuantity`, `shortageQuantity`.
- 응답 항목: `skuId, skuCode, skuName, unit, safetyStockQuantity, availableQuantity, shortageQuantity`
- 조건: `availableQuantity < safetyStockQuantity`("미만", 2026-09-24 확정). `shortage = safety - available`. 안전 재고 0(미설정) SKU와 비활성 SKU 제외. 재고가 전혀 없어도 안전 재고가 설정된 SKU는 available 0으로 포함. 지정한 창고 한 곳의 가용 재고와 비교한다(이전에는 데이터 범위 내 창고 합산과 비교했다. 안전 재고가 SKU마다 하나라 합산하면 한 창고의 부족이 다른 창고 재고에 가려져 창고 지정을 필수로 바꿨다). 알림 생성은 범위 밖.
- 조회는 부족한 (창고, SKU)만 담은 테이블을 읽는다([ADR-040](../adr/040-inventory-low-stock-table.md)). 이 테이블은 재고·안전 재고·SKU 상태·창고가 바뀌는 트랜잭션 안에서 다시 계산돼 결과는 이전 계산과 같다.

## GET /inventory/transactions — 전체 재고 이력 (P2)

- Query: `warehouseId`, `sectionId`, `skuId`, `lotId`, `transactionType`, `referenceType`, `referenceId`(referenceType과 함께), `createdFrom`, `createdTo`(ISO-8601, 양 끝 포함: `>= createdFrom`, `<= createdTo`), `size`, `sort`, `cursor`. **커서 페이징**이다(2026-12-27, #442): 응답은 `data.items`와 `data.cursorInfo`이고 전체 건수와 페이지 번호는 없다. 다음·이전 페이지는 `cursorInfo.nextCursor`·`prevCursor`를 `cursor`로 보낸다. `page`는 받지 않는다([ADR-032](../adr/032-pagination-and-sorting.md), 공통 규칙은 [conventions.md](conventions.md)).
- **기간 필수**: `createdFrom`와 `createdTo`를 모두 보내야 하고 범위는 최대 30일이다(`createdTo` > `createdFrom` + 30일이면 400 `VALIDATION_ERROR`, 2026-12-15 #399에서 7일 → 30일). 면제: `skuId`, `lotId` 또는 `referenceId`를 지정한 경우. 읽는 행을 `created_at` 인덱스 범위로 제한하기 위한 규칙이다([ADR-032](../adr/032-pagination-and-sorting.md)).
- 정렬: 기본은 `createdAt` 내림차순(같으면 `transactionId` 내림차순). `sort` 가능 필드: `createdAt`만(2026-12-27). 다른 필드는 기간 안의 이력을 모두 읽어 느려서 뺐고, 대신 `skuId`·`sectionId`·`transactionType` 필터로 좁힌다.
- 응답 항목: `transactionId, inventoryLotId, warehouseId, sectionId, sectionCode, skuId, skuCode, lotId, lotNumber, transactionType, quantityDelta, beforeQuantity, afterQuantity, referenceType, referenceId, reason, createdBy, createdByName, createdAt`
- 에러: 400(일시 형식, from>to, referenceId만 지정, 읽을 수 없거나 다른 `sort`로 만든 `cursor`), 404(필터 대상 없음)
- 이력은 삭제·수정 불가. 보유 수량이 바뀐 경우(입고·출고·조정)만 기록하며 할당/해제는 기록하지 않음(2026-09-24 확정, 출고 감사 요구 시 재검토). 원천 문서 없으면 `referenceId`=null.

## GET /inventory/{inventoryId} — 재고 상세 (P1)

- `inventoryId` = `InventoryLot.inventory_lot_id` (= by-lot의 `inventoryLotId`). 보유 0 행도 조회 가능.
- 응답: `inventoryLotId, warehouseId, warehouseName, sectionId, sectionCode, sectionName, skuId, skuCode, skuName, unit, lotId, lotNumber, supplierId, supplierName, manufacturedDate, expiryDate, lotStatus, unitCost, onHandQuantity, allocatedQuantity, availableQuantity, qualityStatus, lastCountedAt, createdAt, updatedAt`
- 에러: 404(재고 없음), 403(비담당 창고)

## GET /inventory/{inventoryId}/transactions — 특정 재고 이력 (P2)

- Query: `transactionType`, `createdFrom`, `createdTo`(양 끝 포함). 페이징 없음(`page`·`size`·`sort`는 받지 않는다).
- 정렬은 고정(`createdAt` 내림차순, 같으면 `transactionId` 내림차순).
- 응답: `inventoryLotId`, `items[]`(`transactionId, transactionType, quantityDelta, beforeQuantity, afterQuantity, referenceType, referenceId, reason, createdBy, createdByName, createdAt`). 항상 `before + delta == after`. 이력이 없으면 빈 배열.
- 에러: 400(inventoryId 형식/일시 형식/from>to), 404(재고 없음), 403(비담당 창고)

## GET /lots — 로트 마스터 목록 (P2)

- Query: `skuId`, `supplierId`, `expiringBefore`(YYYY-MM-DD, 당일 포함), `keyword`(로트 번호), `size`, `sort`, `cursor`. **커서 페이징**이다(2026-12-16, #413): 응답은 `data.items`와 `data.cursorInfo`이고 전체 건수와 페이지 번호는 없다. 다음·이전 페이지는 `cursorInfo.nextCursor`·`prevCursor`를 `cursor`로 보낸다([ADR-032](../adr/032-pagination-and-sorting.md), 공통 규칙은 [conventions.md](conventions.md)).
- 정렬: 기본은 `expiryDate` 오름차순(유통기한 없는 로트는 뒤, 같으면 `lotId` 오름차순). `sort` 가능 필드: `expiryDate`, `lotNumber`, `status`, `createdAt`, `unitCost`. `expiryDate`는 유통기한 없는 로트를 먼 미래로 보고 정렬한다. SKU 코드·공급처명 정렬은 제공하지 않는다(창고 관리자 범위에서 1초가 넘어서, #398). SKU·공급처는 `skuId`·`supplierId` 필터로 좁힌다. 유통기한 정렬은 로트의 정렬용 유통기한 인덱스를 읽는다([ADR-037](../adr/037-inventory-lot-expiry-sort-date.md) 개정, #413). 로트 번호·상태·단가·등록일 정렬은 전체 정렬이라 0.1\~0.6초다.
- 응답 항목: `lotId, lotNumber, skuId, skuCode, skuName, supplierId, supplierName, manufacturedDate, expiryDate, status, unitCost` (수량 미포함)
- 범위: HQ_ADMIN 전체. WAREHOUSE_MANAGER는 담당 창고에 재고(InventoryLot) 또는 입고 완료 이력이 있는 로트만.
- 에러: 400(`size` 범위, 허용되지 않은 `sort` 포함, 읽을 수 없거나 다른 `sort`로 만든 `cursor`), 403(점주), 404(필터 대상 없음). 생성·수정 API 없음.

## GET /lots/{lotId} — 로트 상세 (P2)

- 응답: 로트 필드 + `inventory[]`(`inventoryLotId, warehouseId, warehouseName, sectionId, sectionCode, sectionName, onHandQuantity, allocatedQuantity, qualityStatus`), `inbounds[]`(`inboundId, inboundNo, warehouseId, receivedAt, receivedQuantity, acceptedQuantity, defectiveQuantity, receivedUnitPrice`), `createdAt, updatedAt`
- `inventory`는 구역별 InventoryLot, `inbounds`는 `InboundLine.lot_id`가 이 로트인 항목. 없으면 빈 배열.
- WAREHOUSE_MANAGER: 담당 창고의 재고·입고 완료 이력이 있는 로트만(없으면 403), 응답의 `inventory`/`inbounds`는 담당 창고 항목만. 입고 이력(`inbounds`)만 따로 조회하는 API는 없으므로 403 판정은 항상 로트 단위(목록과 같은 기준)로 먼저 하고, 응답에서는 담당 창고 항목만 남긴다.
- 에러: 404(로트 없음), 403

## PATCH /lots/{lotId}/status — 로트 상태 변경 (P2)

- Body: `status`(`AVAILABLE`/`QUARANTINED`/`DISPOSED`), `reason`(필수, 공백 불가, ≤500). `EXPIRED`와 알 수 없는 값은 400.
- 응답: `GET /lots` 목록 항목과 같은 필드(`lotId, lotNumber, skuId, skuCode, skuName, supplierId, supplierName, manufacturedDate, expiryDate, status, unitCost`). 변경 후 상태가 담긴다.
- 권한: HQ_ADMIN만. 로트는 여러 창고가 공유하는 마스터라 창고 관리자는 호출할 수 없다(403).
- 허용 전이

| 현재 → 목표 | 결과 |
|---|---|
| `AVAILABLE` → `QUARANTINED` | 격리. 이 로트의 할당 수량이 0일 때만 |
| `QUARANTINED` → `AVAILABLE` | 해제. 유통기한이 지나지 않았을 때만 |
| `AVAILABLE`·`QUARANTINED`·`EXPIRED` → `DISPOSED` | 폐기. 이 로트의 보유·할당 수량이 모두 0일 때만 |
| `DISPOSED` → 어떤 상태든, `EXPIRED` → `AVAILABLE`·`QUARANTINED`, 같은 상태로 | 409 `INVALID_LOT_STATUS_TRANSITION` |

- 에러: 400(`status` 누락·`EXPIRED`·알 수 없는 값, `reason` 누락·초과), 403, 404 `LOT_NOT_FOUND`, 409 `INVALID_LOT_STATUS_TRANSITION`, 409 `LOT_HAS_ALLOCATION`(격리 시 할당 수량 > 0), 409 `LOT_HAS_STOCK`(폐기 시 보유 또는 할당 수량 > 0)
- 수량 검사는 로트 행과 이 로트의 모든 재고 행(`inventory_lot_id` 오름차순)을 잠그고 같은 트랜잭션에서 한다. 품질 상태가 `DEFECTIVE`인 재고도 보유 수량에 포함되므로 폐기 전에 실사 조정으로 0으로 정리한다.
- 처리자와 사유는 상태 이력(`entity_type = LOT`)에 `from`→`to`로 남긴다. 이력 조회 API는 없다.
- 부수 효과: 비가용(`QUARANTINED`·`DISPOSED`·`EXPIRED`) 로트는 입고 반영·할당이 `LOT_NOT_AVAILABLE`로 거절되고 가용 수량이 0이다(기존 동작 그대로).
- 동시성: 입고 반영·할당은 로트 행을 재고 행보다 먼저 잠그고 상태를 읽는다(로트 → 재고 행, 상태 변경과 같은 순서). 그래서 격리·폐기와 겹쳐도 격리·폐기된 로트에 할당하거나 입고 수량을 쌓지 않는다. 이전에는 입고·할당이 로트를 잠그지 않아 MySQL에서 그런 경우가 생겼다([`performance/concurrency-locks.md`](../performance/concurrency-locks.md) 4-1-2, #379에서 수정).

