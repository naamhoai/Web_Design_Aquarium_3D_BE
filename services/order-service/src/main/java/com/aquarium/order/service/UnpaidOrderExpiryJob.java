package com.aquarium.order.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Hủy đơn chuyển khoản quá hạn trả tiền để hàng không bị giữ mãi trong kho. */
@Slf4j
@Component
@RequiredArgsConstructor
public class UnpaidOrderExpiryJob {

    private final OrderService orderService;

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    public void cancelOverdueOrders() {
        for (UUID orderId : orderService.findOverdueTransferIds()) {
            try {
                // Mỗi đơn một transaction: một đơn lỗi không chặn các đơn còn lại
                orderService.expireUnpaidOrder(orderId);
            } catch (RuntimeException e) {
                log.error("Không tự hủy được đơn quá hạn {}", orderId, e);
            }
        }
    }
}
