package com.kb.wms.product.adapter.in.web;

import static org.mockito.Mockito.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static com.kb.wms.common.security.TestAuth.hqAdmin;
import static com.kb.wms.common.security.TestAuth.signInAsHqAdmin;
import static com.kb.wms.common.security.TestAuth.storeOwner;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;

import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.TestPages;
import com.kb.wms.common.exception.BusinessException;
import com.kb.wms.product.application.port.in.BrandQueryUseCase;
import com.kb.wms.product.application.port.in.CategoryUseCase;
import com.kb.wms.product.application.port.in.ProductSkuUseCase;
import com.kb.wms.product.application.port.in.ProductUseCase;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.product.application.port.in.command.ProductSkuRegisterCommand;
import com.kb.wms.product.application.port.in.command.ProductSkuUpdateCommand;
import com.kb.wms.product.application.port.in.command.SkuOptionConnectCommand;
import com.kb.wms.product.application.port.in.query.ProductSkuSearchCondition;
import com.kb.wms.product.application.port.in.result.SkuOptionSummary;
import com.kb.wms.product.domain.entity.Brand;
import com.kb.wms.product.domain.entity.Category;
import com.kb.wms.product.domain.entity.Product;
import com.kb.wms.product.domain.entity.ProductSku;
import com.kb.wms.product.exception.ProductErrorCode;

@WebMvcTest(ProductSkuController.class)
@AutoConfigureMockMvc(addFilters = false)
class ProductSkuControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void signIn() {
        signInAsHqAdmin();
    }
    private final ObjectMapper objectMapper = new ObjectMapper();

    @MockitoBean
    private ProductSkuUseCase productSkuUseCase;
    @MockitoBean
    private ProductUseCase productUseCase;
    @MockitoBean
    private BrandQueryUseCase brandQueryUseCase;
    @MockitoBean
    private CategoryUseCase categoryUseCase;

    private record SkuRequest(Long productId, String barcode, BigDecimal weight,
                               BigDecimal currentPurchasePrice, BigDecimal currentSupplyPrice, String unit,
                               Long safetyStockQuantity) {
    }

    private record ConnectRequest(List<Long> optionValueIds) {
    }

    private ProductSku mockSku() {
        return ProductSku.register(1L, "SKU-0001", "8800000000001", "라켓 A - 빨강",
                BigDecimal.TEN, BigDecimal.valueOf(10000), BigDecimal.valueOf(15000), "EA", 10L);
    }

    @Test
    @DisplayName("SKU 등록에 성공하면 201과 등록된 SKU를 반환한다")
    void registerSku_success() throws Exception {
        when(productSkuUseCase.registerSku(any(ProductSkuRegisterCommand.class))).thenReturn(mockSku());

        mockMvc.perform(post("/api/v1/products/skus")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SkuRequest(
                                1L, "8800000000001", BigDecimal.TEN,
                                BigDecimal.valueOf(10000), BigDecimal.valueOf(15000), "EA", 10L))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.skuCode").value("SKU-0001"))
                .andExpect(jsonPath("$.data.optionValues").isEmpty());
    }

    @Test
    @DisplayName("요청에 skuCode·skuName을 보내도 무시하고 서버가 만든 값으로 등록한다")
    void registerSku_ignoresCodeAndName() throws Exception {
        when(productSkuUseCase.registerSku(any(ProductSkuRegisterCommand.class))).thenReturn(mockSku());

        mockMvc.perform(post("/api/v1/products/skus")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":1,\"skuCode\":\"MANUAL\",\"skuName\":\"직접\","
                                + "\"currentPurchasePrice\":10000,\"currentSupplyPrice\":15000}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.skuCode").value("SKU-0001"));
    }

    @Test
    @DisplayName("매입 단가나 공급 단가가 없으면 SKU 등록은 400 VALIDATION_ERROR다")
    void registerSku_priceRequired() throws Exception {
        for (SkuRequest request : List.of(
                new SkuRequest(1L, null, null, null, BigDecimal.valueOf(15000), null, null),
                new SkuRequest(1L, null, null, BigDecimal.valueOf(10000), null, null, null))) {
            mockMvc.perform(post("/api/v1/products/skus")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("단가가 0이어도 SKU를 등록할 수 있다")
    void registerSku_zeroPriceAllowed() throws Exception {
        when(productSkuUseCase.registerSku(any(ProductSkuRegisterCommand.class))).thenReturn(mockSku());

        mockMvc.perform(post("/api/v1/products/skus")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SkuRequest(
                                1L, null, null, BigDecimal.ZERO, BigDecimal.ZERO, null, null))))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("SKU 수정에 성공하면 200과 수정된 SKU를 반환하고 처리 사용자를 함께 넘긴다")
    void updateSku_success() throws Exception {
        when(productSkuUseCase.updateSku(any(ProductSkuUpdateCommand.class), any(AuthenticatedUser.class)))
                .thenReturn(mockSku());

        mockMvc.perform(patch("/api/v1/products/skus/1")
                        .with(hqAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPurchasePrice\": 12000, \"currentSupplyPrice\": 18000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skuCode").value("SKU-0001"))
                .andExpect(jsonPath("$.data.currentPurchasePrice").value(10000));
    }

    @Test
    @DisplayName("SKU 수정에서 skuCode·productId·unit·isActive를 보내면 400 VALIDATION_ERROR다")
    void updateSku_immutableFieldsRejected() throws Exception {
        for (String body : List.of("{\"skuCode\": \"NEW\"}", "{\"productId\": 2}", "{\"unit\": \"BOX\"}",
                "{\"isActive\": false}")) {
            mockMvc.perform(patch("/api/v1/products/skus/1")
                            .with(hqAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("SKU 수정에서 단가가 음수이면 400 VALIDATION_ERROR다")
    void updateSku_negativePrice() throws Exception {
        mockMvc.perform(patch("/api/v1/products/skus/1")
                        .with(hqAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentSupplyPrice\": -1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("없는 SKU를 수정하면 404 SKU_NOT_FOUND다")
    void updateSku_notFound() throws Exception {
        when(productSkuUseCase.updateSku(any(ProductSkuUpdateCommand.class), any(AuthenticatedUser.class)))
                .thenThrow(new BusinessException(ProductErrorCode.SKU_NOT_FOUND));

        mockMvc.perform(patch("/api/v1/products/skus/999")
                        .with(hqAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"skuName\": \"새 이름\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SKU_NOT_FOUND"));
    }

    @Test
    @DisplayName("비활성 상품에 SKU를 등록하면 409 PRODUCT_INACTIVE를 반환한다")
    void registerSku_productInactive() throws Exception {
        when(productSkuUseCase.registerSku(any(ProductSkuRegisterCommand.class)))
                .thenThrow(new BusinessException(ProductErrorCode.PRODUCT_INACTIVE));

        mockMvc.perform(post("/api/v1/products/skus")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SkuRequest(
                                1L, null, null,
                                BigDecimal.valueOf(10000), BigDecimal.valueOf(15000), null, null))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("PRODUCT_INACTIVE"));
    }

    @Test
    @DisplayName("SKU 목록을 조회하면 200과 상품명·옵션이 포함된 목록을 반환한다")
    void getSkus_success() throws Exception {
        ProductSku sku = mockSku();
        when(productSkuUseCase.getSkus(eq(new ProductSkuSearchCondition(1L, 2L, 3L, "SKU", true)), any(), any()))
                .thenReturn(TestPages.cursorResultOf(List.of(sku)));
        when(productUseCase.getProductNames(any())).thenReturn(java.util.Map.of(sku.getProductId(), "라켓 A"));
        when(productSkuUseCase.getSkuOptions(sku.getSkuId())).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/products/skus")
                        .param("productId", "1").param("brandId", "2").param("categoryId", "3")
                        .param("keyword", "SKU").param("isActive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].skuCode").value("SKU-0001"))
                .andExpect(jsonPath("$.data.items[0].productName").value("라켓 A"));
        // 목록에서 SKU마다 상품을 조회하면 N+1이므로 일괄 조회만 쓴다.
        verify(productUseCase, org.mockito.Mockito.never()).getProduct(any());
    }

    @Test
    @DisplayName("SKU를 단건 조회하면 200과 상품·브랜드·카테고리 정보를 포함해 반환한다")
    void getSku_success() throws Exception {
        ProductSku sku = mockSku();
        Product product = Product.register(1L, 2L, "P-0001", "라켓 A", null);
        when(productSkuUseCase.getSku(eq(1L), any())).thenReturn(sku);
        when(productUseCase.getProduct(sku.getProductId())).thenReturn(product);
        when(brandQueryUseCase.getBrand(1L)).thenReturn(Brand.register("브랜드 A", null));
        when(categoryUseCase.getCategory(2L)).thenReturn(Category.register(null, "CAT-002", "라켓", 1, 0));
        when(productSkuUseCase.getSkuOptions(sku.getSkuId())).thenReturn(
                List.of(new SkuOptionSummary(1L, "색상", 10L, "빨강")));

        mockMvc.perform(get("/api/v1/products/skus/{skuId}", 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skuCode").value("SKU-0001"))
                .andExpect(jsonPath("$.data.brandName").value("브랜드 A"))
                .andExpect(jsonPath("$.data.categoryName").value("라켓"))
                .andExpect(jsonPath("$.data.optionValues[0].value").value("빨강"));
    }

    @Test
    @DisplayName("점주에게는 SKU 목록·단건 응답에서 매입가와 안전재고가 빠지고, 본사에는 그대로 내려간다")
    void sku_purchaseDataHiddenFromStoreOwner() throws Exception {
        ProductSku sku = mockSku();
        Product product = Product.register(1L, 2L, "P-0001", "라켓 A", null);
        when(productSkuUseCase.getSkus(any(ProductSkuSearchCondition.class), any(), any())).thenReturn(TestPages.cursorResultOf(List.of(sku)));
        when(productSkuUseCase.getSku(eq(1L), any())).thenReturn(sku);
        when(productUseCase.getProduct(sku.getProductId())).thenReturn(product);
        when(brandQueryUseCase.getBrand(1L)).thenReturn(Brand.register("브랜드 A", null));
        when(categoryUseCase.getCategory(2L)).thenReturn(Category.register(null, "CAT-002", "라켓", 1, 0));
        when(productSkuUseCase.getSkuOptions(sku.getSkuId())).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/products/skus").with(storeOwner(9L, 1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].currentSupplyPrice").value(15000))
                .andExpect(jsonPath("$.data.items[0].currentPurchasePrice").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].safetyStockQuantity").doesNotExist());
        mockMvc.perform(get("/api/v1/products/skus/{skuId}", 1L).with(storeOwner(9L, 1L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentSupplyPrice").value(15000))
                .andExpect(jsonPath("$.data.currentPurchasePrice").doesNotExist())
                .andExpect(jsonPath("$.data.safetyStockQuantity").doesNotExist());

        mockMvc.perform(get("/api/v1/products/skus").with(hqAdmin()))
                .andExpect(jsonPath("$.data.items[0].currentPurchasePrice").value(10000))
                .andExpect(jsonPath("$.data.items[0].safetyStockQuantity").value(10));
        mockMvc.perform(get("/api/v1/products/skus/{skuId}", 1L).with(hqAdmin()))
                .andExpect(jsonPath("$.data.currentPurchasePrice").value(10000))
                .andExpect(jsonPath("$.data.safetyStockQuantity").value(10));
    }

    @Test
    @DisplayName("존재하지 않는 SKU를 조회하면 404 SKU_NOT_FOUND를 반환한다")
    void getSku_notFound() throws Exception {
        when(productSkuUseCase.getSku(eq(999L), any())).thenThrow(new BusinessException(ProductErrorCode.SKU_NOT_FOUND));

        mockMvc.perform(get("/api/v1/products/skus/{skuId}", 999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SKU_NOT_FOUND"));
    }

    @Test
    @DisplayName("옵션 연결에 성공하면 201과 연결된 옵션 목록을 반환한다")
    void connectOptions_success() throws Exception {
        when(productSkuUseCase.getSkuOptions(1L)).thenReturn(List.of(new SkuOptionSummary(1L, "색상", 10L, "빨강")));

        mockMvc.perform(post("/api/v1/products/skus/{skuId}/options", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ConnectRequest(List.of(10L)))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.skuId").value(1))
                .andExpect(jsonPath("$.data.optionValues[0].value").value("빨강"));
    }

    @Test
    @DisplayName("같은 옵션 그룹의 값을 중복 연결하면 409 OPTION_GROUP_CONFLICT를 반환한다")
    void connectOptions_optionGroupConflict() throws Exception {
        doThrow(new BusinessException(ProductErrorCode.OPTION_GROUP_CONFLICT))
                .when(productSkuUseCase).connectOptions(any(SkuOptionConnectCommand.class));

        mockMvc.perform(post("/api/v1/products/skus/{skuId}/options", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ConnectRequest(List.of(10L, 11L)))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("OPTION_GROUP_CONFLICT"));
    }

    @Test
    @DisplayName("연결할 옵션 값이 비어있으면 400 VALIDATION_ERROR를 반환한다")
    void connectOptions_validationError() throws Exception {
        mockMvc.perform(post("/api/v1/products/skus/{skuId}/options", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ConnectRequest(List.of()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("SKU 목록은 size·sort·cursor를 커서 조건으로 넘기고 cursorInfo를 담아 반환한다")
    void skus_paging() throws Exception {
        CursorCondition base = CursorCondition.of(5, "skuName,asc", null, ProductSkuController.LIST_SORT);
        String cursor = CursorResult.of(List.of("x"), List.of(List.<Object>of("SKU 이름", 9L)), true, base).nextCursor();
        when(productSkuUseCase.getSkus(any(ProductSkuSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 5, "skuName,asc", "next-c", "prev-c"));

        mockMvc.perform(get("/api/v1/products/skus").param("size", "5").param("sort", "skuName,asc").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo").doesNotExist())
                .andExpect(jsonPath("$.data.cursorInfo.size").value(5))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("skuName,asc"))
                .andExpect(jsonPath("$.data.cursorInfo.nextCursor").value("next-c"))
                .andExpect(jsonPath("$.data.cursorInfo.prevCursor").value("prev-c"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(productSkuUseCase).getSkus(any(ProductSkuSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().size()).isEqualTo(5);
        assertThat(captor.getValue().orders()).extracting(SortOrder::property).containsExactly("s.name", "s.skuId");
        assertThat(captor.getValue().orders()).extracting(SortOrder::direction).containsOnly(SortDirection.ASC);
        assertThat(captor.getValue().after()).containsExactly("SKU 이름", 9L);
    }

    @Test
    @DisplayName("SKU 목록은 size·sort·cursor를 생략하면 첫 페이지, 20건, 기본 정렬(createdAt,desc)이다")
    void skus_defaultPaging() throws Exception {
        when(productSkuUseCase.getSkus(any(ProductSkuSearchCondition.class), any(), any()))
                .thenReturn(new CursorResult<>(List.of(), 20, "createdAt,desc", null, null));

        mockMvc.perform(get("/api/v1/products/skus"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cursorInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.cursorInfo.sort").value("createdAt,desc"));

        ArgumentCaptor<CursorCondition> captor = ArgumentCaptor.forClass(CursorCondition.class);
        verify(productSkuUseCase).getSkus(any(ProductSkuSearchCondition.class), captor.capture(), any());
        assertThat(captor.getValue().first()).isTrue();
        assertThat(captor.getValue().size()).isEqualTo(20);
        assertThat(captor.getValue().sortLabel()).isEqualTo("createdAt,desc");
    }

    @Test
    @DisplayName("SKU 목록의 허용되지 않은 sort 필드, 범위를 벗어난 size, 잘못된 cursor는 400을 반환한다")
    void skus_invalidPaging() throws Exception {
        mockMvc.perform(get("/api/v1/products/skus").param("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/products/skus").param("sort", "skuName,up"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/products/skus").param("size", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/products/skus").param("cursor", "not-a-cursor"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(productSkuUseCase);
    }
}
