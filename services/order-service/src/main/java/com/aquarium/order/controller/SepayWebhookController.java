package com.aquarium.order.controller;

import com.aquarium.common.exception.AppException;
import com.aquarium.common.exception.ErrorCode;
import com.aquarium.order.service.OrderService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

/** Nhận báo tiền vào từ SePay. Endpoint công khai nên chỉ tin request có chữ ký HMAC đúng. */
@RestController
@RequiredArgsConstructor
@Tag(name = "SePay Webhook", description = "Tự xác nhận chuyển khoản ngân hàng")
public class SepayWebhookController {

    private static final long MAX_CLOCK_DRIFT_SECONDS = 300;

    private final OrderService orderService;
    private final ObjectMapper objectMapper;

    /** Để trống = tắt tính năng, admin xác nhận bằng tay. */
    @Value("${order.payment.sepay-webhook-secret:}")
    private String secret;

    @PostMapping("/api/v1/orders/payments/sepay-webhook")
    @Operation(summary = "SePay báo tiền vào (xác thực bằng chữ ký HMAC-SHA256)")
    public Map<String, Boolean> receive(@RequestHeader(value = "X-SePay-Signature", defaultValue = "") String signature,
                                        @RequestHeader(value = "X-SePay-Timestamp", defaultValue = "") String timestamp,
                                        @RequestBody byte[] body) {
        if (secret.isBlank()) {
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (!isFresh(timestamp) || !MessageDigest.isEqual(
                sign(timestamp, body).getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8))) {
            throw new AppException(ErrorCode.UNAUTHENTICATED);
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(body);
        } catch (IOException e) {
            throw new AppException(ErrorCode.BAD_REQUEST);
        }
        if ("in".equals(payload.path("transferType").asText())) {
            // Dùng mã của ngân hàng để trùng với mã admin nhập tay từ sao kê
            String reference = payload.path("referenceCode").asText("").trim();
            orderService.receiveBankTransfer(payload.path("content").asText(""), payload.path("transferAmount").decimalValue(),
                    reference.isEmpty() || reference.length() > 100 ? "SEPAY-" + payload.path("id").asText() : reference);
        }
        // SePay chỉ coi là thành công khi nhận đúng nội dung này, nếu không sẽ gửi lại
        return Map.of("success", true);
    }

    private static boolean isFresh(String timestamp) {
        try {
            return Math.abs(Instant.now().getEpochSecond() - Long.parseLong(timestamp)) <= MAX_CLOCK_DRIFT_SECONDS;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String sign(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
