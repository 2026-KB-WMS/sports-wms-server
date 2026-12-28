# ADR (기술 결정 기록)

주요 기술 선택과 설계 결정, 대안 검토 및 선택 근거를 기록한다. 이 디렉터리가 기준(source of truth)이며, 2026-10-02에 Notion "ADR / 기술 결정 기록"에서 이전했다.

## 작성 규칙
- 파일명: `NNN-kebab-case-제목.md` (번호는 이어서 부여, 번호 재사용 금지)
- 구성: 상태 / 컨텍스트 / 결정 / 근거 / 검토했던 대안 / 영향
- 상태 값: `Accepted`, `Superseded`(다른 ADR로 대체), `Deprecated`. 결정을 뒤집을 때는 기존 ADR을 지우지 않고 새 ADR을 쓰거나 개정 이력을 남긴다 (예: ADR-005 개정).
- 코드를 바꾸는 결정을 내렸다면 같은 PR에 ADR을 포함한다.

## 목록

| 번호 | 제목 | 상태 | 날짜 |
|---|---|---|---|
| [001](001-inventory-query-api-split.md) | 재고 조회 API를 SKU 집계·로트 상세·Lot 마스터로 분리 | Accepted | 2026-09-21 |
| [002](002-purchase-order-confirm-by-hq.md) | PurchaseOrder 확정(CONFIRMED) 권한을 본사 관리자로 지정 | Accepted | 2026-09-21 |
| [003](003-master-data-owned-by-hq.md) | 마스터 데이터 관리 주체를 본사 관리자로 일원화 | Accepted | 2026-09-21 |
| [004](004-lot-find-or-create-on-inspect.md) | Lot은 별도 생성 API 없이 입고 검수 트랜잭션 내 find-or-create로 생성 | Accepted | 2026-09-21 |
| [005](005-entity-reference-by-id.md) | 엔티티 참조는 도메인 구분 없이 전부 ID 참조 (Long xxxId) | Accepted (개정) | 2026-09-22 |
| [006](006-inventory-pessimistic-lock.md) | 재고 수량 갱신에 비관적 락(PESSIMISTIC_WRITE) 사용 | Accepted (2026-12-15 개정: 재고 행을 바꾸는 모든 경로는 로트를 먼저 잠근다) | 2026-09-24 |
| [007](007-inventory-query-jpql-cross-domain-join.md) | 재고 조회 API는 도메인 간 테이블을 JPQL로 직접 조인 | Accepted | 2026-09-24 |
| [008](008-inventory-two-tier-exceptions.md) | 재고 도메인은 가드 예외와 사용자 응답 오류(ErrorCode)를 2단으로 분리 | Accepted | 2026-09-24 |
| [009](009-sku-option-value-embedded-id.md) | sku_option_value 복합키는 @Embeddable/@EmbeddedId로 구현 | Accepted | 2026-09-24 |
| [010](010-store-order-progress-stage-derived.md) | 지점 발주 진행 단계(progressStage)는 저장하지 않고 파생 값으로 계산 | Accepted | 2026-10-04 |
| [011](011-jwt-access-token-only.md) | 액세스 토큰만 발급하는 JWT 인증 (HS256, jjwt) | Accepted | 2026-10-06 |
| [012](012-authorization-check-placement.md) | 인가 검사 위치 — 역할은 보안 설정, 소속·작성자는 서비스 | Accepted | 2026-10-08 |
| [013](013-initial-hq-admin-from-environment.md) | 최초 본사 관리자는 시작 시 환경변수로 생성 | Accepted | 2026-10-08 |
| [014](014-reactivation-and-sku-deactivation-guard.md) | 재활성화 API는 상위 확인 후 허용하고, SKU 비활성화에도 사용 중 가드를 둔다 | Accepted | 2026-10-10 |
| [015](015-status-history-own-package.md) | 상태 이력은 `common`이 아닌 독립 도메인 패키지(`statushistory`)로 둔다 | Accepted | 2026-10-10 |
| [016](016-reload-user-per-request.md) | 토큰은 사용자 ID만 담고, 역할·상태·소속은 요청마다 DB에서 읽는다 | Accepted | 2026-10-10 |
| [017](017-sku-price-required-and-update.md) | SKU 단가를 필수로 하고, SKU 수정 API와 단가 변경 이력을 둔다 | Accepted | 2026-10-10 |
| [018](018-warehouse-capacity-required-and-hierarchy.md) | 창고·구역 수용량을 필수로 하고, 상하위 수용량 관계를 검증한다 | Accepted | 2026-10-10 |
| [019](019-allocation-partial-and-sku-select.md) | 재고 할당은 부분 할당을 허용하고, 할당과 출고 생성에서 SKU를 고를 수 있게 한다 | Accepted | 2026-10-12 |
| [020](020-geo-coordinates-optional-pair.md) | 주소를 입력받는 엔티티에 위도·경도를 선택 필드 쌍으로 저장한다 | Accepted | 2026-10-12 |
| [021](021-location-code-auto-issue.md) | 창고·지점 코드는 주소의 시·도로 서버가 자동 발급하고, 시·도가 바뀌면 재발급한다 | Accepted | 2026-10-12 |
| [022](022-approve-with-affiliation.md) | 가입 승인은 소속 지정과 함께 하고, 승인 전 배정은 허용하지 않는다 | Accepted | 2026-10-13 |
| [023](023-brand-code.md) | 브랜드 코드는 영문 3자 직접 입력이며, 기존 브랜드는 코드 없이 두고 한 번만 지정할 수 있다 | Accepted | 2026-10-13 |
| [024](024-sku-unit-allowlist.md) | SKU 수량 단위는 서버 허용 목록(EA, BOX, SET)으로 제한한다 | Accepted | 2026-10-13 |
| [025](025-category-option-groups-spec-and-sku-options.md) | 카테고리별 옵션 그룹 지정으로 상품 스펙(SPEC)과 SKU 옵션을 구분하고 SKU를 검증·자동 명명한다 | Accepted | 2026-10-13 |
| [026](026-auto-product-sku-code.md) | 상품 코드와 SKU 코드는 서버가 자동 발급하고, 입력을 받지 않는다 | Accepted | 2026-10-13 |
| [027](027-cross-domain-own-types-with-adapter-translation.md) | 도메인 경계는 자기 타입을 두고 어댑터에서 변환한다 (출고 → 지점 발주부터 적용) | Accepted | 2026-10-14 |
| [028](028-status-history-entity-type-per-domain.md) | 상태 이력의 엔티티 종류는 소유 도메인이 정의하고, 이력 모듈은 문자열로 받는다 | Accepted | 2026-10-14 |
| [029](029-purchase-order-line-supplier.md) | 창고 발주의 공급처는 발주 라인 단위로 배정하고, SKU-공급처는 다대다로 매핑한다 | Accepted | 2026-10-15 |
| [030](030-supplier-order-split.md) | 창고 발주 요청과 공급처 발주서를 분리한다 | Accepted | 2026-10-15 |
| [031](031-flyway-baseline-squash.md) | Flyway 마이그레이션을 단일 baseline으로 통합하고, 이후 변경은 V2부터 쌓는다 | Accepted | 2026-10-15 |
| [032](032-pagination-and-sorting.md) | 목록 API 페이지네이션·정렬 규칙 — 필요한 목록에만 적용하고, 정렬 필드는 API별 화이트리스트로 제한한다 | Accepted (2026-12-14 개정: 시간 기록 목록 기간 필수, 2026-12-15: 재고 부족·구역별 재고 창고 필수, 재고 이력 상한 30일, 2026-12-16: 커서 페이징, 2026-12-27: 재고 이력 커서 페이징) | 2026-10-16 |
| [033](033-dashboard-readonly-aggregation.md) | 대시보드는 엔티티 없는 읽기 전용 도메인으로 두고, 집계는 조회 전용 쿼리 조인으로 처리한다 | Accepted | 2026-10-24 |
| [034](034-document-no-sequence.md) | 업무 번호는 종류별 번호표 행을 잠그고 올려 발급한다 | Accepted | 2026-12-06 |
| [035](035-lock-conflict-error-code.md) | 잠금 실패 응답은 409를 유지하고 errorCode만 LOCK_CONFLICT로 분리한다 | Accepted | 2026-12-06 |
| [036](036-inventory-sku-summary.md) | 전체 재고 목록은 SKU×창고 합계 테이블을 같은 트랜잭션에서 갱신해 읽는다 | Accepted | 2026-12-15 |
| [037](037-inventory-lot-expiry-sort-date.md) | 로트별 재고의 유통기한 정렬은 재고 행에 복사한 정렬용 값으로 한다 | Accepted | 2026-12-15 |
| [038](038-lot-warehouse-membership.md) | 창고 관리자의 로트 목록 범위는 창고×로트 소속 테이블로 확인한다 | Accepted | 2026-12-15 |
| [039](039-stock-allocation-warehouse.md) | 배정은 배정할 때의 창고를 직접 저장한다 | Accepted | 2026-12-16 |
| [040](040-inventory-low-stock-table.md) | 재고 부족 목록은 부족한 (창고, SKU)만 담은 테이블을 같은 트랜잭션에서 다시 계산해 읽는다 | Accepted | 2026-12-16 |
| [041](041-inventory-section-summary.md) | 구역별 재고 목록은 같은 트랜잭션에서 맞추는 구역×SKU 합계 테이블을 읽는다 | Accepted | 2026-12-17 |
| [042](042-monthly-flow-summary.md) | 월별 입고·출고 완료 합계는 완료 트랜잭션에서 더한 월×창고 합계 테이블을 읽는다 | Accepted | 2026-12-17 |
| [043](043-inventory-sku-summary-lot-status.md) | SKU×창고 재고 합계에 로트 상태별 보유 수량을 함께 맞춘다 | Accepted | 2026-12-17 |
| [044](044-outbound-line-sku.md) | 출고 항목은 배정된 발주 항목의 SKU를 직접 저장한다 | Accepted | 2026-12-27 |
| [045](045-hq-dashboard-cache.md) | 본사 대시보드 결과를 앱 메모리에 30초 캐시한다 | Accepted | 2026-12-27 |
| [046](046-read-committed-isolation.md) | DB 격리 수준은 READ COMMITTED로 한다 | Accepted | 2026-12-28 |
