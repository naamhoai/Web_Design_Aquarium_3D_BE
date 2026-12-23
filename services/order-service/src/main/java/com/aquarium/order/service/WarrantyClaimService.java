package com.aquarium.order.service;

import com.aquarium.common.exception.AppException;
import com.aquarium.common.exception.ErrorCode;
import com.aquarium.common.security.AuthenticatedUser;
import com.aquarium.order.dto.*;
import com.aquarium.order.service.support.SupplierAccess;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Khiếu nại hàng đã giao: khách gửi bằng chứng, shop (hoặc admin) quyết định, admin chuyển trả tiền.
 * Tiền hoàn luôn bằng giá lúc mua nhân số lượng lỗi, không nhận số tiền từ client.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WarrantyClaimService {

    /** Riêng cá chết lấy số giờ trong system_settings (doa_policy_hours). */
    private static final Map<ClaimType, Duration> CLAIM_WINDOWS = Map.of(
            ClaimType.PLANT_MELTED, Duration.ofDays(7),
            ClaimType.EQUIPMENT_DEFECT, Duration.ofDays(30),
            ClaimType.GLASS_LEAK_5YR, Duration.ofDays(5 * 365));

    private static final String SELECT_CLAIMS = """
            SELECT c.id, c.order_item_id, o.order_number, sp.store_name, i.product_name, i.variant_name, c.claim_type,
                   c.reported_dead_quantity, i.price * c.reported_dead_quantity AS amount, c.reason, c.video_proof_url, c.status,
                   c.resolution_notes, c.created_at, o.shipping_address, o.payment_method
            FROM warranty_claims c
            JOIN order_items i ON i.id = c.order_item_id
            JOIN sub_orders s ON s.id = i.sub_order_id
            JOIN orders o ON o.id = s.order_id
            JOIN suppliers sp ON sp.id = s.supplier_id
            """;

    private final JdbcTemplate jdbcTemplate;
    private final SupplierAccess supplierAccess;
    private final NotificationService notifications;

    private record Item(UUID supplierId, int quantity, boolean livestock, boolean fragileGlass, Instant deliveredAt) {
    }

    private record Claim(UUID userId, UUID orderId, UUID supplierId, ClaimStatus status, boolean paid) {
    }

    @Transactional
    public ClaimResponse create(AuthenticatedUser user, CreateClaimRequest request) {
        // Khóa dòng hàng để hai yêu cầu cùng lúc không vượt quá số lượng đã mua
        Item item = jdbcTemplate.query("""
                SELECT s.supplier_id, i.quantity, i.is_livestock, i.is_fragile_glass,
                       CASE WHEN s.status IN ('DELIVERED', 'COMPLETED', 'DISPUTED') THEN s.delivered_at END AS delivered_at
                FROM order_items i JOIN sub_orders s ON s.id = i.sub_order_id JOIN orders o ON o.id = s.order_id
                WHERE i.id = ? AND o.user_id = ? FOR UPDATE OF i
                """, (rs, n) -> new Item(rs.getObject("supplier_id", UUID.class), rs.getInt("quantity"),
                rs.getBoolean("is_livestock"), rs.getBoolean("is_fragile_glass"),
                rs.getTimestamp("delivered_at") == null ? null : rs.getTimestamp("delivered_at").toInstant()),
                request.getOrderItemId(), user.id()).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy sản phẩm trong đơn hàng của bạn"));

        ClaimType type = request.getClaimType();
        if (item.deliveredAt() == null) {
            throw new AppException(ErrorCode.CONFLICT, "Chỉ khiếu nại được khi shop đã giao hàng");
        }
        if ((type == ClaimType.DOA_LIVE_FISH) != item.livestock() || (type == ClaimType.GLASS_LEAK_5YR && !item.fragileGlass())) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Loại khiếu nại không phù hợp với sản phẩm này");
        }
        if (Instant.now().isAfter(item.deliveredAt().plus(claimWindow(type)))) {
            throw type == ClaimType.DOA_LIVE_FISH ? new AppException(ErrorCode.DOA_CLAIM_EXPIRED)
                    : new AppException(ErrorCode.BAD_REQUEST, "Đã quá thời hạn khiếu nại cho sản phẩm này");
        }
        // Tính cả khiếu nại bị từ chối: mỗi món chỉ được xét một lần
        Integer claimed = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(reported_dead_quantity), 0) FROM warranty_claims WHERE order_item_id = ?",
                Integer.class, request.getOrderItemId());
        if (claimed + request.getQuantity() > item.quantity()) {
            throw new AppException(ErrorCode.CONFLICT, "Số lượng khiếu nại vượt quá số lượng đã mua");
        }

        UUID id = jdbcTemplate.queryForObject("""
                INSERT INTO warranty_claims (order_item_id, user_id, claim_type, video_proof_url, reported_dead_quantity, reason)
                VALUES (?, ?, ?::warranty_type_enum, ?, ?, ?) RETURNING id
                """, UUID.class, request.getOrderItemId(), user.id(), type.name(), request.getProofUrl(),
                request.getQuantity(), request.getReason().trim());
        log.info("Khách {} gửi khiếu nại {} loại {}", user.id(), id, type);
        ClaimResponse response = find(id, false);
        notifications.toShop(item.supplierId(), "Khách khiếu nại " + response.quantity() + " " + response.productName()
                + " của đơn " + response.orderNumber() + ".");
        return response;
    }

    @Transactional(readOnly = true)
    public List<ClaimResponse> getMine(AuthenticatedUser user) {
        return list("WHERE c.user_id = ? ORDER BY c.created_at DESC", false, user.id());
    }

    /** Shop: khiếu nại về hàng của mình. Admin: mọi khiếu nại chưa xong. */
    // shortcut: 200 khiếu nại, cần phân trang khi vượt số này
    @Transactional(readOnly = true)
    public List<ClaimResponse> getReceived(AuthenticatedUser user) {
        if (user.isAdmin()) {
            return list("WHERE c.status IN ('PENDING', 'APPROVED') ORDER BY c.created_at LIMIT 200", true);
        }
        UUID supplierId = supplierAccess.findActiveSupplierIdByUser(user.id())
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED, "Bạn không phải nhà cung cấp đang hoạt động"));
        return list("WHERE s.supplier_id = ? ORDER BY (c.status = 'PENDING') DESC, c.created_at DESC LIMIT 200", true, supplierId);
    }

    @Transactional
    public ClaimResponse resolve(AuthenticatedUser user, UUID claimId, ResolveClaimRequest request) {
        ClaimStatus target = request.getStatus();
        if (!EnumSet.of(ClaimStatus.APPROVED, ClaimStatus.REPLACED, ClaimStatus.REJECTED).contains(target)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Cách xử lý không hợp lệ");
        }
        String notes = request.getNotes() == null || request.getNotes().isBlank() ? null : request.getNotes().trim();
        if (target == ClaimStatus.REJECTED && notes == null) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Vui lòng ghi lý do từ chối cho khách");
        }
        Claim claim = lock(claimId);
        if (!user.isAdmin() && !supplierAccess.findActiveSupplierIdByUser(user.id()).filter(claim.supplierId()::equals).isPresent()) {
            // Giống hệt khiếu nại không tồn tại, để không lộ đơn của shop khác
            throw notFound();
        }
        if (claim.status() != ClaimStatus.PENDING) {
            throw new AppException(ErrorCode.CONFLICT, "Khiếu nại này đã được xử lý");
        }
        jdbcTemplate.update("""
                UPDATE warranty_claims SET status = ?::warranty_status_enum, resolution_notes = ?, resolved_by = ?, resolved_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """, target.name(), notes, user.id(), claimId);
        log.info("Khiếu nại {} được xử lý: {} bởi {}", claimId, target, user.id());
        ClaimResponse response = find(claimId, true);
        String result = switch (target) {
            case APPROVED -> "được duyệt, sàn sẽ hoàn " + OrderService.vnd(response.amount()) + ".";
            case REPLACED -> "được duyệt, shop sẽ gửi hàng thay thế.";
            default -> "bị từ chối: " + notes;
        };
        notifications.toCustomer(claim.userId(), "Khiếu nại đơn " + response.orderNumber() + " " + result);
        return response;
    }

    /** Ghi nhận admin đã chuyển trả tiền cho khiếu nại được duyệt. */
    @Transactional
    public ClaimResponse confirmRefund(AuthenticatedUser admin, UUID claimId) {
        Claim claim = lock(claimId);
        if (claim.status() != ClaimStatus.APPROVED) {
            throw new AppException(ErrorCode.CONFLICT, "Khiếu nại này không chờ hoàn tiền");
        }
        if (!claim.paid()) {
            throw new AppException(ErrorCode.CONFLICT, "Đơn này chưa ghi nhận khách đã trả tiền, chưa thể hoàn");
        }
        jdbcTemplate.update("""
                INSERT INTO payment_transactions (order_id, transaction_code, provider, amount, status, payload, paid_at)
                SELECT ?, 'REFUND-' || c.id, 'BANK_TRANSFER', i.price * c.reported_dead_quantity, 'REFUNDED',
                       jsonb_build_object('refundedBy', ?::text, 'claimId', c.id), CURRENT_TIMESTAMP
                FROM warranty_claims c JOIN order_items i ON i.id = c.order_item_id WHERE c.id = ? AND i.price > 0
                """, claim.orderId(), admin.id().toString(), claimId);
        jdbcTemplate.update("UPDATE warranty_claims SET status = 'REFUNDED' WHERE id = ?", claimId);
        log.info("Khiếu nại {} đã hoàn tiền, ghi nhận bởi {}", claimId, admin.id());
        ClaimResponse response = find(claimId, true);
        notifications.toCustomer(claim.userId(), "Đã hoàn " + OrderService.vnd(response.amount()) + " cho khiếu nại đơn " + response.orderNumber() + ".");
        return response;
    }

    /** Khóa đơn cha cùng khiếu nại: gỡ xác nhận chuyển khoản không chen vào giữa lúc ghi hoàn tiền. */
    private Claim lock(UUID claimId) {
        return jdbcTemplate.query("""
                SELECT c.user_id, o.id AS order_id, s.supplier_id, c.status, (o.payment_method = 'COD' OR o.payment_status = 'SUCCESS') AS paid
                FROM warranty_claims c JOIN order_items i ON i.id = c.order_item_id
                JOIN sub_orders s ON s.id = i.sub_order_id JOIN orders o ON o.id = s.order_id
                WHERE c.id = ? FOR UPDATE OF o, c
                """, (rs, n) -> new Claim(rs.getObject("user_id", UUID.class), rs.getObject("order_id", UUID.class), rs.getObject("supplier_id", UUID.class),
                ClaimStatus.valueOf(rs.getString("status")), rs.getBoolean("paid")), claimId)
                .stream().findFirst().orElseThrow(WarrantyClaimService::notFound);
    }

    private Duration claimWindow(ClaimType type) {
        if (type != ClaimType.DOA_LIVE_FISH) {
            return CLAIM_WINDOWS.get(type);
        }
        Integer hours = jdbcTemplate.queryForObject("""
                SELECT COALESCE(MAX((value->>'video_claim_window_hours')::int), 2) FROM system_settings WHERE key = 'doa_policy_hours'
                """, Integer.class);
        return Duration.ofHours(hours);
    }

    private ClaimResponse find(UUID id, boolean seller) {
        return list("WHERE c.id = ?", seller, id).get(0);
    }

    private List<ClaimResponse> list(String condition, boolean seller, Object... args) {
        return jdbcTemplate.query(SELECT_CLAIMS + condition, (rs, n) -> new ClaimResponse(
                rs.getObject("id", UUID.class), rs.getObject("order_item_id", UUID.class), rs.getString("order_number"),
                rs.getString("store_name"), rs.getString("product_name"), rs.getString("variant_name"),
                ClaimType.valueOf(rs.getString("claim_type")), rs.getInt("reported_dead_quantity"), rs.getBigDecimal("amount"),
                rs.getString("reason"), rs.getString("video_proof_url"), ClaimStatus.valueOf(rs.getString("status")),
                rs.getString("resolution_notes"), rs.getTimestamp("created_at").toInstant(),
                seller ? rs.getString("shipping_address") : null, seller ? rs.getString("payment_method") : null), args);
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy khiếu nại");
    }
}
