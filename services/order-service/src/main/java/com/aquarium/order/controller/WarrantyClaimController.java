package com.aquarium.order.controller;

import com.aquarium.common.dto.ApiResponse;
import com.aquarium.common.security.AuthenticatedUser;
import com.aquarium.order.dto.ClaimResponse;
import com.aquarium.order.dto.CreateClaimRequest;
import com.aquarium.order.dto.ResolveClaimRequest;
import com.aquarium.order.service.WarrantyClaimService;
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
@RequestMapping("/api/v1/orders/claims")
@RequiredArgsConstructor
@SecurityRequirement(name = "BearerAuth")
@Tag(name = "Warranty Claims API", description = "Khiếu nại cá chết khi mở bọc (DOA) và hàng lỗi (U34)")
public class WarrantyClaimController {

    private final WarrantyClaimService claimService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Khách gửi khiếu nại cho một sản phẩm đã nhận")
    public ApiResponse<ClaimResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
                                             @Valid @RequestBody CreateClaimRequest request) {
        return ApiResponse.success("Đã gửi khiếu nại", claimService.create(user, request));
    }

    @GetMapping("/me")
    @Operation(summary = "Khiếu nại tôi đã gửi")
    public ApiResponse<List<ClaimResponse>> getMine(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.success(claimService.getMine(user));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPPLIER', 'ADMIN')")
    @Operation(summary = "Shop: khiếu nại về hàng của mình. Admin: mọi khiếu nại chưa xong")
    public ApiResponse<List<ClaimResponse>> getReceived(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.success(claimService.getReceived(user));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAnyRole('SUPPLIER', 'ADMIN')")
    @Operation(summary = "Shop/Admin: đồng ý hoàn tiền, gửi hàng thay thế hoặc từ chối")
    public ApiResponse<ClaimResponse> resolve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                              @Valid @RequestBody ResolveClaimRequest request) {
        return ApiResponse.success("Đã xử lý khiếu nại", claimService.resolve(user, id, request));
    }

    @PostMapping("/{id}/refund")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Admin: ghi nhận đã chuyển trả tiền cho khiếu nại được duyệt")
    public ApiResponse<ClaimResponse> confirmRefund(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return ApiResponse.success("Đã ghi nhận hoàn tiền", claimService.confirmRefund(user, id));
    }
}
