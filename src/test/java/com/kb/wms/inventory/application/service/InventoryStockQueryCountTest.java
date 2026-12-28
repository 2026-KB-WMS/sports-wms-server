package com.kb.wms.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.inventory.adapter.out.persistence.InventorySkuSummaryRecorder;
import com.kb.wms.inventory.application.port.in.InventoryStockUseCase;
import com.kb.wms.inventory.application.port.in.LotUseCase;
import com.kb.wms.inventory.application.port.in.command.LotStatusChangeCommand;
import com.kb.wms.inventory.application.port.in.command.StockQuantityCommand;
import com.kb.wms.inventory.application.port.in.command.StockShipCommand;
import com.kb.wms.inventory.application.port.out.InventoryLotRepository;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.InventoryLot;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.inventory.domain.enums.LotStatus;
import com.kb.wms.inventory.domain.enums.QualityStatus;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseSectionJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseJpaRepository;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseSectionJpaRepository;
import com.kb.wms.warehouse.domain.enums.WarehouseStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/** 재고 행이 늘어도 재고를 바꾸는 작업의 JPQL 조회 횟수가 늘지 않는지 본다(N+1 방지). */
@SpringBootTest
@Transactional
@TestPropertySource(properties = {"spring.flyway.enabled=false",
        "spring.jpa.properties.hibernate.generate_statistics=true"})
class InventoryStockQueryCountTest {

    private static final long USER = 5L;

    @Autowired private InventoryStockUseCase stockUseCase;
    @Autowired private LotUseCase lotUseCase;
    @Autowired private LotRepository lotRepository;
    @Autowired private InventoryLotRepository inventoryLotRepository;
    @Autowired private InventorySkuSummaryRecorder summaryRecorder;
    @Autowired private ProductSkuJpaRepository productSkuJpaRepository;
    @Autowired private WarehouseJpaRepository warehouseJpaRepository;
    @Autowired private WarehouseSectionJpaRepository warehouseSectionJpaRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private Long skuId;
    private Long warehouseId;
    private int sequence;

    @BeforeEach
    void setUp() {
        skuId = productSkuJpaRepository.save(ProductSkuJpaEntity.builder()
                .productId(1L).skuCode("SKU-QC").name("쿼리 수 테스트 상품").unit("EA")
                .currentPurchasePrice(BigDecimal.ZERO).currentSupplyPrice(BigDecimal.ZERO)
                .safetyStockQuantity(0L).status(ProductStatus.ACTIVE).build()).getSkuId();
        warehouseId = warehouseJpaRepository.save(WarehouseJpaEntity.builder()
                .warehouseCode("WH-QC").name("쿼리 수 테스트 창고").address("주소")
                .totalCapacity(BigDecimal.valueOf(100000)).status(WarehouseStatus.ACTIVE).build()).getWarehouseId();
    }

    @Test
    @DisplayName("같은 구역의 재고를 할당·해제·피킹할 때 조회 횟수는 재고 행 수와 무관하다")
    void stockChanges_queryCountDoesNotGrowWithRows() {
        List<Long> few = rowsInOneSection(2);
        List<Long> many = rowsInOneSection(20);

        assertSoftly(softly -> {
            softly.assertThat(queries(() -> stockUseCase.allocate(quantities(many, 2))))
                    .isEqualTo(queries(() -> stockUseCase.allocate(quantities(few, 2))));
            softly.assertThat(queries(() -> stockUseCase.release(quantities(many, 1))))
                    .isEqualTo(queries(() -> stockUseCase.release(quantities(few, 1))));
            softly.assertThat(queries(() -> stockUseCase.ship(ships(many))))
                    .isEqualTo(queries(() -> stockUseCase.ship(ships(few))));
        });
    }

    @Test
    @DisplayName("로트 상태를 바꿀 때 조회 횟수는 그 로트가 놓인 구역 수와 무관하다")
    void changeLotStatus_queryCountDoesNotGrowWithSections() {
        Long few = lotInSections(2);
        Long many = lotInSections(20);

        assertThat(queries(() -> lotUseCase.changeLotStatus(many, quarantine())))
                .isEqualTo(queries(() -> lotUseCase.changeLotStatus(few, quarantine())));
    }

    private long queries(Runnable work) {
        summaryRecorder.applyPending();
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        work.run();
        summaryRecorder.applyPending();
        entityManager.flush();
        return statistics.getQueryExecutionCount();
    }

    private static List<StockQuantityCommand> quantities(List<Long> ids, long quantity) {
        return ids.stream().map(id -> new StockQuantityCommand(id, quantity)).toList();
    }

    private static List<StockShipCommand> ships(List<Long> ids) {
        return ids.stream().map(id -> new StockShipCommand(id, 1L, 1L, 1L, USER)).toList();
    }

    private static LotStatusChangeCommand quarantine() {
        return new LotStatusChangeCommand(LotStatus.QUARANTINED, "쿼리 수 확인", USER);
    }

    private List<Long> rowsInOneSection(int count) {
        Long sectionId = section();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(stockRow(sectionId, lot()));
        }
        return ids;
    }

    private Long lotInSections(int count) {
        Long lotId = lot();
        for (int i = 0; i < count; i++) {
            stockRow(section(), lotId);
        }
        return lotId;
    }

    private Long stockRow(Long sectionId, Long lotId) {
        InventoryLot row = InventoryLot.open(sectionId, lotId, QualityStatus.AVAILABLE);
        row.increase(10);
        return inventoryLotRepository.save(row).getInventoryLotId();
    }

    private Long lot() {
        return lotRepository.save(Lot.register(skuId, 1L, "LOT-QC-" + sequence++, null, null, BigDecimal.TEN))
                .getLotId();
    }

    private Long section() {
        String code = "QC-" + sequence++;
        return warehouseSectionJpaRepository.save(WarehouseSectionJpaEntity.builder()
                .warehouseId(warehouseId).sectionCode(code).name(code).sectionType("RACK")
                .capacity(BigDecimal.valueOf(1000)).currentCapacity(BigDecimal.valueOf(500))
                .status(WarehouseStatus.ACTIVE).build()).getSectionId();
    }
}
