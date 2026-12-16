-- SKU 목록의 기본 정렬(등록 일시 최신순, 같으면 SKU ID)을 인덱스로 처리해 매번 전체를 정렬하지 않게 한다(#415).
ALTER TABLE `product_sku`
  ADD KEY `idx_product_sku_created_at` (`created_at`, `sku_id`);
