package com.aquarium.catalog.dto;

import com.aquarium.catalog.entity.Product;
import com.aquarium.catalog.entity.ProductImage;
import com.aquarium.catalog.entity.ProductStatus;
import com.aquarium.catalog.entity.ProductVariant;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductDetailResponse {
    private UUID id;
    private UUID supplierId;
    private Integer categoryId;
    private String name;
    private String slug;
    private String sku;
    private String shortDescription;
    private String description;
    private BigDecimal basePrice;
    private Boolean isCombo;
    private Boolean is3dCustomizable;
    private Boolean isLivestock;
    private Boolean isFragileGlass;
    private ProductStatus status;
    private Integer totalSales;
    private BigDecimal rating;
    private Instant createdAt;
    private List<ProductVariantResponse> variants;
    private List<ProductImageResponse> images;

    public static ProductDetailResponse fromEntity(Product product, List<ProductVariant> variants, List<ProductImage> images) {
        return ProductDetailResponse.builder()
                .id(product.getId())
                .supplierId(product.getSupplierId())
                .categoryId(product.getCategoryId())
                .name(product.getName())
                .slug(product.getSlug())
                .sku(product.getSku())
                .shortDescription(product.getShortDescription())
                .description(product.getDescription())
                .basePrice(product.getBasePrice())
                .isCombo(product.getIsCombo())
                .is3dCustomizable(product.getIs3dCustomizable())
                .isLivestock(product.getIsLivestock())
                .isFragileGlass(product.getIsFragileGlass())
                .status(product.getStatus())
                .totalSales(product.getTotalSales())
                .rating(product.getRating())
                .createdAt(product.getCreatedAt())
                .variants(variants.stream().map(v -> ProductVariantResponse.builder()
                        .id(v.getId())
                        .sku(v.getSku())
                        .name(v.getName())
                        .price(v.getPrice())
                        .originalPrice(v.getOriginalPrice())
                        .weightGrams(v.getWeightGrams())
                        .dimensionsCm(v.getDimensionsCm())
                        .attributes(v.getAttributes())
                        .isActive(v.getIsActive())
                        .build()).toList())
                .images(images.stream().map(img -> ProductImageResponse.builder()
                        .id(img.getId())
                        .imageUrl(img.getImageUrl())
                        .isThumbnail(img.getIsThumbnail())
                        .sortOrder(img.getSortOrder())
                        .build()).toList())
                .build();
    }
}
