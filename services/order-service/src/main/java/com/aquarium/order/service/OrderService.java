package com.aquarium.order.service;

import com.aquarium.common.exception.AppException;
import com.aquarium.common.exception.ErrorCode;
import com.aquarium.common.security.AuthenticatedUser;
import com.aquarium.order.dto.*;
import com.aquarium.order.entity.*;
import com.aquarium.order.repository.*;
import com.aquarium.order.service.support.CatalogLookup;
import com.aquarium.order.service.support.CatalogLookup.VariantInfo;
import com.aquarium.order.service.support.InventoryAllocator;
import com.aquarium.order.service.support.SupplierAccess;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private static final char[] ORDER_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<PaymentMethod> SUPPORTED_PAYMENT_METHODS = EnumSet.of(PaymentMethod.COD, PaymentMethod.BANK_TRANSFER);
    private static final int MAX_QTY_PER_VARIANT = 99;
    private static final Pattern ORDER_NUMBER_FORMAT = Pattern.compile("^ORD-\\d{8}-[A-Z0-9]{6,8}$");
    /** Mã đơn trong nội dung chuyển khoản: nhiều ngân hàng bỏ dấu gạch hoặc đổi thành khoảng trắng. */
    private static final Pattern ORDER_NUMBER_IN_MEMO = Pattern.compile("ORD[- ]?(\\d{8})[- ]?([A-Z0-9]{8})");
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Chuyển trạng thái đơn con mà nhà cung cấp được phép thực hiện. */
    private static final Map<SubOrderStatus, Set<SubOrderStatus>> SUPPLIER_TRANSITIONS = Map.of(
            SubOrderStatus.PENDING, EnumSet.of(SubOrderStatus.CONFIRMED, SubOrderStatus.CANCELLED),
            SubOrderStatus.CONFIRMED, EnumSet.of(SubOrderStatus.PACKING, SubOrderStatus.CANCELLED),
            SubOrderStatus.PACKING, EnumSet.of(SubOrderStatus.SHIPPING),
            SubOrderStatus.SHIPPING, EnumSet.of(SubOrderStatus.DELIVERED));

    /** Chuyển trạng thái chỉ admin được thực hiện (hoàn tất / tranh chấp / hủy khi shop không giao được hoặc khách không nhận). */
    private static final Map<SubOrderStatus, Set<SubOrderStatus>> ADMIN_EXTRA_TRANSITIONS = Map.of(
            SubOrderStatus.PACKING, EnumSet.of(SubOrderStatus.CANCELLED),
            SubOrderStatus.SHIPPING, EnumSet.of(SubOrderStatus.CANCELLED),
            SubOrderStatus.DELIVERED, EnumSet.of(SubOrderStatus.COMPLETED, SubOrderStatus.DISPUTED),
            SubOrderStatus.DISPUTED, EnumSet.of(SubOrderStatus.COMPLETED));

    private final OrderRepository orderRepository;
    private final SubOrderRepository subOrderRepository;
    private final OrderItemRepository orderItemRepository;
    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final CatalogLookup catalogLookup;
    private final InventoryAllocator inventoryAllocator;
    private final SupplierAccess supplierAccess;
    private final NotificationService notifications;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    /** Phí vận chuyển do server quyết định — client không thể tự đặt. */
    @Value("${order.shipping.flat-fee:50000}")
    private BigDecimal shippingFlatFee;

    @Value("${order.payment.transfer-expiry:24h}")
    private Duration transferExpiry;

    /** Một dòng hàng sau khi đã tra giá từ DB. */
    private static final class OrderLine {
        final VariantInfo info;
        int quantity;
        UUID warehouseId;

        OrderLine(VariantInfo info) {
            this.info = info;
        }

        BigDecimal subtotal() {
            return info.price().multiply(BigDecimal.valueOf(quantity));
        }
    }

    // ------------------------------------------------------------------ Checkout

    @Transactional
    public OrderResponse checkout(AuthenticatedUser user, CheckoutRequest request) {
        if (!SUPPORTED_PAYMENT_METHODS.contains(request.getPaymentMethod())) {
            throw new AppException(ErrorCode.BAD_REQUEST,
                    "Phương thức thanh toán này chưa được hỗ trợ. Vui lòng chọn COD hoặc chuyển khoản ngân hàng");
        }

        boolean fromCart = request.getItems() == null || request.getItems().isEmpty();
        Map<UUID, OrderLine> lines = fromCart ? linesFromCart(user.id()) : linesFromRequest(request.getItems());

        for (OrderLine line : lines.values()) {
            if (line.quantity > MAX_QTY_PER_VARIANT) {
                throw new AppException(ErrorCode.BAD_REQUEST,
                        "Số lượng \"" + line.info.productName() + "\" vượt quá " + MAX_QTY_PER_VARIANT);
            }
        }

        // 1. Giữ hàng trong kho (nguyên tử). Thiếu hàng => ném lỗi, toàn bộ transaction hoàn tác.
        // Luôn khóa kho theo thứ tự variantId: hai đơn trùng món nhưng ngược thứ tự sẽ không chờ nhau (deadlock)
        for (OrderLine line : lines.values().stream().sorted(Comparator.comparing(l -> l.info.variantId())).toList()) {
            line.warehouseId = inventoryAllocator.reserve(
                    line.info.variantId(), line.info.supplierId(), line.quantity, line.info.productName());
        }

        // 2. Tính tiền hoàn toàn ở server
        Map<UUID, List<OrderLine>> bySupplier = new LinkedHashMap<>();
        lines.values().forEach(line -> bySupplier.computeIfAbsent(line.info.supplierId(), k -> new ArrayList<>()).add(line));

        BigDecimal totalAmount = lines.values().stream().map(OrderLine::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal shippingFee = shippingFlatFee.setScale(0, RoundingMode.HALF_UP);
        BigDecimal discountAmount = BigDecimal.ZERO;
        BigDecimal finalAmount = totalAmount.add(shippingFee).subtract(discountAmount).max(BigDecimal.ZERO);

        Order order = orderRepository.save(Order.builder()
                .orderNumber(generateOrderNumber())
                .userId(user.id())
                .totalAmount(totalAmount)
                .shippingFee(shippingFee)
                .discountAmount(discountAmount)
                .finalAmount(finalAmount)
                .status(OrderStatus.PENDING_PAYMENT)
                .paymentMethod(request.getPaymentMethod())
                .paymentStatus(PaymentStatus.PENDING)
                .shippingAddress(toShippingJson(request.getShippingAddress()))
                .customerNotes(trimToNull(request.getCustomerNotes()))
                .build());

        // 3. Tách đơn con theo nhà cung cấp; phí ship chia đều, phần dư cộng vào shop đầu tiên
        int vendorCount = bySupplier.size();
        BigDecimal perVendorShipping = shippingFee.divide(BigDecimal.valueOf(vendorCount), 0, RoundingMode.DOWN);
        BigDecimal shippingRemainder = shippingFee.subtract(perVendorShipping.multiply(BigDecimal.valueOf(vendorCount)));

        boolean first = true;
        for (Map.Entry<UUID, List<OrderLine>> entry : bySupplier.entrySet()) {
            List<OrderLine> supplierLines = entry.getValue();
            BigDecimal subtotal = supplierLines.stream().map(OrderLine::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal vendorShipping = first ? perVendorShipping.add(shippingRemainder) : perVendorShipping;
            first = false;
            BigDecimal commission = subtotal.multiply(supplierLines.get(0).info.commissionRate()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            BigDecimal payout = subtotal.subtract(commission).add(vendorShipping);

            SubOrder subOrder = subOrderRepository.save(SubOrder.builder()
                    .orderId(order.getId())
                    .supplierId(entry.getKey())
                    .subtotal(subtotal)
                    .shippingFee(vendorShipping)
                    .commissionAmount(commission)
                    .payoutAmount(payout)
                    .status(SubOrderStatus.PENDING)
                    .build());

            for (OrderLine line : supplierLines) {
                orderItemRepository.save(OrderItem.builder()
                        .subOrderId(subOrder.getId())
                        .productVariantId(line.info.variantId())
                        .productName(line.info.productName())
                        .variantName(line.info.variantName())
                        .sku(line.info.sku())
                        .price(line.info.price())
                        .quantity(line.quantity)
                        .subtotal(line.subtotal())
                        .isLivestock(line.info.livestock())
                        .isFragileGlass(line.info.fragileGlass())
                        .warehouseId(line.warehouseId)
                        .build());
            }
        }

        if (fromCart) {
            cartRepository.findByUserId(user.id()).ifPresent(cart -> cartItemRepository.deleteByCartId(cart.getId()));
        }

        bySupplier.keySet().forEach(supplierId -> notifications.toShop(supplierId, "Đơn mới " + order.getOrderNumber()
                + (order.getPaymentMethod() == PaymentMethod.BANK_TRANSFER ? ", khách đang chuyển khoản." : ", thu tiền khi giao.")));
        log.info("Tạo đơn {} cho user {}: {} nhà cung cấp, tổng {}", order.getOrderNumber(), user.id(), vendorCount, finalAmount);
        orderRepository.flush(); // để có createdAt, mốc tính hạn chuyển khoản
        return buildFullOrderResponse(user, order);
    }

    // ------------------------------------------------------------------ Báo giá (không tạo đơn)

    /**
     * Tính giá giỏ hàng bằng đúng công thức lúc đặt hàng (giá DB, phí ship cố định chia đều theo shop)
     * nhưng không giữ hàng và không ghi gì vào DB. SKU không bán được sẽ nằm trong {@code unavailableSkus}.
     */
    @Transactional(readOnly = true)
    public QuoteResponse quote(List<CheckoutRequest.CheckoutItem> items) {
        Map<String, Integer> quantityBySku = new LinkedHashMap<>();
        for (CheckoutRequest.CheckoutItem item : items) {
            quantityBySku.merge(item.getSku().trim(), item.getQuantity(), Integer::sum);
        }
        Map<String, VariantInfo> resolved = catalogLookup.resolvePurchasableSkus(quantityBySku.keySet());
        List<String> unavailableSkus = new ArrayList<>();
        Map<UUID, OrderLine> lines = new LinkedHashMap<>();
        quantityBySku.forEach((sku, quantity) -> {
            VariantInfo info = resolved.get(sku);
            if (info == null) {
                unavailableSkus.add(sku);
            } else {
                lines.computeIfAbsent(info.variantId(), id -> new OrderLine(info)).quantity += quantity;
            }
        });
        Map<UUID, Integer> available = inventoryAllocator.maxAvailableAtSingleWarehouse(lines.keySet());

        Map<UUID, List<OrderLine>> bySupplier = new LinkedHashMap<>();
        lines.values().forEach(line -> bySupplier.computeIfAbsent(line.info.supplierId(), k -> new ArrayList<>()).add(line));

        BigDecimal subtotal = lines.values().stream().map(OrderLine::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal shippingFee = lines.isEmpty() ? BigDecimal.ZERO : shippingFlatFee.setScale(0, RoundingMode.HALF_UP);
        BigDecimal discountAmount = BigDecimal.ZERO;
        int vendorCount = Math.max(1, bySupplier.size());
        BigDecimal perVendorShipping = shippingFee.divide(BigDecimal.valueOf(vendorCount), 0, RoundingMode.DOWN);
        BigDecimal shippingRemainder = shippingFee.subtract(perVendorShipping.multiply(BigDecimal.valueOf(vendorCount)));

        boolean orderable = unavailableSkus.isEmpty() && !lines.isEmpty();
        List<QuoteResponse.Group> groups = new ArrayList<>();
        boolean first = true;
        for (Map.Entry<UUID, List<OrderLine>> entry : bySupplier.entrySet()) {
            List<QuoteResponse.Line> quoteLines = new ArrayList<>();
            for (OrderLine line : entry.getValue()) {
                int availableQty = available.getOrDefault(line.info.variantId(), 0);
                boolean inStock = line.quantity <= MAX_QTY_PER_VARIANT && availableQty >= line.quantity;
                orderable &= inStock;
                quoteLines.add(QuoteResponse.Line.builder()
                        .productVariantId(line.info.variantId())
                        .productId(line.info.productId())
                        .sku(line.info.sku())
                        .productName(line.info.productName())
                        .variantName(line.info.variantName())
                        .price(line.info.price())
                        .quantity(line.quantity)
                        .subtotal(line.subtotal())
                        .livestock(line.info.livestock())
                        .fragileGlass(line.info.fragileGlass())
                        .availableQuantity(availableQty)
                        .inStock(inStock)
                        .build());
            }
            groups.add(QuoteResponse.Group.builder()
                    .supplierId(entry.getKey())
                    .storeName(entry.getValue().get(0).info.storeName())
                    .subtotal(entry.getValue().stream().map(OrderLine::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .shippingFee(first ? perVendorShipping.add(shippingRemainder) : perVendorShipping)
                    .items(quoteLines)
                    .build());
            first = false;
        }

        return QuoteResponse.builder()
                .groups(groups)
                .subtotal(subtotal)
                .shippingFee(shippingFee)
                .discountAmount(discountAmount)
                .total(subtotal.add(shippingFee).subtract(discountAmount).max(BigDecimal.ZERO))
                .unavailableSkus(unavailableSkus)
                .orderable(orderable)
                .build();
    }

    private Map<UUID, OrderLine> linesFromRequest(List<CheckoutRequest.CheckoutItem> items) {
        Map<String, Integer> quantityBySku = new LinkedHashMap<>();
        for (CheckoutRequest.CheckoutItem item : items) {
            quantityBySku.merge(item.getSku().trim(), item.getQuantity(), Integer::sum);
        }
        Map<String, VariantInfo> resolved = catalogLookup.resolvePurchasableSkus(quantityBySku.keySet());
        List<String> missing = quantityBySku.keySet().stream().filter(sku -> !resolved.containsKey(sku)).toList();
        if (!missing.isEmpty()) {
            throw new AppException(ErrorCode.PRODUCT_NOT_FOUND,
                    "Sản phẩm không tồn tại hoặc đã ngừng bán: " + String.join(", ", missing.subList(0, Math.min(5, missing.size()))));
        }
        Map<UUID, OrderLine> lines = new LinkedHashMap<>();
        quantityBySku.forEach((sku, quantity) -> {
            VariantInfo info = resolved.get(sku);
            lines.computeIfAbsent(info.variantId(), id -> new OrderLine(info)).quantity += quantity;
        });
        return lines;
    }

    private Map<UUID, OrderLine> linesFromCart(UUID userId) {
        Cart cart = cartRepository.findByUserId(userId)
                .orElseThrow(() -> new AppException(ErrorCode.BAD_REQUEST, "Giỏ hàng của bạn đang trống, không thể đặt hàng"));
        List<CartItem> cartItems = cartItemRepository.findByCartId(cart.getId());
        if (cartItems.isEmpty()) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Giỏ hàng của bạn đang trống, không thể đặt hàng");
        }
        Map<UUID, VariantInfo> infos = catalogLookup.findByVariantIds(
                cartItems.stream().map(CartItem::getProductVariantId).toList());
        Map<UUID, OrderLine> lines = new LinkedHashMap<>();
        for (CartItem cartItem : cartItems) {
            VariantInfo info = infos.get(cartItem.getProductVariantId());
            if (info == null || !info.purchasable()) {
                throw new AppException(ErrorCode.PRODUCT_NOT_FOUND,
                        "Một sản phẩm trong giỏ đã ngừng bán, vui lòng xóa khỏi giỏ trước khi đặt hàng");
            }
            lines.computeIfAbsent(info.variantId(), id -> new OrderLine(info)).quantity += cartItem.getQuantity();
        }
        return lines;
    }

    // ------------------------------------------------------------------ Tra cứu đơn hàng

    @Transactional(readOnly = true)
    public OrderResponse getOrderById(AuthenticatedUser user, UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .filter(o -> canView(user, o))
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        return buildFullOrderResponse(user, order);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderByNumber(AuthenticatedUser user, String orderNumber) {
        if (orderNumber == null || !ORDER_NUMBER_FORMAT.matcher(orderNumber).matches()) {
            throw new AppException(ErrorCode.ORDER_NOT_FOUND);
        }
        Order order = orderRepository.findByOrderNumber(orderNumber)
                .filter(o -> canView(user, o))
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        return buildFullOrderResponse(user, order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getOrdersOfUser(AuthenticatedUser viewer, UUID userId) {
        return orderRepository.findTop50ByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(order -> buildFullOrderResponse(viewer, order))
                .collect(Collectors.toList());
    }

    /** Chủ đơn hoặc admin mới xem được; người khác nhận 404 để không lộ sự tồn tại của đơn (chống IDOR). */
    private static boolean canView(AuthenticatedUser user, Order order) {
        return user.isAdmin() || order.getUserId().equals(user.id());
    }

    // ------------------------------------------------------------------ Hủy đơn

    @Transactional
    public OrderResponse cancelOrder(AuthenticatedUser user, UUID orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .filter(o -> canView(user, o))
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));

        if (!EnumSet.of(OrderStatus.PENDING_PAYMENT, OrderStatus.PAID, OrderStatus.PROCESSING).contains(order.getStatus())) {
            throw new AppException(ErrorCode.ORDER_CANNOT_CANCEL,
                    "Đơn hàng đang ở trạng thái " + order.getStatus() + ", không thể hủy");
        }
        List<SubOrder> subOrders = subOrderRepository.findByOrderId(orderId);
        boolean alreadyInFulfillment = subOrders.stream().anyMatch(s -> !EnumSet.of(
                SubOrderStatus.PENDING, SubOrderStatus.CONFIRMED, SubOrderStatus.CANCELLED).contains(s.getStatus()));
        if (alreadyInFulfillment) {
            throw new AppException(ErrorCode.ORDER_CANNOT_CANCEL, "Đơn hàng đã được đóng gói hoặc bàn giao vận chuyển, không thể hủy");
        }

        cancelAll(order, subOrders, "Đơn " + order.getOrderNumber() + " đã bị hủy, đừng giao hàng.");
        if (!order.getUserId().equals(user.id())) {
            notifications.toCustomer(order.getUserId(), "Đơn " + order.getOrderNumber() + " đã bị sàn hủy.");
        }
        log.info("Đơn {} đã bị hủy bởi user {}", order.getOrderNumber(), user.id());
        return buildFullOrderResponse(user, order);
    }

    private void cancelAll(Order order, List<SubOrder> subOrders, String shopMessage) {
        List<OrderItem> toRelease = new ArrayList<>();
        for (SubOrder subOrder : subOrders) {
            if (subOrder.getStatus() != SubOrderStatus.CANCELLED) {
                toRelease.addAll(orderItemRepository.findBySubOrderId(subOrder.getId()));
                subOrder.setStatus(SubOrderStatus.CANCELLED);
                notifications.toShop(subOrder.getSupplierId(), shopMessage);
            }
        }
        releaseReservations(toRelease);
        order.setStatus(OrderStatus.CANCELLED);
    }

    @Transactional(readOnly = true)
    public List<UUID> findOverdueTransferIds() {
        return orderRepository.findUnpaidTransferIds(Instant.now().minus(transferExpiry));
    }

    /** Kiểm tra lại sau khi khóa: tiền có thể vừa về, hoặc admin vừa gỡ xác nhận nhầm nên hạn được tính lại. */
    @Transactional
    public void expireUnpaidOrder(UUID orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        Instant dueAt = order == null ? null : paymentDueAt(order);
        if (dueAt == null || dueAt.isAfter(Instant.now())) {
            return;
        }
        cancelAll(order, subOrderRepository.findByOrderId(orderId),
                "Đơn " + order.getOrderNumber() + " tự hủy vì khách chưa chuyển khoản, đừng giao hàng.");
        notifications.toCustomer(order.getUserId(), "Đơn " + order.getOrderNumber() + " đã tự hủy vì quá hạn chuyển khoản.");
        log.info("Đơn {} quá hạn chuyển khoản, đã tự hủy", order.getOrderNumber());
    }

    /** @return null nếu đơn không chờ chuyển khoản, hoặc hàng đã giao đi nên không tự hủy được */
    private Instant paymentDueAt(Order order) {
        if (order.getPaymentMethod() != PaymentMethod.BANK_TRANSFER || order.getPaymentStatus() != PaymentStatus.PENDING
                || !EnumSet.of(OrderStatus.PENDING_PAYMENT, OrderStatus.PROCESSING).contains(order.getStatus())) {
            return null;
        }
        Timestamp voidedAt = jdbcTemplate.queryForObject(
                "SELECT MAX((payload->>'voidedAt')::timestamptz) FROM payment_transactions WHERE order_id = ? AND status = 'FAILED'",
                Timestamp.class, order.getId());
        return (voidedAt == null ? order.getCreatedAt() : voidedAt.toInstant()).plus(transferExpiry);
    }

    // ------------------------------------------------------------------ Thanh toán chuyển khoản (admin)

    // shortcut: 200 đơn mới nhất, cần phân trang khi đơn chờ xử lý vượt số này
    @Transactional(readOnly = true)
    public List<OrderResponse> getTransfersToHandle(AuthenticatedUser admin) {
        return orderRepository.findTransfersToHandle().stream()
                .map(order -> buildFullOrderResponse(admin, order))
                .toList();
    }

    @Transactional
    public OrderResponse confirmPayment(AuthenticatedUser admin, UUID orderId, String transactionCode) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        // Đơn đã hủy vẫn xác nhận được: tiền về muộn phải vào mục cần hoàn
        if (order.getPaymentMethod() != PaymentMethod.BANK_TRANSFER || order.getPaymentStatus() != PaymentStatus.PENDING) {
            throw new AppException(ErrorCode.CONFLICT, "Đơn này không còn chờ xác nhận chuyển khoản");
        }
        if (!markPaid(order, transactionCode, admin.id().toString())) {
            throw new AppException(ErrorCode.CONFLICT, "Mã giao dịch này đã dùng để xác nhận một đơn khác");
        }
        return buildFullOrderResponse(admin, order);
    }

    /**
     * Tiền vào do ngân hàng báo: chỉ tự xác nhận khi nội dung có mã đơn và đúng số tiền.
     * Không khớp thì bỏ qua, đơn vẫn nằm trong danh sách chờ để admin đối chiếu tay.
     */
    @Transactional
    public void receiveBankTransfer(String memo, BigDecimal amount, String transactionCode) {
        Matcher matcher = ORDER_NUMBER_IN_MEMO.matcher(memo.toUpperCase(Locale.ROOT));
        Order order = matcher.find()
                ? orderRepository.findByOrderNumberForUpdate("ORD-" + matcher.group(1) + "-" + matcher.group(2)).orElse(null)
                : null;
        // Đơn đã hủy vẫn ghi nhận: tiền đã về nên phải hiện ở mục cần hoàn
        if (order == null || order.getPaymentMethod() != PaymentMethod.BANK_TRANSFER
                || order.getPaymentStatus() != PaymentStatus.PENDING || order.getFinalAmount().compareTo(amount) != 0) {
            log.warn("Giao dịch ngân hàng {} ({} VND) không khớp đơn nào đang chờ, cần đối chiếu tay (đơn: {})",
                    transactionCode, amount, order == null ? "không tìm thấy" : order.getOrderNumber());
            return;
        }
        if (!markPaid(order, transactionCode, "SEPAY")) {
            log.warn("Giao dịch ngân hàng {} đã được ghi nhận trước đó, bỏ qua", transactionCode);
        }
    }

    /** @return false nếu mã giao dịch đã dùng: một lần chuyển tiền không trả được cho hai đơn */
    private boolean markPaid(Order order, String transactionCode, String confirmedBy) {
        int inserted = jdbcTemplate.update("""
                INSERT INTO payment_transactions (order_id, transaction_code, provider, amount, status, payload, paid_at)
                VALUES (?, ?, 'BANK_TRANSFER', ?, 'SUCCESS', jsonb_build_object('confirmedBy', ?::text), CURRENT_TIMESTAMP)
                ON CONFLICT (transaction_code) DO NOTHING
                """, order.getId(), transactionCode.toUpperCase(Locale.ROOT), order.getFinalAmount(), confirmedBy);
        if (inserted == 0) {
            return false;
        }
        order.setPaymentStatus(PaymentStatus.SUCCESS);
        if (order.getStatus() == OrderStatus.PENDING_PAYMENT) {
            order.setStatus(OrderStatus.PAID);
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            notifications.toCustomer(order.getUserId(), "Đã nhận tiền của đơn " + order.getOrderNumber() + " sau khi đơn bị hủy, sàn sẽ hoàn lại cho bạn.");
        } else {
            notifications.toCustomer(order.getUserId(), "Đã nhận tiền chuyển khoản của đơn " + order.getOrderNumber() + ".");
            subOrderRepository.findByOrderId(order.getId()).stream().filter(s -> s.getStatus() != SubOrderStatus.CANCELLED)
                    .forEach(s -> notifications.toShop(s.getSupplierId(), "Đơn " + order.getOrderNumber() + " đã nhận tiền, có thể giao hàng."));
        }
        log.info("Đơn {} đã nhận chuyển khoản, xác nhận bởi {}", order.getOrderNumber(), confirmedBy);
        return true;
    }

    // shortcut: chỉ 50 xác nhận gần nhất, cần tìm theo mã đơn khi admin phải sửa đơn cũ hơn
    @Transactional(readOnly = true)
    public List<OrderResponse> getConfirmedTransfers(AuthenticatedUser admin) {
        Map<UUID, String> codes = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT order_id, transaction_code FROM payment_transactions
                WHERE provider = 'BANK_TRANSFER' AND status = 'SUCCESS' ORDER BY paid_at DESC LIMIT 50
                """, rs -> {
            codes.put(rs.getObject("order_id", UUID.class), rs.getString("transaction_code"));
        });
        Map<UUID, Order> orders = orderRepository.findAllById(codes.keySet()).stream()
                .collect(Collectors.toMap(Order::getId, o -> o));
        return codes.entrySet().stream().map(entry -> {
            OrderResponse response = buildFullOrderResponse(admin, orders.get(entry.getKey()));
            response.setBankTransactionCode(entry.getValue());
            return response;
        }).toList();
    }

    /** Gỡ xác nhận nhầm: đơn về lại chờ tiền, mã giao dịch được trả ra để dùng cho đúng đơn. */
    @Transactional
    public OrderResponse voidPayment(AuthenticatedUser admin, UUID orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        if (order.getPaymentMethod() != PaymentMethod.BANK_TRANSFER || order.getPaymentStatus() != PaymentStatus.SUCCESS) {
            throw new AppException(ErrorCode.CONFLICT, "Đơn này chưa được xác nhận chuyển khoản");
        }
        if (Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM payment_transactions WHERE order_id = ? AND status = 'REFUNDED')", Boolean.class, orderId))) {
            throw new AppException(ErrorCode.CONFLICT, "Đơn này đã hoàn tiền cho khách, không gỡ xác nhận được");
        }
        jdbcTemplate.update("""
                UPDATE payment_transactions
                SET status = 'FAILED', transaction_code = 'VOID-' || id,
                    payload = COALESCE(payload, '{}'::jsonb) || jsonb_build_object(
                        'voidedCode', transaction_code, 'voidedBy', ?::text, 'voidedAt', CURRENT_TIMESTAMP)
                WHERE order_id = ? AND status = 'SUCCESS'
                """, admin.id().toString(), orderId);
        order.setPaymentStatus(PaymentStatus.PENDING);
        if (order.getStatus() == OrderStatus.PAID) {
            order.setStatus(OrderStatus.PENDING_PAYMENT);
        }
        if (order.getStatus() != OrderStatus.CANCELLED) {
            notifications.toCustomer(order.getUserId(), "Đơn " + order.getOrderNumber() + " chưa nhận được tiền, xác nhận trước đó là nhầm.");
            subOrderRepository.findByOrderId(orderId).stream().filter(s -> s.getStatus() != SubOrderStatus.CANCELLED)
                    .forEach(s -> notifications.toShop(s.getSupplierId(), "Đơn " + order.getOrderNumber() + " chưa nhận được tiền, xác nhận trước đó là nhầm."));
        }
        log.info("Đơn {} bị gỡ xác nhận chuyển khoản bởi {}", order.getOrderNumber(), admin.id());
        return buildFullOrderResponse(admin, order);
    }

    /** Ghi nhận đã trả lại tiền cho phần bị hủy (một shop hoặc cả đơn) sau khi khách chuyển khoản. */
    @Transactional
    public OrderResponse confirmRefund(AuthenticatedUser admin, UUID orderId, BigDecimal amount) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        BigDecimal due = order.getPaymentMethod() == PaymentMethod.BANK_TRANSFER && order.getPaymentStatus() == PaymentStatus.SUCCESS
                ? refundDue(order, subOrderRepository.findByOrderId(orderId), refundedAmount(orderId))
                : BigDecimal.ZERO;
        if (due.signum() <= 0) {
            throw new AppException(ErrorCode.CONFLICT, "Đơn này không cần hoàn tiền");
        }
        if (due.compareTo(amount) != 0) {
            throw new AppException(ErrorCode.CONFLICT, "Số tiền cần hoàn vừa thay đổi, hãy tải lại rồi kiểm tra");
        }
        jdbcTemplate.update("""
                INSERT INTO payment_transactions (order_id, transaction_code, provider, amount, status, payload, paid_at)
                VALUES (?, ?, 'BANK_TRANSFER', ?, 'REFUNDED', jsonb_build_object('refundedBy', ?::text), CURRENT_TIMESTAMP)
                """, orderId, "REFUND-" + UUID.randomUUID(), due, admin.id().toString());
        if (order.getStatus() == OrderStatus.CANCELLED) {
            order.setPaymentStatus(PaymentStatus.REFUNDED);
        }
        notifications.toCustomer(order.getUserId(), "Đã hoàn " + vnd(due) + " cho phần bị hủy của đơn " + order.getOrderNumber() + ".");
        log.info("Đơn {} đã hoàn {} VND, ghi nhận bởi {}", order.getOrderNumber(), due, admin.id());
        return buildFullOrderResponse(admin, order);
    }

    /** Tiền đã hoàn cho phần bị hủy; tiền bồi thường khiếu nại tính riêng ở {@link WarrantyClaimService}. */
    private BigDecimal refundedAmount(UUID orderId) {
        return jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM payment_transactions
                WHERE order_id = ? AND status = 'REFUNDED' AND payload->>'claimId' IS NULL
                """,
                BigDecimal.class, orderId);
    }

    /** Tiền hàng và phí ship của các đơn con bị hủy, trừ phần đã hoàn. Hủy cả đơn thì hoàn đúng số khách đã trả. */
    private static BigDecimal refundDue(Order order, List<SubOrder> subOrders, BigDecimal refunded) {
        BigDecimal cancelled = order.getStatus() == OrderStatus.CANCELLED ? order.getFinalAmount()
                : subOrders.stream().filter(s -> s.getStatus() == SubOrderStatus.CANCELLED)
                        .map(s -> s.getSubtotal().add(s.getShippingFee())).reduce(BigDecimal.ZERO, BigDecimal::add);
        return cancelled.subtract(refunded);
    }

    // ------------------------------------------------------------------ Đơn con (nhà cung cấp)

    @Transactional(readOnly = true)
    public List<SubOrderResponse> getSubOrdersForSupplier(AuthenticatedUser user, UUID supplierId, SubOrderStatus status) {
        UUID effectiveSupplierId = resolveSupplierScope(user, supplierId);
        List<SubOrder> subOrders = status != null
                ? subOrderRepository.findBySupplierIdAndStatusOrderByCreatedAtDesc(effectiveSupplierId, status)
                : subOrderRepository.findBySupplierIdOrderByCreatedAtDesc(effectiveSupplierId);
        Map<UUID, String> storeNames = supplierAccess.storeNames(List.of(effectiveSupplierId));
        return subOrders.stream().map(subOrder -> {
            Order order = orderRepository.findById(subOrder.getOrderId()).orElse(null);
            return fulfillmentView(subOrder, order, storeNames);
        }).collect(Collectors.toList());
    }

    @Transactional
    public SubOrderResponse updateSubOrderStatus(AuthenticatedUser user, UUID subOrderId, SubOrderStatus target) {
        UUID orderId = subOrderRepository.findOrderIdById(subOrderId)
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy đơn hàng con"));

        // Khóa theo thứ tự cố định (đơn cha trước, đơn con sau) để tránh deadlock với luồng hủy đơn
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.ORDER_NOT_FOUND));
        SubOrder subOrder = subOrderRepository.findByIdForUpdate(subOrderId)
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy đơn hàng con"));
        assertCanManage(user, subOrder.getSupplierId());

        SubOrderStatus current = subOrder.getStatus();
        if (order.getStatus() == OrderStatus.CANCELLED || !isTransitionAllowed(current, target, user.isAdmin())) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION,
                    "Không thể chuyển đơn hàng con từ " + current + " sang " + target);
        }

        if (target == SubOrderStatus.SHIPPING && order.getPaymentMethod() != PaymentMethod.COD
                && order.getPaymentStatus() != PaymentStatus.SUCCESS) {
            throw new AppException(ErrorCode.INVALID_STATUS_TRANSITION,
                    "Đơn chuyển khoản chưa được xác nhận đã nhận tiền, chưa thể giao hàng");
        }

        List<OrderItem> items = orderItemRepository.findBySubOrderId(subOrder.getId());
        if (target == SubOrderStatus.CANCELLED) {
            // Đang giao thì hàng đã xuất kho: shop tự nhập lại số hàng còn bán được
            if (current != SubOrderStatus.SHIPPING) {
                releaseReservations(items);
            }
        } else if (target == SubOrderStatus.SHIPPING) {
            for (OrderItem item : inStockLockOrder(items)) {
                if (item.getWarehouseId() != null) {
                    inventoryAllocator.shipReserved(item.getWarehouseId(), item.getProductVariantId(), item.getQuantity(),
                            order.getId(), user.id(), "Xuất kho giao đơn " + order.getOrderNumber());
                }
            }
        }

        subOrder.setStatus(target);
        if (target == SubOrderStatus.DELIVERED) {
            subOrder.setDeliveredAt(Instant.now());
        }
        recomputeOrderStatus(order);
        String storeName = supplierAccess.storeNames(List.of(subOrder.getSupplierId())).get(subOrder.getSupplierId());
        boolean cancelledByPlatform = target == SubOrderStatus.CANCELLED && user.isAdmin();
        if (cancelledByPlatform) {
            notifications.toShop(subOrder.getSupplierId(), "Sàn đã hủy đơn " + order.getOrderNumber()
                    + (current == SubOrderStatus.SHIPPING ? ". Hàng về tới nơi thì nhập lại kho." : ", đừng giao hàng."));
        }
        String news = switch (target) {
            case SHIPPING -> " đang giao đơn ";
            case DELIVERED -> " đã giao đơn ";
            case CANCELLED -> " đã hủy phần hàng của mình trong đơn ";
            default -> null;
        };
        if (news != null) {
            notifications.toCustomer(order.getUserId(), cancelledByPlatform
                    ? "Sàn đã hủy phần hàng của " + storeName + " trong đơn " + order.getOrderNumber() + "."
                    : storeName + news + order.getOrderNumber() + "."
                    + (target == SubOrderStatus.DELIVERED ? " Kiểm tra ngay, cá chết phải báo trong thời hạn khiếu nại." : ""));
        }
        log.info("Đơn con {} ({}) chuyển {} -> {} bởi {}", subOrderId, order.getOrderNumber(), current, target, user.id());
        return fulfillmentView(subOrder, order, supplierAccess.storeNames(List.of(subOrder.getSupplierId())));
    }

    private UUID resolveSupplierScope(AuthenticatedUser user, UUID requestedSupplierId) {
        if (user.isAdmin()) {
            if (requestedSupplierId == null) {
                throw new AppException(ErrorCode.BAD_REQUEST, "Thiếu supplierId");
            }
            return requestedSupplierId;
        }
        UUID own = supplierAccess.findActiveSupplierIdByUser(user.id())
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED, "Bạn không phải nhà cung cấp đang hoạt động"));
        if (requestedSupplierId != null && !requestedSupplierId.equals(own)) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        return own;
    }

    private void assertCanManage(AuthenticatedUser user, UUID supplierId) {
        if (user.isAdmin()) {
            return;
        }
        UUID own = supplierAccess.findActiveSupplierIdByUser(user.id()).orElse(null);
        if (own == null || !own.equals(supplierId)) {
            // Giống hệt đơn không tồn tại, để không lộ đơn của shop khác
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy đơn hàng con");
        }
    }

    private static boolean isTransitionAllowed(SubOrderStatus from, SubOrderStatus to, boolean admin) {
        if (SUPPLIER_TRANSITIONS.getOrDefault(from, Set.of()).contains(to)) {
            return true;
        }
        return admin && ADMIN_EXTRA_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    private void recomputeOrderStatus(Order order) {
        List<SubOrderStatus> active = subOrderRepository.findByOrderId(order.getId()).stream()
                .map(SubOrder::getStatus)
                .filter(s -> s != SubOrderStatus.CANCELLED)
                .toList();
        Set<SubOrderStatus> delivered = EnumSet.of(SubOrderStatus.DELIVERED, SubOrderStatus.COMPLETED, SubOrderStatus.DISPUTED);
        OrderStatus next;
        if (active.isEmpty()) {
            next = OrderStatus.CANCELLED;
        } else if (active.stream().allMatch(s -> s == SubOrderStatus.COMPLETED)) {
            next = OrderStatus.COMPLETED;
        } else if (active.stream().allMatch(delivered::contains)) {
            next = OrderStatus.DELIVERED;
        } else if (active.stream().anyMatch(s -> s == SubOrderStatus.SHIPPING || delivered.contains(s))) {
            next = OrderStatus.SHIPPED;
        } else if (active.stream().anyMatch(s -> s == SubOrderStatus.CONFIRMED || s == SubOrderStatus.PACKING)) {
            next = OrderStatus.PROCESSING;
        } else {
            // Mọi shop còn lại đều chưa xác nhận: không giữ SHIPPED/PROCESSING của phần vừa bị hủy
            next = order.getPaymentStatus() == PaymentStatus.SUCCESS ? OrderStatus.PAID : OrderStatus.PENDING_PAYMENT;
        }
        order.setStatus(next);
        // COD: tiền được thu khi giao, nên giao xong toàn bộ là đã thanh toán
        if (order.getPaymentMethod() == PaymentMethod.COD && order.getPaymentStatus() == PaymentStatus.PENDING
                && (next == OrderStatus.DELIVERED || next == OrderStatus.COMPLETED)) {
            order.setPaymentStatus(PaymentStatus.SUCCESS);
        }
    }

    /** Cùng thứ tự khóa kho với checkout. */
    private static List<OrderItem> inStockLockOrder(List<OrderItem> items) {
        return items.stream().sorted(Comparator.comparing(OrderItem::getProductVariantId)).toList();
    }

    private void releaseReservations(List<OrderItem> items) {
        for (OrderItem item : inStockLockOrder(items)) {
            if (item.getWarehouseId() != null) {
                inventoryAllocator.release(item.getWarehouseId(), item.getProductVariantId(), item.getQuantity());
            }
        }
    }

    // ------------------------------------------------------------------ Mapping

    private OrderResponse buildFullOrderResponse(AuthenticatedUser viewer, Order order) {
        List<SubOrder> subOrders = subOrderRepository.findByOrderId(order.getId());
        Map<UUID, String> storeNames = supplierAccess.storeNames(subOrders.stream().map(SubOrder::getSupplierId).toList());
        List<SubOrderResponse> subOrderResponses = subOrders.stream().map(subOrder -> {
            SubOrderResponse response = SubOrderResponse.fromEntity(subOrder, itemsOf(subOrder));
            response.setStoreName(storeNames.get(subOrder.getSupplierId()));
            if (viewer.isAdmin()) {
                addPayout(response, subOrder);
            }
            return response;
        }).collect(Collectors.toList());
        OrderResponse response = OrderResponse.fromEntity(order, subOrderResponses);
        response.setPaymentDueAt(paymentDueAt(order));
        boolean paidByTransfer = order.getPaymentMethod() == PaymentMethod.BANK_TRANSFER
                && order.getPaymentStatus() != PaymentStatus.PENDING;
        if (paidByTransfer && subOrders.stream().anyMatch(s -> s.getStatus() == SubOrderStatus.CANCELLED)) {
            BigDecimal refunded = refundedAmount(order.getId());
            response.setRefundedAmount(refunded);
            response.setRefundDue(refundDue(order, subOrders, refunded));
        }
        return response;
    }

    private SubOrderResponse fulfillmentView(SubOrder subOrder, Order order, Map<UUID, String> storeNames) {
        SubOrderResponse response = SubOrderResponse.fromEntity(subOrder, itemsOf(subOrder));
        response.setStoreName(storeNames.get(subOrder.getSupplierId()));
        addPayout(response, subOrder);
        if (order != null) {
            response.setOrderNumber(order.getOrderNumber());
            response.setShippingAddress(order.getShippingAddress());
            response.setCustomerNotes(order.getCustomerNotes());
            response.setPaymentMethod(order.getPaymentMethod());
            response.setPaymentStatus(order.getPaymentStatus());
        }
        return response;
    }

    static String vnd(BigDecimal amount) {
        return String.format(Locale.GERMANY, "%,.0f₫", amount);
    }

    private static void addPayout(SubOrderResponse response, SubOrder subOrder) {
        response.setCommissionAmount(subOrder.getCommissionAmount());
        response.setPayoutAmount(subOrder.getPayoutAmount());
    }

    private List<OrderItemResponse> itemsOf(SubOrder subOrder) {
        return orderItemRepository.findBySubOrderId(subOrder.getId()).stream()
                .map(OrderItemResponse::fromEntity)
                .collect(Collectors.toList());
    }

    private String toShippingJson(CheckoutRequest.ShippingAddressRequest address) {
        Map<String, String> json = new LinkedHashMap<>();
        json.put("recipientName", address.getRecipientName().trim());
        json.put("phone", address.getPhone().trim());
        json.put("addressLine", address.getAddressLine().trim());
        putIfPresent(json, "ward", address.getWard());
        putIfPresent(json, "district", address.getDistrict());
        putIfPresent(json, "city", address.getCity());
        try {
            return objectMapper.writeValueAsString(json);
        } catch (JsonProcessingException e) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Địa chỉ giao hàng không hợp lệ");
        }
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        String trimmed = trimToNull(value);
        if (trimmed != null) {
            map.put(key, trimmed);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String generateOrderNumber() {
        String datePrefix = LocalDate.now(VN_ZONE).format(DateTimeFormatter.BASIC_ISO_DATE);
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder code = new StringBuilder(8);
            for (int i = 0; i < 8; i++) {
                code.append(ORDER_CODE_ALPHABET[RANDOM.nextInt(ORDER_CODE_ALPHABET.length)]);
            }
            String candidate = "ORD-" + datePrefix + "-" + code;
            if (!orderRepository.existsByOrderNumber(candidate)) {
                return candidate;
            }
        }
        throw new AppException(ErrorCode.CONFLICT, "Không thể tạo mã đơn hàng, vui lòng thử lại");
    }
}
