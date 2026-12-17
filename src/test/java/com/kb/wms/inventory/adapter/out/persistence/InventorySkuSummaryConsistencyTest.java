package com.kb.wms.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.inventory.application.port.in.InventoryAdjustmentUseCase;
import com.kb.wms.inventory.application.port.in.InventoryStockUseCase;
import com.kb.wms.inventory.application.port.in.LotUseCase;
import com.kb.wms.inventory.application.port.in.command.InventoryAdjustCommand;
import com.kb.wms.inventory.application.port.in.command.LotStatusChangeCommand;
import com.kb.wms.inventory.application.port.in.command.StockQuantityCommand;
import com.kb.wms.inventory.application.port.in.command.StockReceiveCommand;
import com.kb.wms.inventory.application.port.in.command.StockShipCommand;
import com.kb.wms.inventory.application.port.in.result.StockLotView;
import com.kb.wms.inventory.application.port.out.LotRepository;
import com.kb.wms.inventory.domain.entity.Lot;
import com.kb.wms.inventory.domain.enums.LotStatus;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.entity.WarehouseSectionJpaEntity;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseJpaRepository;
import com.kb.wms.warehouse.adapter.out.persistence.repository.WarehouseSectionJpaRepository;
import com.kb.wms.warehouse.domain.enums.WarehouseStatus;

/**
 * SKU×창고 합계(ADR-036)와 구역×SKU 합계(ADR-041)가 재고 행을 직접 합산한 값과 항상 같은지 검증한다.
 * 합계는 커밋 직전에 반영되므로 테스트 메서드에 트랜잭션을 걸지 않고, 만든 행은 {@code @AfterEach}에서 지운다.
 */
@SpringBootTest
@TestPropertySource(properties = "spring.flyway.enabled=false")
class InventorySkuSummaryConsistencyTest {

    private static final AuthenticatedUser HQ = new AuthenticatedUser(1L, UserRole.HQ_ADMIN, List.of(), List.of());
    private static final long USER = 5L;

    @Autowired private InventoryStockUseCase stockUseCase;
    @Autowired private InventoryAdjustmentUseCase adjustmentUseCase;
    @Autowired private LotUseCase lotUseCase;
    @Autowired private LotRepository lotRepository;
    @Autowired private ProductSkuJpaRepository productSkuJpaRepository;
    @Autowired private WarehouseJpaRepository warehouseJpaRepository;
    @Autowired private WarehouseSectionJpaRepository warehouseSectionJpaRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long skuId;
    private Long warehouse1;
    private Long warehouse2;
    private Long sectionR1;
    private Long sectionD1;
    private Long sectionR2;
    private Long lotA;
    private Long lotB;

    @BeforeEach
    void setUp() {
        skuId = productSkuJpaRepository.save(ProductSkuJpaEntity.builder()
                .productId(1L).skuCode("SKU-SUM").name("합계 테스트 상품").unit("EA")
                .currentPurchasePrice(BigDecimal.ZERO).currentSupplyPrice(BigDecimal.ZERO)
                .safetyStockQuantity(0L).status(ProductStatus.ACTIVE).build()).getSkuId();
        warehouse1 = warehouse("WH-SUM-1");
        warehouse2 = warehouse("WH-SUM-2");
        sectionR1 = section(warehouse1, "SUM-R1");
        sectionD1 = section(warehouse1, "SUM-D1");
        sectionR2 = section(warehouse2, "SUM-R2");
        lotA = lotRepository.save(Lot.register(skuId, 1L, "LOT-SUM-A", null, null, BigDecimal.TEN)).getLotId();
        lotB = lotRepository.save(Lot.register(skuId, 1L, "LOT-SUM-B", null, null, BigDecimal.TEN)).getLotId();
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("delete from inventory_transaction where inventory_lot_id in "
                + "(select inventory_lot_id from inventory_lot where lot_id in (?, ?))", lotA, lotB);
        jdbcTemplate.update("delete from inventory_lot where lot_id in (?, ?)", lotA, lotB);
        jdbcTemplate.update("delete from inventory_sku_summary where sku_id = ?", skuId);
        jdbcTemplate.update("delete from inventory_section_summary where sku_id = ?", skuId);
        jdbcTemplate.update("delete from lot_warehouse where lot_id in (?, ?)", lotA, lotB);
        jdbcTemplate.update("delete from status_history where entity_type = 'LOT' and entity_id in (?, ?)", lotA, lotB);
        jdbcTemplate.update("delete from lot where lot_id in (?, ?)", lotA, lotB);
        jdbcTemplate.update("delete from warehouse_section where section_id in (?, ?, ?)", sectionR1, sectionD1, sectionR2);
        jdbcTemplate.update("delete from warehouse where warehouse_id in (?, ?)", warehouse1, warehouse2);
        productSkuJpaRepository.deleteById(skuId);
    }

    @Test
    @DisplayName("입고·할당·해제·피킹·조정·로트 격리와 해제를 거쳐도 SKU×창고·구역 합계는 재고 행을 합산한 값과 같다")
    void summaryMatchesInventoryRows() {
        List<StockLotView> received = stockUseCase.receive(List.of(
                new StockReceiveCommand(sectionR1, lotA, "AVAILABLE", 100, 1L, USER),
                new StockReceiveCommand(sectionD1, lotA, "DEFECTIVE", 5, 1L, USER),
                new StockReceiveCommand(sectionR2, lotB, "AVAILABLE", 30, 1L, USER)));
        Long r1LotA = idOf(received, sectionR1);
        Long r2LotB = idOf(received, sectionR2);
        assertMatchesRows();

        stockUseCase.allocate(List.of(new StockQuantityCommand(r1LotA, 40)));
        assertMatchesRows();
        stockUseCase.release(List.of(new StockQuantityCommand(r1LotA, 10)));
        assertMatchesRows();
        // 할당 30 중 20만 피킹: 보유 80, 할당 0
        stockUseCase.ship(List.of(new StockShipCommand(r1LotA, 30, 20, 1L, USER)));
        assertMatchesRows();
        adjustmentUseCase.adjust(new InventoryAdjustCommand(r2LotB, 30L, 50L, "실사", USER), HQ);
        assertMatchesRows();

        // 격리된 로트의 재고는 가용에서 빠지고, 격리 중 조정해도 가용은 늘지 않는다
        lotUseCase.changeLotStatus(lotB, new LotStatusChangeCommand(LotStatus.QUARANTINED, "검사", USER));
        assertMatchesRows();
        adjustmentUseCase.adjust(new InventoryAdjustCommand(r2LotB, 50L, 60L, "실사", USER), HQ);
        assertMatchesRows();
        assertThat(summary().get(warehouse2)).containsExactly(60L, 0L, 0L, 0L);

        lotUseCase.changeLotStatus(lotB, new LotStatusChangeCommand(LotStatus.AVAILABLE, "검사 통과", USER));
        assertMatchesRows();
        // 창고1: 보유 80 + 불량 5, 가용 80 / 창고2: 보유 60, 가용 60
        assertThat(summary()).containsExactlyEntriesOf(new TreeMap<>(Map.of(
                warehouse1, List.of(85L, 80L, 0L, 5L),
                warehouse2, List.of(60L, 60L, 0L, 0L))));

        // 로트 상태별 분류는 상태를 따라 옮겨 간다: 격리하면 품질 불량 재고까지 로트 전체가 격리로 옮긴다
        // (재고가 남은 로트는 폐기할 수 없어 폐기 전이는 여기서 거치지 않는다)
        lotUseCase.changeLotStatus(lotA, new LotStatusChangeCommand(LotStatus.QUARANTINED, "검사", USER));
        assertMatchesRows();
        // 창고1: 정상 0, 격리 85(가용 80 + 불량 5), 폐기 0, 만료 0 / 창고2: 정상 60
        assertThat(lotStatusSummary()).containsExactlyEntriesOf(new TreeMap<>(Map.of(
                warehouse1, List.of(0L, 85L, 0L, 0L),
                warehouse2, List.of(60L, 0L, 0L, 0L))));
    }

    private void assertMatchesRows() {
        Map<Long, List<Long>> fromRows = new TreeMap<>();
        jdbcTemplate.query("""
                select ws.warehouse_id,
                       sum(il.on_hand_quantity),
                       sum(case when il.quality_status = 'AVAILABLE' and l.status = 'AVAILABLE'
                                then il.on_hand_quantity - il.allocated_quantity else 0 end),
                       sum(il.allocated_quantity),
                       sum(case when il.quality_status = 'DEFECTIVE' then il.on_hand_quantity else 0 end)
                from inventory_lot il
                join lot l on l.lot_id = il.lot_id
                join warehouse_section ws on ws.section_id = il.section_id
                where l.sku_id = ?
                group by ws.warehouse_id""",
                rs -> {
                    fromRows.put(rs.getLong(1), List.of(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }, skuId);
        assertThat(summary()).isEqualTo(fromRows);

        Map<Long, List<Long>> sectionFromRows = new TreeMap<>();
        jdbcTemplate.query("""
                select il.section_id,
                       sum(il.on_hand_quantity),
                       sum(case when il.quality_status = 'AVAILABLE' and l.status = 'AVAILABLE'
                                then il.on_hand_quantity - il.allocated_quantity else 0 end),
                       sum(il.allocated_quantity),
                       sum(case when il.quality_status = 'DEFECTIVE' then il.on_hand_quantity else 0 end)
                from inventory_lot il
                join lot l on l.lot_id = il.lot_id
                where l.sku_id = ?
                group by il.section_id""",
                rs -> {
                    sectionFromRows.put(rs.getLong(1),
                            List.of(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }, skuId);
        Map<Long, List<Long>> sectionSummary = new TreeMap<>();
        jdbcTemplate.query("""
                select section_id, total_quantity, available_quantity, allocated_quantity, defective_quantity
                from inventory_section_summary where sku_id = ?""",
                rs -> {
                    sectionSummary.put(rs.getLong(1),
                            List.of(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }, skuId);
        assertThat(sectionSummary).isEqualTo(sectionFromRows);

        Map<Long, List<Long>> lotStatusFromRows = new TreeMap<>();
        jdbcTemplate.query("""
                select ws.warehouse_id,
                       sum(case when l.status = 'AVAILABLE' and il.quality_status = 'AVAILABLE'
                                then il.on_hand_quantity else 0 end),
                       sum(case when l.status = 'QUARANTINED' then il.on_hand_quantity else 0 end),
                       sum(case when l.status = 'DISPOSED' then il.on_hand_quantity else 0 end),
                       sum(case when l.status = 'EXPIRED' then il.on_hand_quantity else 0 end)
                from inventory_lot il
                join lot l on l.lot_id = il.lot_id
                join warehouse_section ws on ws.section_id = il.section_id
                where l.sku_id = ?
                group by ws.warehouse_id""",
                rs -> {
                    lotStatusFromRows.put(rs.getLong(1),
                            List.of(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }, skuId);
        assertThat(lotStatusSummary()).isEqualTo(lotStatusFromRows);
    }

    /** 창고별 [정상, 격리, 폐기, 만료] (ADR-043) */
    private Map<Long, List<Long>> lotStatusSummary() {
        Map<Long, List<Long>> result = new TreeMap<>();
        jdbcTemplate.query("""
                select warehouse_id, sound_quantity, quarantined_quantity, disposed_quantity, expired_quantity
                from inventory_sku_summary where sku_id = ?""",
                rs -> {
                    result.put(rs.getLong(1), List.of(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }, skuId);
        return result;
    }

    /** 창고별 [총, 가용, 할당, 불량] */
    private Map<Long, List<Long>> summary() {
        Map<Long, List<Long>> result = new TreeMap<>();
        jdbcTemplate.query("""
                select warehouse_id, total_quantity, available_quantity, allocated_quantity, defective_quantity
                from inventory_sku_summary where sku_id = ?""",
                rs -> {
                    result.put(rs.getLong(1), List.of(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
                }, skuId);
        return result;
    }

    private static Long idOf(List<StockLotView> views, Long sectionId) {
        return views.stream().filter(v -> v.sectionId().equals(sectionId)).findFirst().orElseThrow()
                .inventoryLotId();
    }

    private Long warehouse(String code) {
        return warehouseJpaRepository.save(WarehouseJpaEntity.builder()
                .warehouseCode(code).name(code).address("주소").totalCapacity(BigDecimal.valueOf(10000))
                .status(WarehouseStatus.ACTIVE).build()).getWarehouseId();
    }

    private Long section(Long warehouseId, String code) {
        return warehouseSectionJpaRepository.save(WarehouseSectionJpaEntity.builder()
                .warehouseId(warehouseId).sectionCode(code).name(code).sectionType("RACK")
                .capacity(BigDecimal.valueOf(1000)).currentCapacity(BigDecimal.ZERO)
                .status(WarehouseStatus.ACTIVE).build()).getSectionId();
    }
}
