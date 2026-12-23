package com.aquarium.catalog.dto;

import com.aquarium.catalog.entity.ProductStatus;
import lombok.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductSummaryResponse {
    private UUID id;
    private UUID supplierId;
    private String storeName;
    private BigDecimal storeRating;
    private Integer storeReviewCount;
    private Integer categoryId;
    private String name;
    private String slug;
    private String sku;
    private String shortDescription;
    private BigDecimal basePrice;
    private Boolean isCombo;
    private Boolean is3dCustomizable;
    private Boolean isLivestock;
    private Boolean isFragileGlass;
    private ProductStatus status;
    private Integer totalSales;
    private BigDecimal rating;
    private Integer reviewCount;
    private String thumbnailUrl;

    /** Biến thể mặc định — frontend dùng SKU này để đặt hàng; giá thật do server tính lại khi checkout. */
    private UUID defaultVariantId;
    private String defaultVariantSku;
    private BigDecimal price;
    private BigDecimal originalPrice;

    /** Các biến thể đang bán để khách chọn, biến thể mặc định đứng đầu. */
    private List<ProductVariantResponse> variants;
}
