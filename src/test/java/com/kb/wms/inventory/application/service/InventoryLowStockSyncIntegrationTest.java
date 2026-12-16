package com.kb.wms.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.inventory.adapter.out.persistence.InventoryLowStockRecorder;
import com.kb.wms.inventory.adapter.out.persistence.InventorySkuSummaryRecorder;
import com.kb.wms.inventory.application.port.in.InventoryStockUseCase;
import com.kb.wms.inventory.application.port.in.command.StockReceiveCommand;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.application.port.in.ProductSkuUseCase;
import com.kb.wms.product.application.port.in.command.ProductSkuUpdateCommand;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseSectionJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseJpaRepository;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseSectionJpaRepository;
import com.kb.wms.warehouse.application.port.in.WarehouseUseCase;
import com.kb.wms.warehouse.application.port.in.command.WarehouseRegisterCommand;
import com.kb.wms.warehouse.domain.enums.WarehouseStatus;

/**
 * 재고 부족 테이블(ADR-040)이 재고 변경·안전 재고 변경·SKU 비활성화·창고 등록과 같은 트랜잭션에서 맞춰지는지 본다.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = "spring.flyway.enabled=false")
class InventoryLowStockSyncIntegrationTest {

    private static final AuthenticatedUser HQ = new AuthenticatedUser(1L, UserRole.HQ_ADMIN, List.of(), List.of());

    @Autowired private InventoryStockUseCase stockUseCase;
    @Autowired private ProductSkuUseCase productSkuUseCase;
    @Autowired private WarehouseUseCase warehouseUseCase;
    @Autowired private LotRepository lotRepository;
    @Autowired private ProductSkuJpaRepository productSkuJpaRepository;
    @Autowired private WarehouseJpaRepository warehouseJpaRepository;
    @Autowired private WarehouseSectionJpaRepository warehouseSectionJpaRepository;
    @Autowired private InventorySkuSummaryRecorder summaryRecorder;
    @Autowired private InventoryLowStockRecorder lowStockRecorder;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long skuId;
    private Long warehouseId;
    private Long sectionId;
    private Long lotId;

    @BeforeEach
    void setUp() {
        skuId = productSkuJpaRepository.save(ProductSkuJpaEntity.builder()
                .productId(1L).skuCode("SKU-LOW").name("셔틀콕").unit("EA")
                .currentPurchasePrice(BigDecimal.ZERO).currentSupplyPrice(BigDecimal.ZERO)
                .safetyStockQuantity(100L).status(ProductStatus.ACTIVE).build()).getSkuId();
        warehouseId = warehouseJpaRepository.save(WarehouseJpaEntity.builder()
                .warehouseCode("WH-LOW").name("서울").address("주소").totalCapacity(BigDecimal.valueOf(1000))
                .status(WarehouseStatus.ACTIVE).build()).getWarehouseId();
        sectionId = warehouseSectionJpaRepository.save(WarehouseSectionJpaEntity.builder()
                .warehouseId(warehouseId).sectionCode("R1").name("R1").sectionType("RACK")
                .capacity(BigDecimal.valueOf(1000)).currentCapacity(BigDecimal.ZERO)
                .status(WarehouseStatus.ACTIVE).build()).getSectionId();
        lotId = lotRepository.save(Lot.register(skuId, 3L, "LOT-LOW", null, LocalDate.of(2027, 1, 1),
                BigDecimal.ONE)).getLotId();
        // SKU·창고를 서비스 없이 넣었으므로 시작 상태는 직접 계산한다
        lowStockRecorder.refresh(null, null);
    }

    @Test
    @DisplayName("재고가 없으면 가용 0으로 들어 있고, 입고하면 가용·부족 수량이 바뀌며, 안전 재고 이상이면 빠진다")
    void stockChange() {
        assertThat(row(warehouseId)).containsEntry("AVAILABLE_QUANTITY", 0L).containsEntry("SHORTAGE_QUANTITY", 100L);

        stockUseCase.receive(List.of(new StockReceiveCommand(sectionId, lotId, "AVAILABLE", 30, 7L, 5L)));
        summaryRecorder.applyPending();
        assertThat(row(warehouseId)).containsEntry("AVAILABLE_QUANTITY", 30L).containsEntry("SHORTAGE_QUANTITY", 70L);

        stockUseCase.receive(List.of(new StockReceiveCommand(sectionId, lotId, "AVAILABLE", 70, 8L, 5L)));
        summaryRecorder.applyPending();
        assertThat(row(warehouseId)).isNull();
    }

    @Test
    @DisplayName("불량으로 들어온 재고는 가용에 들지 않아 부족 행이 그대로다")
    void defectiveStockKeepsShortage() {
        stockUseCase.receive(List.of(new StockReceiveCommand(sectionId, lotId, "DEFECTIVE", 500, 7L, 5L)));
        summaryRecorder.applyPending();

        assertThat(row(warehouseId)).containsEntry("SHORTAGE_QUANTITY", 100L);
    }

    @Test
    @DisplayName("안전 재고를 바꾸면 모든 창고의 부족 수량이 다시 계산되고, 0이면 빠진다")
    void safetyStockChange() {
        productSkuUseCase.updateSku(new ProductSkuUpdateCommand(skuId, null, null, null, null, null, 40L), HQ);
        assertThat(row(warehouseId)).containsEntry("SHORTAGE_QUANTITY", 40L);

        productSkuUseCase.updateSku(new ProductSkuUpdateCommand(skuId, null, null, null, null, null, 0L), HQ);
        assertThat(row(warehouseId)).isNull();
    }

    @Test
    @DisplayName("SKU를 비활성화하면 부족 행이 빠진다")
    void deactivateSku() {
        productSkuUseCase.changeSkuStatus(skuId, false);

        assertThat(row(warehouseId)).isNull();
    }

    @Test
    @DisplayName("창고를 등록하면 그 창고에 재고가 없으니 안전 재고만큼 부족 행이 생긴다")
    void registerWarehouse() {
        Long created = warehouseUseCase.registerWarehouse(new WarehouseRegisterCommand(
                "부족 테스트 창고", "서울 강남구 테헤란로 1", "02-123-4567", BigDecimal.TEN, null, null))
                .getWarehouseId();

        assertThat(row(created)).containsEntry("AVAILABLE_QUANTITY", 0L).containsEntry("SHORTAGE_QUANTITY", 100L);
    }

    private Map<String, Object> row(Long warehouse) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "select available_quantity, shortage_quantity from inventory_low_stock where warehouse_id = ? and sku_id = ?",
                warehouse, skuId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
