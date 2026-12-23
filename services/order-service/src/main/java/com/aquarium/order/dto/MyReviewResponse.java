package com.aquarium.order.dto;

import java.util.UUID;

/** Đánh giá của tôi. targetId là id dòng hàng (đánh giá sản phẩm) hoặc id shop (đánh giá shop). */
public record MyReviewResponse(UUID targetId, int rating, String comment) {
}
