package com.aquarium.catalog.dto;

import com.aquarium.catalog.entity.ProductVariant;
import lombok.*;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductVariantResponse {
    private UUID id;
    private String sku;
    private String name;
    private BigDecimal price;
    private BigDecimal originalPrice;
    private Integer weightGrams;
    private String dimensionsCm;
    private String attributes;
    private Boolean isActive;
    /** Còn hàng để đặt; chỉ có trong danh sách sản phẩm công khai. */
    private Boolean inStock;

    public static ProductVariantResponse fromEntity(ProductVariant v) {
        return ProductVariantResponse.builder()
                .id(v.getId())
                .sku(v.getSku())
                .name(v.getName())
                .price(v.getPrice())
                .originalPrice(v.getOriginalPrice())
                .weightGrams(v.getWeightGrams())
                .dimensionsCm(v.getDimensionsCm())
                .attributes(v.getAttributes())
                .isActive(v.getIsActive())
                .build();
    }
}
