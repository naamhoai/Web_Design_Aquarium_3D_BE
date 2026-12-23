package com.aquarium.order.controller;

import com.aquarium.common.dto.ApiResponse;
import com.aquarium.common.security.AuthenticatedUser;
import com.aquarium.order.dto.NotificationResponse;
import com.aquarium.order.service.NotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/orders/notifications")
@RequiredArgsConstructor
@SecurityRequirement(name = "BearerAuth")
@Tag(name = "Notifications API", description = "Thông báo trong web về đơn hàng và khiếu nại")
public class NotificationController {

    private final NotificationService notificationService;

    @GetMapping
    @Operation(summary = "30 thông báo mới nhất của tôi")
    public ApiResponse<List<NotificationResponse>> getMine(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.success(notificationService.getMine(user.id()));
    }

    @PostMapping("/read")
    @Operation(summary = "Đánh dấu đã đọc mọi thông báo của tôi tới thời điểm upTo")
    public ApiResponse<Void> markRead(@AuthenticationPrincipal AuthenticatedUser user, @RequestParam Instant upTo) {
        notificationService.markRead(user.id(), upTo);
        return ApiResponse.success("Đã đánh dấu đã đọc", null);
    }
}
