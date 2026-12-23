-- Đảm bảo psql đọc đúng tiếng Việt dù chạy từ PowerShell/CMD với code page khác
SET client_encoding = 'UTF8';

-- ==============================================================================
-- MIGRATION 04: SAU BÁN HÀNG
-- Chạy SAU 03_security_and_configurator.sql. An toàn khi chạy nhiều lần (idempotent).
-- ==============================================================================

-- 1. Lúc giao xong, để tính hạn khiếu nại. Đơn giao trước migration lấy lần cập nhật cuối.
DO $$ BEGIN
    ALTER TABLE sub_orders ADD COLUMN delivered_at TIMESTAMPTZ;
    UPDATE sub_orders SET delivered_at = updated_at WHERE status IN ('DELIVERED', 'COMPLETED', 'DISPUTED');
EXCEPTION
    WHEN duplicate_column THEN null;
END $$;

-- 2. Mỗi khách chỉ có một đánh giá cho mỗi shop, đánh giá lại là sửa bài cũ
CREATE UNIQUE INDEX IF NOT EXISTS uq_supplier_reviews_supplier_user ON supplier_reviews(supplier_id, user_id);
CREATE INDEX IF NOT EXISTS idx_product_reviews_product ON product_reviews(product_id, created_at DESC);

-- 3. Thông báo trong web cho khách và shop
CREATE TABLE IF NOT EXISTS notifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    message VARCHAR(500) NOT NULL,
    for_shop BOOLEAN NOT NULL DEFAULT FALSE,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_notifications_user ON notifications(user_id, created_at DESC);
