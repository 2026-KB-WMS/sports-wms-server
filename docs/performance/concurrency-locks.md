# 동시성 제어 현황 (락 목록)

어디에 어떤 락이 걸려 있는지와, 락이 아닌 방식(유니크 제약)으로 막는 곳을 정리한다. 기술 결정의 배경은 [ADR-006](../adr/006-inventory-pessimistic-lock.md), 검증 계획은 [`scenario/performance.md`](../scenario/performance.md) S4에 있다.

- 기준은 코드다(2026-11-15 `develop` 기준, 재고 잠금 순서와 합계 행은 2026-12-28에 갱신). 락을 추가·제거하면 이 문서를 같이 고친다.
- DB 격리 수준은 READ COMMITTED다. 없는 행을 잠글 때 생기는 갭 잠금 데드락을 피하려는 것이다([ADR-046](../adr/046-read-committed-isolation.md), #450). §4의 스냅샷 관련 기록은 REPEATABLE READ였을 때의 결과다.
- 업무 행은 JPA `@Lock(PESSIMISTIC_WRITE)`(`SELECT ... FOR UPDATE`)로 잠근다. 합계 행은 `UPDATE`·`INSERT`가 거는 행 락에 맡기고, 재고 합계를 반영할 때의 SKU 행만 공유 잠금(`FOR SHARE`)이다(§1-1). 낙관적 락(`@Version`)은 쓰지 않는다.
- 순서는 2026-11-15에 서비스 코드를 읽어 채웠다. 호출 체인 끝까지 따라가지 않은 곳은 "잠금 없이 조회" 정도로만 적었다.

## 1. 락으로 막는 곳

잠그는 대상은 `*JpaRepository`의 `@Lock` 메서드이고, 서비스가 `findByIdForUpdate`류 포트로 호출한다.

| 도메인 | 서비스 | 잠그는 대상 | 순서 |
|---|---|---|---|
| storeorder | `StoreOrderService` (상태 변경 8곳 + 라인 2곳) | 발주 헤더, 발주 라인 | 헤더 → 라인 |
| storeorder | `StoreOrderFulfillmentService` | 발주 헤더, 라인 (출고 도메인이 포트로 호출) | 헤더 → 라인 |
| outbound | `StockAllocationService` (할당·취소) | 발주 헤더, 발주 라인, 할당 | 헤더 → 라인 → 할당 |
| outbound | `OutboundService` (출고 생성) | 발주 헤더, 미연결 할당 | 헤더 → 할당 |
| outbound | `OutboundFulfillmentService` (피킹 완료·배송 완료 등) | 발주 헤더, 출고, 할당(ID 오름차순 일괄), 발주 라인, 재고 | 헤더 → 출고 → 할당 → 라인 → 재고 |
| outbound | `OutboundOrderLinkService` (발주 취소·부분 종결 시 연결 정리) | READY 출고, ALLOCATED 할당, 이어서 재고·발주 라인 | 헤더(호출한 발주 서비스가 이미 잠금) → 출고 → 할당 → 재고·라인(ID 오름차순) |
| inbound | `InboundCompleteService` (입고 완료) | 입고, 발주서, 공급사 주문, 발주 라인 | 입고 → 발주서 → 공급사 주문 → 라인 |
| inbound | `InboundService` (입고 등록) | 발주서, 공급사 주문 | 발주서 → 공급사 주문 (입고는 아직 없음) |
| inbound | `InboundService` (입고 취소), `InboundInspectService` (검수) | 입고 1건만 (발주서·로트는 잠금 없이 조회) | - |
| inbound | `PurchaseOrderService` (확정·취소 등 4곳) | 발주서, 라인 또는 공급사 주문 | 발주서 → 라인 / 발주서 → 공급사 주문 (입고는 존재 여부만 읽고 잠그지 않음) |
| inventory | `InventoryStockService` (입고 반영) | 구역(ID 오름차순 일괄) → 로트(ID 오름차순 일괄) → 재고 행(섹션+로트 단건) | **구역 → 로트 → 재고** (§4-1, §4-1-2) |
| inventory | `InventoryStockService` (예약·해제) | 예약: 로트(ID 오름차순 일괄) → 재고 여러 건(ID 오름차순 일괄). 해제: 예약과 같음(#398). 수용량을 바꾸지 않아 구역은 잠그지 않음(#378) | 로트 → 재고 (§4-1-2, [ADR-006](../adr/006-inventory-pessimistic-lock.md) 개정) |
| inventory | `InventoryStockService` (출고 `ship`) | 구역(ID 오름차순) → 로트(ID 오름차순 일괄) → 재고 여러 건(ID 오름차순 일괄) | 구역 → 로트 → 재고 (입고 반영과 같은 순서, 로트는 #398에서 추가) |
| inventory | `InventoryAdjustmentService` | 구역 → 로트 → 재고 1건 (수용량 증감) | 구역 → 로트 → 재고 (#357에서 변경, 로트는 #398에서 추가, §4-1) |
| inventory | `LotService` (상태 변경) | 로트 → 그 로트의 재고 행 전체(ID 오름차순) | 로트 → 재고 행 |
| warehouse | `WarehouseSectionService` (등록) | 창고만 (상위 구역은 잠금 없이 조회) | - |
| warehouse | `WarehouseSectionService` (수정·활성화) | 구역 → 창고 | 구역 → 창고 |
| warehouse | `WarehouseSectionService` (비활성화·삭제) | 구역만 | - |
| warehouse | `WarehouseService` (수정) | 창고만 | - |
| warehouse | `WarehouseService` (비활성화) | 소속 구역 전부(수용량 포트의 `lock`). 창고 행은 잠그지 않음 | - |
| warehouse | `WarehouseSectionCapacityService` | 구역 1건 (적치·반출 시 수용량 증감) | - |
| auth | `AuthService` (로그인), `UserService` (수정·비밀번호 변경) | 사용자 행 1건 | - |
| product | `ProductCodeIssuer` | 브랜드 행, 브랜드+카테고리 채번 행 (상품 코드 발급 직렬화) | 브랜드 → 채번 행 |
| common | `DocumentNoIssuer` (입고·발주·공급처 발주서·출고·지점 발주 번호) | 번호표 행 1건. 종류마다 행이 따로라 서로 기다리지 않는다([ADR-034](../adr/034-document-no-sequence.md)) | 각 흐름의 도메인 행 락 뒤, 저장 직전 |
| common | `LocationCodeIssuer` | 위치 코드 시퀀스 행 | - |

여러 행을 한 번에 잠글 때는 ID 오름차순으로 잠가 데드락을 피한다(구역·로트·재고·할당 일괄).

### 1-1. 재고 잠금 순서와 합계 행

재고 행을 바꾸는 모든 경로는 아래 순서를 지킨다. 경로마다 필요한 것만 잠근다([ADR-006](../adr/006-inventory-pessimistic-lock.md) 2026-12-15 개정).

**구역 → 로트 → 재고 행 → (커밋 직전) SKU → SKU×창고 합계 → 구역 합계 → 재고 부족**

| 대상 | 잠그는 곳 | 방식 |
|---|---|---|
| SKU 행 | `InventoryLowStockRecorder.lockSkus` | 공유 잠금(MySQL `FOR SHARE`, H2는 `FOR UPDATE`), ID 오름차순([ADR-040](../adr/040-inventory-low-stock-table.md)) |
| `inventory_sku_summary` | `InventorySkuSummaryRecorder` | 변경분을 모아 (sku_id, warehouse_id) 순으로 반영([ADR-036](../adr/036-inventory-sku-summary.md)) |
| `inventory_section_summary` | `InventorySkuSummaryRecorder` | (section_id, sku_id) 순으로 반영([ADR-041](../adr/041-inventory-section-summary.md)) |
| `inventory_low_stock` | `InventoryLowStockRecorder` | 가용 수량이 바뀐 (SKU, 창고)를 지우고 다시 넣음([ADR-040](../adr/040-inventory-low-stock-table.md)) |

- 로트를 먼저 잠그는 이유는 합계의 가용 수량을 셀 때 최신 로트 상태가 필요하기 때문이다.
- 안전 재고처럼 SKU를 고치는 상품 쪽 경로도 SKU → 재고 부족 순서라 재고 쪽과 순환하지 않는다.
- 월별 입고·출고 합계(`inbound_monthly_summary`, `outbound_monthly_summary`)는 입고 완료와 배송 완료 서비스의 마지막 쓰기다([ADR-042](../adr/042-monthly-flow-summary.md)). 입고 완료에서는 이 행 다음에 위의 커밋 직전 반영이 이어진다.

## 2. 락이 아닌 방식으로 막는 곳

| 대상 | 방식 | 검증 |
|---|---|---|
| 가입 (로그인 아이디·이메일 중복) | "중복 확인 후 저장"이라 동시 요청이 확인을 함께 통과할 수 있다. 최종 방어선은 DB 유니크 제약(`uk_users_login_id`, `uk_users_email`)이고 위반 오류를 409로 변환한다 | `SignupConcurrencyTest` |
| 최초 본사 관리자 생성 ([ADR-013](../adr/013-initial-hq-admin-from-environment.md)) | 유니크 제약 위반(`DataIntegrityViolationException`)을 `InitialHqAdminRunner`가 잡아 무시 | `InitialHqAdminConcurrencyTest` |

## 3. 동시성 테스트

| 테스트 | 대상 |
|---|---|
| `InventoryConcurrencyTest` | 재고 수량 변경 |
| `OutboundConcurrencyTest` | 할당·출고 |
| `InboundCompleteConcurrencyTest` | 입고 완료 |
| `StoreOrderConcurrencyTest` | 발주 상태 변경 |
| `SignupConcurrencyTest` | 가입 중복 (유니크 제약) |
| `InitialHqAdminConcurrencyTest` | 초기 관리자 (유니크 제약) |
| `InventoryLockOrderConcurrencyTest` | 출고 피킹 vs 재고 조정 락 순서, 동시 피킹 수량 유실 |
| `InboundRegisterStaleReadTest` | 입고 등록 vs 발주 취소 (낡은 읽기) |
| `AllocateLotStatusStaleReadTest` | 할당 vs 로트 격리 (낡은 읽기, §4-1-2) |
| `DocumentNoIssuerConcurrencyTest` | 업무 번호 발급 |

락은 있지만 위 목록에 전용 테스트가 없는 곳(창고·구역, 로트, 사용자 상태 변경, 코드 발급, 발주서 상태 변경)은 S4 대조 때 채운다.

## 4. 순환 락(데드락) 점검

순환 락은 최대한 피한다. 아래는 코드를 읽어 찾은 후보와 재현 결과다.

### 4-1. 재고 조정만 재고 행 → 구역 순서였음 (재현 후 #357에서 수정)

> #357 당시의 기록이다. 지금은 구역과 재고 행 사이에서 로트도 잠근다(#398, §1-1).

| 경로 | 순서 |
|---|---|
| 입고 반영(`InventoryStockService.receive`), 출고 피킹(`ship`) | 구역 → 재고 행 |
| 재고 조정(`InventoryAdjustmentService.adjust`) | 재고 행 → 구역 (수정 전) → 구역 → 재고 행 (#357 이후) |

`ship`은 입고와 같은 순서를 지키려고 재고 행의 구역을 먼저 읽어 구역부터 잠근다(코드 주석). 순서가 반대인 건 `adjust` 하나다. 재고 행을 잠근 뒤 수용량을 늘리거나 줄이려고 구역을 잠그기 때문이다. 같은 구역·같은 재고에 `adjust`와 `ship`(또는 입고 반영)이 동시에 오면 서로 상대가 쥔 행을 기다린다.

**재현 결과 (#353).** `InventoryLockOrderConcurrencyTest`에서 `ship`과 `adjust`를 100라운드 동시에 보냈더니 H2에서 100라운드 모두 `Deadlock detected`로 실패했다(`adjust` 95번, `ship` 5번이 희생자, `CannotAcquireLockException`). 수량 충돌로 거절될 일이 없게 만든 테스트라 실패는 전부 락 충돌이다.

- 재현은 H2에서만 했다. 운영 DB인 MySQL(InnoDB)에서 같은 데드락이 나는지는 확인하지 않았다.
- **수정 (#357).** `adjust`가 구역 ID를 먼저 읽어 구역을 잠그고 재고 행을 잠그도록 바꿨다. 같은 테스트가 100라운드 모두 통과한다.
- **함정.** 구역 ID를 얻으려고 재고 행을 `findById`로 통째로 읽으면 그 객체가 영속성 컨텍스트에 남아, 뒤이은 `FOR UPDATE`가 락만 잡고 **낡은 값을 돌려준다.** 처음 시도에서 이 때문에 조정이 서로 덮어써 `STALE_QUANTITY` 검사가 뚫렸다(150과 80이 둘 다 성공). 그래서 구역 ID만 읽는 `findSectionIdById`를 따로 만들었다.
- **`ship`도 같은 함정이었다 (#360).** `ship`이 구역 ID를 얻으려고 재고 행을 `findById`로 읽은 뒤 `lockAll`로 잠갔다. 같은 재고에 피킹 20건을 동시에 보내면 오류 없이 전부 성공하지만 보유·할당 수량이 80이 아니라 99로 남았다(19건 유실). `findSectionIdById`로 바꾸자 80으로 맞는다(`InventoryLockOrderConcurrencyTest.concurrentShip_doesNotLoseUpdates`).
- **`registerInbound`도 같은 함정이었다 (#363).** 공급처 발주서를 `findById`로 읽은 뒤 발주 행 락을 기다리는 사이 발주가 취소돼도, 락을 얻은 뒤 `findByIdForUpdate`가 낡은 객체(진행 중)를 돌려줘 취소된 발주서에 입고가 만들어졌다. 발주 락을 쥔 채 공급처 발주서를 취소하는 동안 입고 등록을 대기시키는 테스트(`InboundRegisterStaleReadTest`)에서 입고가 1건 생기는 것을 확인했다. 발주 ID만 읽는 `findPurchaseOrderIdById`로 바꾸자 등록이 거절된다.

### 4-1-2. 로트 상태를 락 없이 읽음 (#379에서 재현 후 수정)

| 경로 | 순서 |
|---|---|
| 로트 상태 변경(`LotService.changeLotStatus`) | 로트 → 그 로트의 재고 행 |
| 할당(`InventoryStockService.allocate`) | 재고 행 → 로트 상태를 **락 없이** 확인 (수정 전) → 로트 → 재고 행 (수정 후) |
| 입고 반영(`receive`) | 구역 → 로트 상태를 **락 없이** 확인 → 재고 행 (수정 전) → 구역 → 로트 → 재고 행 (수정 후) |

할당·입고는 로트 상태가 `AVAILABLE`인지 락 없이 확인한다. 격리·폐기는 로트를 잠근 뒤 재고 행을 잠가 할당·보유가 0인지 보고 상태를 바꾼다. 둘이 겹치면 격리·폐기가 먼저 커밋해도 할당·입고가 바뀌기 전 상태를 읽을 수 있다.

**재현 결과 (#379).** 순서를 고정한 테스트 두 개로 확인했다. 테스트가 로트 상태 변경과 같은 순서로 락(로트 → 재고 행, 또는 구역)을 먼저 쥐어 할당(또는 입고 완료)을 그 앞에서 멈추게 하고, 같은 트랜잭션에서 로트를 격리(또는 폐기)해 커밋한다.

| 테스트 | H2 (수정 전·후) | MySQL 8.4 수정 전 | MySQL 8.4 수정 후 |
|---|---|---|---|
| `AllocateLotStatusStaleReadTest` (격리 vs 할당) | 통과: `LOT_NOT_AVAILABLE` | **실패**: 할당 성공, 격리된 로트에 할당 10 | 통과: `LOT_NOT_AVAILABLE` |
| `InboundCompleteConcurrencyTest.complete_whileLotDisposed_isRejected` (폐기 vs 첫 입고) | 통과: `LOT_NOT_AVAILABLE` | **실패**: 입고 완료 성공, 폐기된 로트에 보유 10 | 통과: `LOT_NOT_AVAILABLE` |

- **원인은 MySQL의 일관된 읽기(스냅샷)다.** 할당은 FEFO 후보, 입고 완료는 입고·발주 정보를 락을 기다리기 전에 일반 조회로 읽어 스냅샷이 이미 만들어진다. 락을 얻은 뒤의 로트 조회(`findById`)도 그 스냅샷을 보므로 격리·폐기 전 상태(`AVAILABLE`)를 돌려준다. H2는 READ COMMITTED처럼 동작해 최신 상태를 읽고 거절한다.
- MySQL 실행 방법: 실험용 DB(`wms_lot379`)를 만들고 `SPRING_DATASOURCE_URL`·`USERNAME`·`PASSWORD` 환경 변수로 테스트 데이터소스를 바꿔 같은 JUnit 테스트를 돌렸다(2026-12-11, `docker-compose`의 `wms-db`).
- **수정 (#379).** 할당·입고 반영이 로트 행을 재고 행보다 **먼저** `FOR UPDATE`로 잠그고 읽는다(로트 상태 변경과 같은 로트 → 재고 행 순서). 잠금 읽기는 스냅샷이 아니라 최신 커밋 값을 읽으므로 격리·폐기 뒤 상태를 본다. 할당은 로트 ID만 읽는 쿼리(`findLotIdsByIds`)로 로트를 찾아, 재고 행이 영속성 컨텍스트에 남지 않게 했다(§4-1의 함정). 두 경로 모두 트랜잭션 앞부분에서 로트 엔티티를 읽지 않는 것도 확인했다.
- 수정 후 MySQL에서 기존 동시성 테스트(`OutboundConcurrencyTest`, `InventoryConcurrencyTest`, `InventoryLockOrderConcurrencyTest`, `InboundCompleteConcurrencyTest`)도 모두 통과했다. 같은 로트의 할당·입고끼리는 로트 행에서 직렬화된다(이전에도 같은 재고 행·구역에서 직렬화되던 요청들이다).

### 4-2. 문제 없다고 본 것

- **발주 단위 직렬화.** 출고·할당·취소는 모두 발주 헤더를 가장 먼저 잠근다. 헤더 안에서 라인과 할당의 순서가 서비스마다 다르지만(할당 서비스는 라인 → 할당, 피킹 완료는 할당 → 라인) 헤더가 이미 직렬화하므로 같은 발주 안에서는 순환하지 않는다.
- **입고.** 모든 경로가 발주서를 먼저 잠근다(입고 완료는 입고 → 발주서). 발주서 취소는 입고를 잠그지 않고 존재만 읽는다.
- **구역 ↔ 창고.** 수정·활성화는 구역 → 창고, 등록·창고 수정은 창고만, 창고 비활성화는 구역만 잠가서 반대 순서 쌍이 없다.
- **여러 행을 한 번에 잠글 때.** 재고, 할당, 구역, 공급사 주문은 ID 오름차순이다.
- **할당·해제는 구역을 잠그지 않음 (#378).** `allocate`·`release`는 재고 행을 쥔 채 다른 락을 기다리지 않아 구역 → 재고 경로와 순환하지 않는다. 구역 잠금을 넣지 않기로 확정했다([ADR-006](../adr/006-inventory-pessimistic-lock.md) 개정). 할당은 #379부터(§4-1-2), 해제는 #398부터 재고 행 앞에서 로트를 잠근다. 커밋 직전의 합계 행은 모든 경로에서 재고 행 뒤라 순환하지 않는다(§1-1).

### 4-3. 아직 안 본 것

- 발주 헤더를 잠근 채 재고로 내려가는 출고 경로와, 다른 발주가 같은 재고를 잠그는 경로 사이의 교차. 출고 피킹은 구역 → 로트 → 재고 순서라 4-1의 `adjust`를 제외하면 반대 순서 쌍은 찾지 못했다.
- 창고 비활성화는 구역을 잠근 뒤 여러 도메인을 조회만 하는데, 조회 쪽이 락을 거는지는 확인하지 않았다.

### 4-4. 후속 검증 후보

재고·발주 수량과 직결되는데 전용 테스트가 아직 없는 곳이다.

- 출고 피킹 완료·배송 완료 경합 (`OutboundFulfillmentService`): 같은 출고의 배송 시작·완료 중복 호출은 MySQL에서 확인했다(S4 4-12). 서로 다른 출고의 피킹 완료 동시 호출도 통과했다(4-7).
- 발주 취소·부분 종결 때 출고·할당 정리 (`OutboundOrderLinkService`): 본사 취소 vs 피킹 시작은 MySQL에서 확인했다(4-11). 부분 종결 경로는 S4 4-14(출고 생성과 동시), 4-15(발주 취소와 동시)로 MySQL에서 확인했다(#372).
- 사용자 상태 변경 vs 로그인, 창고·구역 수정, 위치 코드 발급: 드물게 쓰이고 틀려도 수량이 어긋나지 않아 우선순위가 낮다. 상품 코드 발급은 H2 테스트 스키마가 `category`(`TINYINT`)와 `option_value`(`value` 예약어) 테이블을 만들지 못해 상품 등록 통합 테스트를 쓸 수 없다.

위 JUnit 테스트와 4-1의 수정은 H2에서 확인했고, 2026-11-16에 같은 경합을 MySQL(InnoDB)에서도 실행했다. 수정 전 재현과 수정 후 통과는 같은 결과였고, H2에서는 안 보이던 데드락 하나(서로 다른 발주의 동시 할당, 외래 키 S 잠금 → X 잠금 업그레이드)를 새로 찾았다. 자세한 내용은 [`s4-mysql-results.md`](s4-mysql-results.md)에 있다. 그 데드락은 #367에서 고쳤다.

업무 번호 채번도 같은 실행에서 드러났다. 번호를 "당일 개수 + 1"로 만들어, 서로 다른 발주의 입고처럼 일부러 병렬인 요청이 같은 번호를 읽고 한쪽이 `DUPLICATE_*_NO`(409)로 실패했다. 5종 번호를 번호표 행 잠금으로 바꿨다(#370, [ADR-034](../adr/034-document-no-sequence.md), S4 4-13).
