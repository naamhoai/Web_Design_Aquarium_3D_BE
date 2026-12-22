package com.aquarium.catalog.service;

import com.aquarium.catalog.dto.*;
import com.aquarium.catalog.entity.*;
import com.aquarium.catalog.repository.*;
import com.aquarium.common.exception.AppException;
import com.aquarium.common.exception.ErrorCode;
import com.aquarium.common.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Shop quản lý sản phẩm của chính mình (S05-S07). Shop luôn lấy từ JWT; sản phẩm của shop khác trả 404.
 * Không xóa hẳn dữ liệu: ngừng bán chỉ đổi trạng thái để đơn hàng cũ và tồn kho vẫn tra được.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SupplierProductService {

    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
    private final ProductImageRepository productImageRepository;
    private final CategoryRepository categoryRepository;
    private final JdbcTemplate jdbcTemplate;

    // shortcut: trả toàn bộ sản phẩm của shop, cần phân trang khi shop có hàng nghìn sản phẩm
    @Transactional(readOnly = true)
    public List<ProductDetailResponse> getMyProducts(AuthenticatedUser user) {
        List<Product> products = productRepository.findBySupplierIdAndDeletedAtIsNullOrderByCreatedAtDesc(activeSupplierId(user));
        List<UUID> ids = products.stream().map(Product::getId).toList();
        Map<UUID, List<ProductVariant>> variants = productVariantRepository.findByProductIdInOrderByCreatedAtAscSkuAsc(ids).stream()
                .collect(Collectors.groupingBy(ProductVariant::getProductId));
        Map<UUID, List<ProductImage>> images = productImageRepository.findByProductIdInOrderBySortOrderAsc(ids).stream()
                .collect(Collectors.groupingBy(ProductImage::getProductId));
        return products.stream()
                .map(p -> ProductDetailResponse.fromEntity(p,
                        variants.getOrDefault(p.getId(), List.of()), images.getOrDefault(p.getId(), List.of())))
                .toList();
    }

    @Transactional
    public ProductDetailResponse createProduct(AuthenticatedUser user, CreateProductRequest request) {
        UUID supplierId = activeSupplierId(user);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Product product = Product.builder()
                .supplierId(supplierId)
                .slug(slugify(request.getName()) + "-" + suffix)
                .sku("SP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT))
                .basePrice(request.getVariant().getPrice())
                .build();
        applyInfo(product, request);
        productRepository.save(product);
        saveThumbnail(product.getId(), request.getImageUrl());
        createVariant(product.getId(), request.getVariant());
        log.info("Shop {} thêm sản phẩm {}", supplierId, product.getId());
        return detail(product);
    }

    @Transactional
    public ProductDetailResponse updateProduct(AuthenticatedUser user, UUID productId, ProductRequest request) {
        Product product = lockOwned(user, productId);
        applyInfo(product, request);
        saveThumbnail(productId, request.getImageUrl());
        return detail(product);
    }

    @Transactional
    public ProductDetailResponse setProductActive(AuthenticatedUser user, UUID productId, boolean active) {
        Product product = lockOwned(user, productId);
        product.setStatus(active ? ProductStatus.ACTIVE : ProductStatus.ARCHIVED);
        log.info("Shop {} đặt sản phẩm {} sang {}", product.getSupplierId(), productId, product.getStatus());
        return detail(product);
    }

    @Transactional
    public ProductDetailResponse addVariant(AuthenticatedUser user, UUID productId, CreateVariantRequest request) {
        Product product = lockOwned(user, productId);
        createVariant(productId, request);
        return detail(product);
    }

    @Transactional
    public ProductDetailResponse updateVariant(AuthenticatedUser user, UUID productId, UUID variantId, VariantRequest request) {
        Product product = lockOwned(user, productId);
        applyInfo(findVariant(productId, variantId), request);
        return syncBasePrice(product);
    }

    @Transactional
    public ProductDetailResponse setVariantActive(AuthenticatedUser user, UUID productId, UUID variantId, boolean active) {
        Product product = lockOwned(user, productId);
        ProductVariant variant = findVariant(productId, variantId);
        boolean hasOtherActive = productVariantRepository.findByProductIdAndIsActiveTrue(productId).stream()
                .anyMatch(v -> !v.getId().equals(variantId));
        if (!active && !hasOtherActive) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Đây là biến thể duy nhất đang bán. Hãy ngừng bán cả sản phẩm");
        }
        variant.setIsActive(active);
        return syncBasePrice(product);
    }

    // ------------------------------------------------------------------ Hỗ trợ

    private UUID activeSupplierId(AuthenticatedUser user) {
        return jdbcTemplate.query("SELECT id FROM suppliers WHERE user_id = ? AND status = 'ACTIVE' AND deleted_at IS NULL",
                        (rs, i) -> rs.getObject(1, UUID.class), user.id()).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED, "Bạn không phải nhà cung cấp đang hoạt động"));
    }

    private Product lockOwned(AuthenticatedUser user, UUID productId) {
        return productRepository.lockOwned(productId, activeSupplierId(user))
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
    }

    private ProductVariant findVariant(UUID productId, UUID variantId) {
        return productVariantRepository.findById(variantId)
                .filter(v -> v.getProductId().equals(productId))
                .orElseThrow(() -> new AppException(ErrorCode.VARIANT_NOT_FOUND));
    }

    private void applyInfo(Product product, ProductRequest request) {
        categoryRepository.findById(request.getCategoryId())
                .filter(c -> Boolean.TRUE.equals(c.getIsActive()))
                .orElseThrow(() -> new AppException(ErrorCode.BAD_REQUEST, "Danh mục không tồn tại"));
        product.setName(request.getName().trim());
        product.setCategoryId(request.getCategoryId());
        product.setShortDescription(trimToNull(request.getShortDescription()));
        product.setDescription(trimToNull(request.getDescription()));
        product.setIsLivestock(request.isLivestock());
        product.setIsFragileGlass(request.isFragileGlass());
    }

    private static void applyInfo(ProductVariant variant, VariantRequest request) {
        BigDecimal originalPrice = request.getOriginalPrice();
        if (originalPrice != null && originalPrice.compareTo(request.getPrice()) <= 0) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Giá gốc phải cao hơn giá bán");
        }
        variant.setName(request.getName().trim());
        variant.setPrice(request.getPrice());
        variant.setOriginalPrice(originalPrice);
    }

    private void createVariant(UUID productId, CreateVariantRequest request) {
        String sku = request.getSku();
        // Đặt hàng tra cả SKU biến thể lẫn SKU sản phẩm, nên trùng bảng nào cũng có thể chiếm đơn của shop khác
        if (productVariantRepository.existsBySku(sku) || productRepository.existsBySku(sku)) {
            throw new AppException(ErrorCode.CONFLICT, "Mã SKU " + sku + " đã được dùng, vui lòng chọn mã khác");
        }
        ProductVariant variant = ProductVariant.builder().productId(productId).sku(sku).build();
        applyInfo(variant, request);
        productVariantRepository.save(variant);
    }

    /** base_price luôn bằng giá biến thể mặc định (đang bán, tạo sớm nhất) để sắp xếp theo giá cho đúng. */
    private ProductDetailResponse syncBasePrice(Product product) {
        productVariantRepository.findByProductIdInAndIsActiveTrueOrderByCreatedAtAscSkuAsc(List.of(product.getId())).stream()
                .findFirst()
                .ifPresent(v -> product.setBasePrice(v.getPrice()));
        return detail(product);
    }

    private void saveThumbnail(UUID productId, String imageUrl) {
        String url = trimToNull(imageUrl);
        List<ProductImage> images = productImageRepository.findByProductIdOrderBySortOrderAsc(productId);
        Optional<ProductImage> current = images.stream().filter(i -> Boolean.TRUE.equals(i.getIsThumbnail())).findFirst()
                .or(() -> images.stream().findFirst());
        if (url == null) {
            current.ifPresent(productImageRepository::delete);
            return;
        }
        ProductImage image = current.orElseGet(() -> ProductImage.builder().productId(productId).isThumbnail(true).build());
        image.setImageUrl(url);
        productImageRepository.save(image);
    }

    private ProductDetailResponse detail(Product product) {
        return ProductDetailResponse.fromEntity(product,
                productVariantRepository.findByProductIdInOrderByCreatedAtAscSkuAsc(List.of(product.getId())),
                productImageRepository.findByProductIdOrderBySortOrderAsc(product.getId()));
    }

    private static String slugify(String name) {
        String ascii = Normalizer.normalize(name.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String slug = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug.isEmpty() ? "san-pham" : slug;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
