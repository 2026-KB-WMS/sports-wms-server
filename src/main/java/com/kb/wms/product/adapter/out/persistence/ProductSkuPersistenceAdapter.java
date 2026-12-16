package com.kb.wms.product.adapter.out.persistence;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.kb.wms.common.paging.CursorCondition;
import com.kb.wms.common.paging.CursorResult;
import com.kb.wms.common.paging.SortOrder;
import com.kb.wms.common.persistence.KeysetPager;
import com.kb.wms.product.application.port.out.ProductSkuRepository;
import com.kb.wms.product.adapter.out.persistence.entity.ProductSkuJpaEntity;
import com.kb.wms.product.adapter.out.persistence.repository.ProductSkuJpaRepository;
import com.kb.wms.product.domain.entity.ProductSku;
import com.kb.wms.product.domain.enums.ProductStatus;
import com.kb.wms.product.application.port.in.query.ProductSkuSearchCondition;
import com.kb.wms.common.persistence.SearchKeyword;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class ProductSkuPersistenceAdapter implements ProductSkuRepository {

    private final ProductSkuJpaRepository productSkuJpaRepository;
    private final EntityManager entityManager;

    @Override
    public ProductSku save(ProductSku productSku) {
        ProductSkuJpaEntity saved = productSkuJpaRepository.save(ProductSkuJpaEntity.fromDomain(productSku));
        return saved.toDomain();
    }

    @Override
    public Optional<ProductSku> findById(Long skuId) {
        return productSkuJpaRepository.findById(skuId).map(ProductSkuJpaEntity::toDomain);
    }

    @Override
    public List<ProductSku> findAll(Long productId) {
        return productSkuJpaRepository.findAllByFilter(productId).stream()
                .map(ProductSkuJpaEntity::toDomain)
                .toList();
    }

    @Override
    public CursorResult<ProductSku> search(ProductSkuSearchCondition condition, CursorCondition cursor) {
        String keyword = SearchKeyword.normalize(condition.keyword());
        String properties = String.join(" ", cursor.orders().stream().map(SortOrder::property).toList());
        Map<String, Object> params = new HashMap<>();
        StringBuilder jpql = new StringBuilder("from ProductSkuJpaEntity s");
        // 상품 테이블은 브랜드·카테고리 필터나 상품명 정렬에만 필요하다.
        if (condition.brandId() != null || condition.categoryId() != null || properties.contains("p.")) {
            jpql.append(" join ProductJpaEntity p on p.productId = s.productId");
        }
        jpql.append(" where 1 = 1");
        if (condition.productId() != null) {
            jpql.append(" and s.productId = :productId");
            params.put("productId", condition.productId());
        }
        if (condition.brandId() != null) {
            jpql.append(" and p.brandId = :brandId");
            params.put("brandId", condition.brandId());
        }
        if (condition.categoryId() != null) {
            jpql.append(" and p.categoryId = :categoryId");
            params.put("categoryId", condition.categoryId());
        }
        ProductStatus status = ProductStatus.fromActiveFlag(condition.isActive());
        if (status != null) {
            jpql.append(" and s.status = :status");
            params.put("status", status);
        }
        if (keyword != null) {
            jpql.append(" and (lower(s.skuCode) like lower(concat('%', :keyword, '%'))"
                    + " or lower(s.barcode) like lower(concat('%', :keyword, '%'))"
                    + " or lower(s.name) like lower(concat('%', :keyword, '%')))");
            params.put("keyword", keyword);
        }
        return KeysetPager.page(entityManager, "s.skuId", jpql.toString(), params, cursor,
                ids -> productSkuJpaRepository.findAllById(ids).stream().map(ProductSkuJpaEntity::toDomain).toList(),
                ProductSku::getSkuId);
    }

    @Override
    public boolean existsBySkuCode(String skuCode) {
        return productSkuJpaRepository.existsBySkuCode(skuCode);
    }

    @Override
    public boolean existsByBarcode(String barcode) {
        return productSkuJpaRepository.existsByBarcode(barcode);
    }
}
