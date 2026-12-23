package com.aquarium.order.controller;

import com.aquarium.common.dto.ApiResponse;
import com.aquarium.common.security.AuthenticatedUser;
import com.aquarium.order.dto.MyReviewResponse;
import com.aquarium.order.dto.ReviewRequest;
import com.aquarium.order.service.ReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
@SecurityRequirement(name = "BearerAuth")
@Tag(name = "Reviews API", description = "Đánh giá sản phẩm và shop sau khi nhận hàng")
public class ReviewController {

    private final ReviewService reviewService;

    @GetMapping("/reviews/me")
    @Operation(summary = "Các đánh giá tôi đã gửi")
    public ApiResponse<List<MyReviewResponse>> getMine(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.success(reviewService.getMine(user));
    }

    @PutMapping("/items/{itemId}/review")
    @Operation(summary = "Đánh giá một sản phẩm đã nhận (gửi lại là sửa)")
    public ApiResponse<Void> reviewProduct(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID itemId,
                                           @Valid @RequestBody ReviewRequest request) {
        reviewService.reviewProduct(user, itemId, request);
        return ApiResponse.success("Đã gửi đánh giá", null);
    }

    @PutMapping("/shops/{subOrderId}/review")
    @Operation(summary = "Đánh giá shop của một đơn con đã nhận (gửi lại là sửa)")
    public ApiResponse<Void> reviewShop(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID subOrderId,
                                        @Valid @RequestBody ReviewRequest request) {
        reviewService.reviewShop(user, subOrderId, request);
        return ApiResponse.success("Đã gửi đánh giá", null);
    }
}
