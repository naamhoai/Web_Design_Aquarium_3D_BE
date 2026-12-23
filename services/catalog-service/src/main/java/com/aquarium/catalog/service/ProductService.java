package com.aquarium.catalog.service;

import com.aquarium.catalog.repository.ProductSpecifications;
import com.aquarium.catalog.dto.ProductDetailResponse;
import com.aquarium.catalog.dto.ProductSummaryResponse;
import com.aquarium.common.dto.ReviewResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface ProductService {
    Page<ProductSummaryResponse> getProducts(ProductSpecifications.Filter filter, Pageable pageable);
    Page<ProductSummaryResponse> searchProducts(String keyword, Pageable pageable);
    List<ProductSummaryResponse> get3dCombos();

    /** 50 đánh giá mới nhất của sản phẩm. */
    List<ReviewResponse> getReviews(UUID productId);
    ProductDetailResponse getProductBySlug(String slug);
    ProductDetailResponse getProductById(UUID id);
}
