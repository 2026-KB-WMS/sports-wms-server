package com.kb.wms.product.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import com.kb.wms.common.paging.PageCondition;
import com.kb.wms.common.paging.SortSpec;
import com.kb.wms.product.domain.entity.ProductSku;
import com.kb.wms.common.paging.TestPages;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.UserRole;
import com.kb.wms.product.application.port.in.ProductSkuUseCase;
import com.kb.wms.product.application.port.in.ProductUseCase;
import com.kb.wms.product.application.port.in.query.ProductSearchCondition;
import com.kb.wms.product.application.port.in.query.ProductSkuSearchCondition;

/**
 * 상품·SKU 목록이 컨트롤러에 정의된 정렬 화이트리스트의 모든 필드·방향으로 실제 쿼리와 건수 쿼리까지 오류 없이 도는지 확인한다.
 * 2페이지를 요청해 건수 쿼리를 반드시 실행하게 한다.
 */
@SpringBootTest
@Transactional
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:product_list_sort;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
class ProductListSortIntegrationTest {

    private static final AuthenticatedUser HQ = new AuthenticatedUser(1L, UserRole.HQ_ADMIN, List.of(), List.of());

    @Autowired private ProductUseCase productUseCase;
    @Autowired private ProductSkuUseCase productSkuUseCase;

    @Test
    @DisplayName("상품 목록은 허용된 모든 정렬 필드로 조회된다")
    void products_allSortFields() {
        forEachSort(ProductController.LIST_SORT, page -> productUseCase.getProducts(
                new ProductSearchCondition(null, null, null, null), page, HQ));
    }

    @Test
    @DisplayName("SKU 목록은 허용된 모든 정렬 필드로 커서 조회된다")
    void skus_allSortFields() {
        TestPages.assertCursorWalk(ProductSkuController.LIST_SORT, 0, cursor -> productSkuUseCase.getSkus(
                new ProductSkuSearchCondition(null, null, null, null, null), cursor, HQ), ProductSku::getSkuId);
    }

    private static void forEachSort(SortSpec spec, Consumer<PageCondition> query) {
        List<String> failures = new ArrayList<>();
        for (String field : spec.fieldNames()) {
            for (String direction : List.of("asc", "desc")) {
                run(failures, field + "," + direction,
                        () -> query.accept(PageCondition.of(2, 1, field + "," + direction, spec)));
            }
        }
        run(failures, "(기본 정렬)", () -> query.accept(PageCondition.of(2, 1, null, spec)));
        assertThat(failures).as("쿼리가 실패한 정렬").isEmpty();
    }

    private static void run(List<String> failures, String label, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            String message = String.valueOf(e.getMessage());
            failures.add(label + " -> " + message.substring(0, Math.min(message.length(), 300)));
        }
    }
}
