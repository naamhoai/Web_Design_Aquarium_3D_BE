package com.aquarium.order.dto;

import java.time.Instant;
import java.util.UUID;

/** forShop: việc của shop, bấm vào thì mở Kênh người bán thay vì đơn mua của tôi. */
public record NotificationResponse(UUID id, String message, boolean forShop, boolean read, Instant createdAt) {
}
