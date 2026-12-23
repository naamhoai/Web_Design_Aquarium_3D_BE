package com.aquarium.catalog.service.impl;

import com.aquarium.catalog.dto.*;
import com.aquarium.catalog.entity.*;
import com.aquarium.catalog.repository.*;
import com.aquarium.catalog.service.ProductService;
import com.aquarium.common.exception.AppException;
import com.aquarium.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
    private final ProductImageRepository productImageRepository;
    private final JdbcTemplate jdbcTemplate;

    @Override
    @Transactional(readOnly = true)
    public Page<ProductSummaryResponse> getProducts(ProductSpecifications.Filter filter, Pageable pageable) {
        Page<Product> productPage = productRepository.findAll(ProductSpecifications.visible(filter), pageable);
        return new PageImpl<>(mapSummaries(productPage.getContent()), pageable, productPage.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ProductSummaryResponse> searchProducts(String keyword, Pageable pageable) {
        Page<Product> productPage = productRepository.searchProducts(escapeLike(keyword.trim()), ProductStatus.ACTIVE, pageable);
        return new PageImpl<>(mapSummaries(productPage.getContent()), pageable, productPage.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProductSummaryResponse> get3dCombos() {
        return mapSummaries(productRepository.findByIsComboTrueAndStatusAndDeletedAtIsNull(ProductStatus.ACTIVE));
    }

    @Override
    @Transactional(readOnly = true)
    public ProductDetailResponse getProductBySlug(String slug) {
        Product product = productRepository.findBySlugAndStatusAndDeletedAtIsNull(slug, ProductStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
        return buildProductDetail(product);
    }

    @Override
    @Transactional(readOnly = true)
    public ProductDetailResponse getProductById(UUID id) {
        Product product = productRepository.findByIdAndStatusAndDeletedAtIsNull(id, ProductStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
        return buildProductDetail(product);
    }

    /** Nạp biến thể & ảnh theo lô (tránh N+1 query) rồi ghép vào từng sản phẩm. */
    private List<ProductSummaryResponse> mapSummaries(List<Product> products) {
        if (products.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = products.stream().map(Product::getId).toList();

        Map<UUID, List<ProductVariant>> variantsByProduct = productVariantRepository
                .findByProductIdInAndIsActiveTrueOrderByCreatedAtAscSkuAsc(ids).stream()
                .collect(Collectors.groupingBy(ProductVariant::getProductId));
        Set<UUID> inStockIds = productVariantRepository.findInStockVariantIds(ids);

        Map<UUID, String> thumbnails = new HashMap<>();
        Map<UUID, List<ProductImage>> imagesByProduct = productImageRepository.findByProductIdInOrderBySortOrderAsc(ids).stream()
                .collect(Collectors.groupingBy(ProductImage::getProductId));
        imagesByProduct.forEach((productId, images) -> images.stream()
                .filter(img -> Boolean.TRUE.equals(img.getIsThumbnail()))
                .findFirst()
                .or(() -> images.stream().findFirst())
                .ifPresent(img -> thumbnails.put(productId, img.getImageUrl())));

        Map<UUID, String> storeNames = new HashMap<>();
        new NamedParameterJdbcTemplate(jdbcTemplate).query("SELECT id, store_name FROM suppliers WHERE id IN (:ids)",
                Map.of("ids", products.stream().map(Product::getSupplierId).collect(Collectors.toSet())),
                rs -> { storeNames.put(rs.getObject("id", UUID.class), rs.getString("store_name")); });

        return products.stream().map(product -> {
            List<ProductVariant> variants = variantsByProduct.getOrDefault(product.getId(), List.of());
            ProductVariant variant = variants.isEmpty() ? null : variants.get(0);
            return ProductSummaryResponse.builder()
                    .id(product.getId())
                    .supplierId(product.getSupplierId())
                    .storeName(storeNames.get(product.getSupplierId()))
                    .categoryId(product.getCategoryId())
                    .name(product.getName())
                    .slug(product.getSlug())
                    .sku(product.getSku())
                    .shortDescription(product.getShortDescription())
                    .basePrice(product.getBasePrice())
                    .isCombo(product.getIsCombo())
                    .is3dCustomizable(product.getIs3dCustomizable())
                    .isLivestock(product.getIsLivestock())
                    .isFragileGlass(product.getIsFragileGlass())
                    .status(product.getStatus())
                    .totalSales(product.getTotalSales())
                    .rating(product.getRating())
                    .thumbnailUrl(thumbnails.get(product.getId()))
                    .defaultVariantId(variant != null ? variant.getId() : null)
                    .defaultVariantSku(variant != null ? variant.getSku() : null)
                    .price(variant != null ? variant.getPrice() : product.getBasePrice())
                    .originalPrice(variant != null ? variant.getOriginalPrice() : null)
                    .variants(variants.stream().map(v -> {
                        ProductVariantResponse response = ProductVariantResponse.fromEntity(v);
                        response.setInStock(inStockIds.contains(v.getId()));
                        return response;
                    }).toList())
                    .build();
        }).collect(Collectors.toList());
    }

    private ProductDetailResponse buildProductDetail(Product product) {
        return ProductDetailResponse.fromEntity(product,
                productVariantRepository.findByProductIdAndIsActiveTrue(product.getId()),
                productImageRepository.findByProductIdOrderBySortOrderAsc(product.getId()));
    }

    /** Vô hiệu hóa ký tự đại diện của LIKE trong từ khóa người dùng nhập. */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
