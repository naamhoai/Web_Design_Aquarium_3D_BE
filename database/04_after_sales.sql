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
