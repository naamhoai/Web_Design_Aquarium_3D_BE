package com.aquarium.catalog.repository;

import com.aquarium.catalog.entity.ProductVariant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface ProductVariantRepository extends JpaRepository<ProductVariant, UUID> {
    List<ProductVariant> findByProductIdAndIsActiveTrue(UUID productId);

    /** Thứ tự (createdAt, sku) trùng với quy tắc chọn biến thể mặc định ở order-service. */
    List<ProductVariant> findByProductIdInAndIsActiveTrueOrderByCreatedAtAscSkuAsc(Collection<UUID> productIds);

    /** Kể cả biến thể đã ngừng bán: chỉ dùng cho chủ shop. */
    List<ProductVariant> findByProductIdInOrderByCreatedAtAscSkuAsc(Collection<UUID> productIds);

    /** Biến thể còn hàng, cùng quy tắc với InventoryAllocator ở order-service: kho đang hoạt động của đúng shop, trừ phần đang giữ. */
    @Query(nativeQuery = true, value = """
            SELECT DISTINCT i.product_variant_id
            FROM inventory_items i
            JOIN warehouses w ON w.id = i.warehouse_id AND w.is_active = TRUE
            JOIN product_variants pv ON pv.id = i.product_variant_id
            JOIN products p ON p.id = pv.product_id AND p.supplier_id = w.supplier_id
            WHERE pv.product_id IN (:productIds) AND i.stock_quantity > i.reserved_quantity
            """)
    Set<UUID> findInStockVariantIds(Collection<UUID> productIds);

    Optional<ProductVariant> findBySku(String sku);

    boolean existsBySku(String sku);
}
