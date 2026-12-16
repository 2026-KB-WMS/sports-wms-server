package com.kb.wms.product.adapter.in.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.SortDirection;
import com.kb.wms.common.paging.SortSpec;
import com.kb.wms.common.response.ApiResponse;
import com.kb.wms.common.response.CursorResponse;
import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.product.adapter.in.web.dto.request.ProductSkuRegisterRequest;
import com.kb.wms.product.adapter.in.web.dto.request.ProductSkuStatusRequest;
import com.kb.wms.product.adapter.in.web.dto.request.ProductSkuUpdateRequest;
import com.kb.wms.product.adapter.in.web.dto.request.SkuOptionConnectRequest;
import com.kb.wms.product.adapter.in.web.dto.response.ProductSkuStatusResponse;
import com.kb.wms.product.adapter.in.web.dto.response.ProductSkuUpdateResponse;
import com.kb.wms.product.adapter.in.web.dto.response.ProductSkuCreateResponse;
import com.kb.wms.product.adapter.in.web.dto.response.ProductSkuDetailResponse;
import com.kb.wms.product.adapter.in.web.dto.response.ProductSkuListItemResponse;
import com.kb.wms.product.adapter.in.web.dto.response.SkuOptionsConnectResponse;
import com.kb.wms.product.application.port.in.BrandQueryUseCase;
import com.kb.wms.product.application.port.in.CategoryUseCase;
import com.kb.wms.product.application.port.in.ProductSkuUseCase;
import com.kb.wms.product.application.port.in.ProductUseCase;
import com.kb.wms.product.application.port.in.query.ProductSkuSearchCondition;
import com.kb.wms.product.application.port.in.result.SkuOptionSummary;
import com.kb.wms.product.domain.entity.Product;
import com.kb.wms.product.domain.entity.ProductSku;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * SKU 등록/조회/옵션 연결.
 * POST/GET /api/v1/products/skus, GET /api/v1/products/skus/{skuId}, POST /api/v1/products/skus/{skuId}/options
 */
@Tag(name = "SKU")
@RestController
@RequestMapping("/api/v1/products/skus")
@RequiredArgsConstructor
public class ProductSkuController {

    private final ProductSkuUseCase productSkuUseCase;
    private final ProductUseCase productUseCase;
    private final BrandQueryUseCase brandQueryUseCase;
    private final CategoryUseCase categoryUseCase;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProductSkuCreateResponse> registerSku(@Valid @RequestBody ProductSkuRegisterRequest request) {
        ProductSku sku = productSkuUseCase.registerSku(request.toCommand());
        return ApiResponse.created(
                ProductSkuCreateResponse.of(sku, productSkuUseCase.getSkuOptions(sku.getSkuId())));
    }

    /** 목록 정렬 규칙. 기본은 등록 일시 최신순. 매입가는 점주에게 숨기는 값이라 정렬 필드에서 제외한다. */
    /** 저장소 테스트가 정렬 필드마다 커서를 확인하려고 공개한다. */
    public static final SortSpec LIST_SORT = SortSpec.builder()
            .field("createdAt", "s.createdAt")
            .field("skuCode", "s.skuCode")
            .field("skuName", "s.name")
            .field("productName", "p.name")
            .field("currentSupplyPrice", "s.currentSupplyPrice")
            .field("isActive", "s.status")
            .defaultOrder("createdAt", SortDirection.DESC)
            .tieBreaker("s.skuId")
            .build();

    @GetMapping
    public ApiResponse<CursorResponse<ProductSkuListItemResponse>> getSkus(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) Long brandId,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean isActive,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String cursor) {
        CursorCondition cursorCondition = CursorCondition.of(size, sort, cursor, LIST_SORT);
        CursorResult<ProductSku> skus = productSkuUseCase.getSkus(
                new ProductSkuSearchCondition(productId, brandId, categoryId, keyword, isActive), cursorCondition, principal);
        // 옵션은 현재 페이지의 SKU만 한 번에 조회한다(SKU마다 조회하면 N+1).
        Map<Long, List<SkuOptionSummary>> options = productSkuUseCase.getSkuOptionsBySkuIds(
                skus.items().stream().map(ProductSku::getSkuId).toList());
        // 같은 상품의 SKU가 여러 개이므로 상품명은 현재 페이지의 상품만 한 번에 읽는다.
        Map<Long, String> productNames = productUseCase.getProductNames(
                skus.items().stream().map(ProductSku::getProductId).collect(java.util.stream.Collectors.toSet()));
        return ApiResponse.ok(CursorResponse.of(skus, sku -> ProductSkuListItemResponse.of(
                sku,
                productNames.get(sku.getProductId()),
                options.getOrDefault(sku.getSkuId(), List.of()),
                sku.isPurchaseInfoVisibleTo(principal.isStoreOwner()))));
    }

    @GetMapping("/{skuId}")
    public ApiResponse<ProductSkuDetailResponse> getSku(@AuthenticationPrincipal AuthenticatedUser principal,
                                                        @PathVariable Long skuId) {
        ProductSku sku = productSkuUseCase.getSku(skuId, principal);
        Product product = productUseCase.getProduct(sku.getProductId());
        ProductSkuDetailResponse response = ProductSkuDetailResponse.of(
                sku,
                product.getProductCode(),
                product.getName(),
                product.getBrandId(),
                brandQueryUseCase.getBrand(product.getBrandId()).getName(),
                product.getCategoryId(),
                categoryUseCase.getCategory(product.getCategoryId()).getName(),
                productSkuUseCase.getSkuOptions(sku.getSkuId()),
                sku.isPurchaseInfoVisibleTo(principal.isStoreOwner()));
        return ApiResponse.ok(response);
    }

    @PatchMapping("/{skuId}")
    public ApiResponse<ProductSkuUpdateResponse> updateSku(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable Long skuId,
            @Valid @RequestBody ProductSkuUpdateRequest request) {
        return ApiResponse.ok(ProductSkuUpdateResponse.from(
                productSkuUseCase.updateSku(request.toCommand(skuId), principal)));
    }

    @PatchMapping("/{skuId}/status")
    public ApiResponse<ProductSkuStatusResponse> changeSkuStatus(
            @PathVariable Long skuId,
            @Valid @RequestBody ProductSkuStatusRequest request) {
        return ApiResponse.ok(ProductSkuStatusResponse.from(
                productSkuUseCase.changeSkuStatus(skuId, request.isActive())));
    }

    @PostMapping("/{skuId}/options")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SkuOptionsConnectResponse> connectOptions(
            @PathVariable Long skuId,
            @Valid @RequestBody SkuOptionConnectRequest request) {
        productSkuUseCase.connectOptions(request.toCommand(skuId));
        SkuOptionsConnectResponse response =
                SkuOptionsConnectResponse.of(skuId, productSkuUseCase.getSkuOptions(skuId));
        return ApiResponse.created(response);
    }
}
