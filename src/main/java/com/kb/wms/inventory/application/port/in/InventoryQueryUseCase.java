package com.kb.wms.inventory.application.port.in;

import java.util.List;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.PageCondition;
import com.kb.wms.common.paging.PageResult;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.inventory.application.port.in.query.InventoryLotSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventorySectionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.InventoryTransactionSearchCondition;
import com.kb.wms.inventory.application.port.in.query.LowStockSearchCondition;
import com.kb.wms.inventory.application.port.in.result.InventoryDetail;
import com.kb.wms.inventory.application.port.in.result.InventoryLotView;
import com.kb.wms.inventory.application.port.in.result.InventorySectionSummary;
import com.kb.wms.inventory.application.port.in.result.InventorySkuSummary;
import com.kb.wms.inventory.application.port.in.result.InventoryTransactionView;
import com.kb.wms.inventory.application.port.in.result.LowStockItem;

/**
 * 재고·재고 이력 조회 유스케이스. 사용자 요청용 조회는 actor의 담당 창고(본사는 전체)로 제한되며, 범위 밖이면 403 FORBIDDEN이다.
 * GET /api/v1/inventory, /inventory/by-section, /inventory/by-lot, /inventory/{inventoryId}, /inventory/low-stock,
 * /inventory/transactions, /inventory/{inventoryId}/transactions
 */
public interface InventoryQueryUseCase {

    /** 커서 페이징(ADR-032 개정, #417). 전체 건수를 세지 않는다. */
    CursorResult<InventorySkuSummary> getInventories(InventorySearchCondition condition, CursorCondition cursor,
                                                     AuthenticatedUser actor);

    /** 커서 페이징(ADR-032 개정, #419). 전체 건수를 세지 않는다. */
    CursorResult<InventorySectionSummary> getInventoriesBySection(InventorySectionSearchCondition condition,
                                                                  CursorCondition cursor,
                                                         AuthenticatedUser actor);

    /** 커서 페이징(ADR-032 개정, #407). 전체 건수를 세지 않는다. */
    CursorResult<InventoryLotView> searchInventoriesByLot(InventoryLotSearchCondition condition, CursorCondition cursor,
                                                          AuthenticatedUser actor);

    /** 페이지 없이 전체(로트 상세의 재고 행 등). */
    List<InventoryLotView> getInventoriesByLot(InventoryLotSearchCondition condition, AuthenticatedUser actor);

    InventoryDetail getInventory(Long inventoryLotId, AuthenticatedUser actor);

    CursorResult<LowStockItem> getLowStock(LowStockSearchCondition condition, CursorCondition cursor,
                                           AuthenticatedUser actor);

    PageResult<InventoryTransactionView> getTransactions(InventoryTransactionSearchCondition condition, PageCondition page,
                                                         AuthenticatedUser actor);

    /**
     * 특정 재고 행의 이력. 재고가 없으면 404 INVENTORY_NOT_FOUND.
     */
    List<InventoryTransactionView> getTransactionsOf(Long inventoryLotId,
                                                     InventoryTransactionSearchCondition condition,
                                                     AuthenticatedUser actor);

    /**
     * 출고 할당(POST /allocations)용 후보 재고 행. 창고·SKU의 가용 재고를 FEFO 순서로 반환한다.
     * 조회 결과는 잠금 전 스냅샷이므로 실제 할당은 {@link InventoryStockUseCase#allocate}에서 다시 검증된다.
     */
    List<InventoryLotView> getAllocatableStocks(Long warehouseId, Long skuId);

    /**
     * 구역에 보유·할당 수량이 0보다 큰 재고 행이 있는지. 구역 비활성화 가드(SECTION_HAS_INVENTORY)에 쓴다.
     */
    boolean hasStockInSection(Long sectionId);

    /**
     * 창고의 구역 중 보유·할당 수량이 0보다 큰 재고 행이 있는지. 창고 비활성화 가드(WAREHOUSE_IN_USE)에 쓴다.
     */
    boolean hasStockInWarehouse(Long warehouseId);
}
