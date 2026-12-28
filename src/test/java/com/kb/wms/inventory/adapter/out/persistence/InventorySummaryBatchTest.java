package com.kb.wms.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.inventory.application.port.in.InventoryStockUseCase;
import com.kb.wms.inventory.application.port.in.command.StockQuantityCommand;
import com.kb.wms.inventory.application.port.in.command.StockReceiveCommand;
import com.kb.wms.inventory.application.port.in.result.StockLotView;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseSectionJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseJpaRepository;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseSectionJpaRepository;
import com.kb.wms.warehouse.domain.enums.WarehouseStatus;

/** 한 트랜잭션이 여러 SKU를 바꿔 합계·재고 부족을 묶어 반영할 때도 SKU마다 값이 맞는지 본다(ADR-036·040). */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "spring.flyway.enabled=false")
class InventorySummaryBatchTest {

    private static final int SKU_COUNT = InventorySkuSummaryRecorder.MIN_BATCH_SIZE + 3;
    private static final long SAFETY_STOCK = 100;
    private static final long USER = 5L;

    @Autowired private InventoryStockUseCase stockUseCase;
    @Autowired private InventorySkuSummaryRecorder summaryRecorder;
    @Autowired private LotRepository lotRepository;
    @Autowired private ProductSkuJpaRepository productSkuJpaRepository;
    @Autowired private WarehouseJpaRepository warehouseJpaRepository;
    @Autowired private WarehouseSectionJpaRepository warehouseSectionJpaRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final List<Long> skuIds = new ArrayList<>();
    private final List<Long> lotIds = new ArrayList<>();
    private Long sectionId;

    @BeforeEach
    void setUp() {
        Long warehouseId = warehouseJpaRepository.save(WarehouseJpaEntity.builder()
                .warehouseCode("WH-BATCH").name("묶음 반영").address("주소").totalCapacity(BigDecimal.valueOf(100000))
                .status(WarehouseStatus.ACTIVE).build()).getWarehouseId();
        sectionId = warehouseSectionJpaRepository.save(WarehouseSectionJpaEntity.builder()
                .warehouseId(warehouseId).sectionCode("BATCH").name("BATCH").sectionType("RACK")
                .capacity(BigDecimal.valueOf(100000)).currentCapacity(BigDecimal.ZERO)
                .status(WarehouseStatus.ACTIVE).build()).getSectionId();
        for (int i = 0; i < SKU_COUNT; i++) {
            Long skuId = productSkuJpaRepository.save(ProductSkuJpaEntity.builder()
                    .productId(1L).skuCode("SKU-BATCH-" + i).name("묶음 반영").unit("EA")
                    .currentPurchasePrice(BigDecimal.ZERO).currentSupplyPrice(BigDecimal.ZERO)
                    .safetyStockQuantity(SAFETY_STOCK).status(ProductStatus.ACTIVE).build()).getSkuId();
            skuIds.add(skuId);
            lotIds.add(lotRepository.save(Lot.register(skuId, 1L, "LOT-BATCH-" + i, null, null, BigDecimal.TEN))
                    .getLotId());
        }
    }

    @Test
    @DisplayName("합계 행이 모두 있으면 묶어서 반영해도 SKU마다 자기 차이만 더해지고 부족 행이 맞게 생기고 빠진다")
    void allRowsExist() {
        List<StockLotView> rows = receive(0, SKU_COUNT, 100);
        for (int i = 0; i < SKU_COUNT; i++) {
            assertSummary(i, 100 + i, 0);
        }

        // SKU마다 다른 수량을 할당한다. 가용이 안전 재고(100) 아래로 내려간 SKU만 부족 행이 생긴다.
        List<StockQuantityCommand> quantities = new ArrayList<>();
        for (int i = 0; i < SKU_COUNT; i++) {
            quantities.add(new StockQuantityCommand(rows.get(i).inventoryLotId(), 1 + i % 3 * 5));
        }
        stockUseCase.allocate(quantities);
        summaryRecorder.applyPending();
        for (int i = 0; i < SKU_COUNT; i++) {
            assertSummary(i, 100 + i, 1 + i % 3 * 5);
        }

        stockUseCase.release(quantities);
        summaryRecorder.applyPending();
        for (int i = 0; i < SKU_COUNT; i++) {
            assertSummary(i, 100 + i, 0);
        }
    }

    @Test
    @DisplayName("합계 행이 일부만 있어도 있는 행에는 더하고 없는 행은 만든다")
    void someRowsMissing() {
        receive(0, SKU_COUNT - 2, 10);
        receive(0, SKU_COUNT, 50);

        for (int i = 0; i < SKU_COUNT; i++) {
            assertSummary(i, i < SKU_COUNT - 2 ? 60 + 2 * i : 50 + i, 0);
        }
    }

    /** SKU i를 (base + i)개씩 입고한다. */
    private List<StockLotView> receive(int from, int to, long base) {
        List<StockReceiveCommand> commands = new ArrayList<>();
        for (int i = from; i < to; i++) {
            commands.add(new StockReceiveCommand(sectionId, lotIds.get(i), "AVAILABLE", base + i, 1L, USER));
        }
        List<StockLotView> received = stockUseCase.receive(commands);
        summaryRecorder.applyPending();
        return received;
    }

    private void assertSummary(int index, long total, long allocated) {
        Long skuId = skuIds.get(index);
        List<Long> expected = List.of(total, total - allocated, allocated);
        for (String table : List.of("inventory_sku_summary", "inventory_section_summary")) {
            List<Long> actual = jdbcTemplate.queryForObject(
                    "select total_quantity, available_quantity, allocated_quantity from " + table + " where sku_id = ?",
                    (rs, n) -> List.of(rs.getLong(1), rs.getLong(2), rs.getLong(3)), skuId);
            assertThat(actual).as("%s SKU %d", table, index).isEqualTo(expected);
        }
        long shortage = SAFETY_STOCK - (total - allocated);
        assertThat(jdbcTemplate.queryForList("select shortage_quantity from inventory_low_stock where sku_id = ?",
                Long.class, skuId)).as("부족 SKU %d", index).isEqualTo(shortage > 0 ? List.of(shortage) : List.of());
    }
}
