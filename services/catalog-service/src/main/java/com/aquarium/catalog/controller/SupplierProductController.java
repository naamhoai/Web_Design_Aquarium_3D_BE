package com.aquarium.catalog.controller;

import com.aquarium.catalog.dto.*;
import com.aquarium.catalog.service.SupplierProductService;
import com.aquarium.common.dto.ApiResponse;
import com.aquarium.common.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/products")
@RequiredArgsConstructor
@SecurityRequirement(name = "BearerAuth")
@PreAuthorize("hasRole('SUPPLIER')") // GET /products/** là public nên /mine phải chặn ở đây
@Tag(name = "Supplier Products API (S05-S07)", description = "Shop thêm, sửa, ngừng bán sản phẩm và biến thể của mình")
public class SupplierProductController {

    private final SupplierProductService supplierProductService;

    @GetMapping("/mine")
    @Operation(summary = "S06: Sản phẩm của shop tôi, kể cả đã ngừng bán")
    public ApiResponse<List<ProductDetailResponse>> getMyProducts(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.success(supplierProductService.getMyProducts(user));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "S05: Thêm sản phẩm kèm biến thể đầu tiên")
    public ApiResponse<ProductDetailResponse> createProduct(@AuthenticationPrincipal AuthenticatedUser user,
                                                            @Valid @RequestBody CreateProductRequest request) {
        return ApiResponse.success("Thêm sản phẩm thành công", supplierProductService.createProduct(user, request));
    }

    @PutMapping("/{productId}")
    @Operation(summary = "S06: Sửa thông tin sản phẩm")
    public ApiResponse<ProductDetailResponse> updateProduct(@AuthenticationPrincipal AuthenticatedUser user,
                                                            @PathVariable UUID productId,
                                                            @Valid @RequestBody ProductRequest request) {
        return ApiResponse.success("Cập nhật sản phẩm thành công", supplierProductService.updateProduct(user, productId, request));
    }

    @PatchMapping("/{productId}/toggle-active")
    @Operation(summary = "S06: Ngừng bán / bán lại sản phẩm")
    public ApiResponse<ProductDetailResponse> toggleProduct(@AuthenticationPrincipal AuthenticatedUser user,
                                                            @PathVariable UUID productId,
                                                            @RequestParam boolean active) {
        return ApiResponse.success("Cập nhật trạng thái sản phẩm thành công",
                supplierProductService.setProductActive(user, productId, active));
    }

    @PostMapping("/{productId}/variants")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "S07: Thêm biến thể")
    public ApiResponse<ProductDetailResponse> addVariant(@AuthenticationPrincipal AuthenticatedUser user,
                                                         @PathVariable UUID productId,
                                                         @Valid @RequestBody CreateVariantRequest request) {
        return ApiResponse.success("Thêm biến thể thành công", supplierProductService.addVariant(user, productId, request));
    }

    @PutMapping("/{productId}/variants/{variantId}")
    @Operation(summary = "S07: Sửa tên và giá biến thể (SKU không đổi được)")
    public ApiResponse<ProductDetailResponse> updateVariant(@AuthenticationPrincipal AuthenticatedUser user,
                                                            @PathVariable UUID productId,
                                                            @PathVariable UUID variantId,
                                                            @Valid @RequestBody VariantRequest request) {
        return ApiResponse.success("Cập nhật biến thể thành công",
                supplierProductService.updateVariant(user, productId, variantId, request));
    }

    @PatchMapping("/{productId}/variants/{variantId}/toggle-active")
    @Operation(summary = "S07: Ngừng bán / bán lại biến thể")
    public ApiResponse<ProductDetailResponse> toggleVariant(@AuthenticationPrincipal AuthenticatedUser user,
                                                            @PathVariable UUID productId,
                                                            @PathVariable UUID variantId,
                                                            @RequestParam boolean active) {
        return ApiResponse.success("Cập nhật trạng thái biến thể thành công",
                supplierProductService.setVariantActive(user, productId, variantId, active));
    }
}
