# Web_Design_Aquarium_3D_BE

**Aquarium E-Commerce Platform with Inventory Management and 3D Aquarium Configurator**

Backend microservices (Spring Boot 3.3 / Java 21) cho sàn thương mại điện tử bể cá thủy sinh AquaRealm.

| Service | Cổng | Chức năng |
|---|---|---|
| `gateway-service` | 8080 | Cổng vào duy nhất: định tuyến, CORS, giới hạn tần suất, giới hạn kích thước request |
| `identity-service` | 8081 | Đăng ký / đăng nhập, JWT, refresh token xoay vòng, chống dò mật khẩu |
| `supplier-service` | 8082 | Nhà cung cấp, kho / showroom, duyệt gian hàng (admin) |
| `catalog-service` | 8083 | Danh mục, sản phẩm, biến thể: xem công khai, shop thêm / sửa / ngừng bán hàng của mình |
| `aquarium-3d-service` | 8084 | BOM bóc tách 6 tầng, kiểm tra tương thích sinh học, bản vẽ 3D |
| `inventory-service` | 8085 | Tồn kho đa kho, cách ly kiểm dịch, ghi nhận hao hụt |
| `order-service` | 8086 | Giỏ hàng, đặt hàng (tách đơn theo nhà cung cấp), xử lý đơn con, admin xác nhận chuyển khoản và hoàn tiền |
| `common-core` | – | Thư viện dùng chung: `ApiResponse`, xử lý lỗi, **bảo mật JWT** |

## Chạy trên máy dev

1. Tạo database `aquarium_db` và chạy lần lượt `database/01_schema.sql`, `02_seed_data.sql`, `03_security_and_configurator.sql`, `04_after_sales.sql` (xem [database/README.md](database/README.md)).
   DB đã có từ phiên bản cũ: **chỉ cần chạy `03_security_and_configurator.sql` rồi `04_after_sales.sql`** (chạy lại nhiều lần được).
2. Sao chép `.env.example` thành `.env`, điền `POSTGRES_PASSWORD` và `JWT_SECRET`.
   Cổng 8080 đã bị chiếm thì đổi `GATEWAY_PORT`, và đổi `VITE_API_BASE_URL` trong `.env` của frontend cho khớp.
3. Clone repo frontend nằm cạnh repo này và chạy `npm install` trong đó.
4. Khởi động từ thư mục repo này:
   - `.\start_dev.ps1`: chạy nhanh từ file JAR, log nằm trong `logs/`. Thêm `-Build` khi vừa sửa code Java, `-NoFe` để bỏ qua frontend.
   - `start_dev.bat`: chạy bằng Maven, mỗi service một cửa sổ.
   - `stop_dev.bat`: dừng toàn bộ.

Tài khoản mẫu (chỉ dev, mật khẩu `Dev@123456`): `customer_nam@gmail.com`, `supplier_hanoi@aquarium3d.vn`,
`supplier_hcm@aquarium3d.vn`, `admin@aquarium3d.vn`, `tech_dung@aquarium3d.vn`.
**Đổi mật khẩu hoặc xóa các tài khoản này trước khi triển khai thật.**

## Mô hình bảo mật

- **Xác thực**: access token JWT (HS256, 15 phút) do identity-service phát hành; **mọi** service tự xác minh
  chữ ký, issuer, audience và loại token (không tin header do client gửi).
  Refresh token là chuỗi ngẫu nhiên 256-bit trong **cookie HttpOnly + Secure + SameSite=Strict**, DB chỉ lưu
  giá trị băm SHA-256; mỗi lần làm mới sẽ xoay vòng token, dùng lại token cũ ⇒ thu hồi toàn bộ phiên.
- **Phân quyền (deny-by-default)**: endpoint nào không khai báo trong `aquarium.security.public-endpoints`
  đều yêu cầu đăng nhập. Người dùng lấy từ JWT, không nhận `userId` từ client; kiểm tra quyền sở hữu ở mọi
  thao tác (đơn hàng, giỏ hàng, bản vẽ, kho, gian hàng) — người khác nhận 404 để không lộ dữ liệu.
  Duyệt nhà cung cấp / hoa hồng / hoàn tất đơn / xác nhận chuyển khoản / gỡ xác nhận / hoàn tiền: chỉ `ADMIN`.
  Webhook SePay không dùng JWT mà xác thực bằng chữ ký HMAC trên nội dung gốc, từ chối request cũ quá 5 phút.
- **Toàn vẹn giá**: giá, phí ship, giảm giá luôn do server tính theo SKU; tồn kho được giữ bằng câu lệnh
  UPDATE có điều kiện / khóa dòng nên không bán vượt tồn khi đặt hàng đồng thời.
- **Chống lạm dụng**: gateway giới hạn 300 request/phút/IP (20/phút cho đăng nhập/đăng ký/làm mới token),
  identity khóa email 15 phút sau 5 lần sai mật khẩu; giới hạn kích thước body ở gateway và từng service.
- **Mật khẩu**: BCrypt cost 12, tối thiểu 8 ký tự gồm chữ và số; so khớp với hash giả khi email không tồn tại
  để không lộ email nào đã đăng ký.
- **Cấu hình**: không còn secret mặc định trong mã nguồn — thiếu `POSTGRES_PASSWORD` / `JWT_SECRET` thì
  service không khởi động. Các service chỉ lắng nghe trên `127.0.0.1` (đi qua gateway); Swagger tắt mặc định.
- **Lỗi**: không trả thông điệp nội bộ (SQL, stack trace) về client; JSON sai định dạng ⇒ 400, không phải 500.
- **Header**: `X-Content-Type-Options`, `X-Frame-Options: DENY`, `Referrer-Policy`, CSP cho `/api/**`.

### Kiểm thử hồi quy bảo mật
`tests/security_smoke_test.py` (Python 3, không cần thư viện ngoài) kiểm tra ~155 điểm: CORS, cookie refresh,
xoay vòng/thu hồi token, IDOR đơn hàng, giá tính phía server, chống bán vượt tồn, phân quyền nhà cung cấp/kho,
khóa đăng nhập, rate-limit... Chạy sau mỗi lần sửa backend — **chỉ trên database thử nghiệm** vì script tạo dữ liệu thật:

```bash
python tests/security_smoke_test.py
```

Cần database vừa tạo mới (chạy lại trên database cũ sẽ báo lỗi ở vài mục đếm tồn kho).
Đặt `SEPAY_WEBHOOK_SECRET` giống order-service để kiểm tra cả phần tự xác nhận chuyển khoản.

### Tự xác nhận chuyển khoản (SePay)
Mặc định tắt, admin xác nhận bằng tay. Để bật:
1. Tạo webhook trên SePay trỏ tới `https://<tên miền>/api/v1/orders/payments/sepay-webhook`, kiểu dữ liệu JSON,
   xác thực **HMAC-SHA256**. SePay không gọi được vào `localhost`.
2. Chép Secret Key vào `SEPAY_WEBHOOK_SECRET` trong `.env` rồi khởi động lại order-service.

Đơn chỉ được tự xác nhận khi nội dung chuyển khoản có mã đơn và **đúng số tiền**. Giao dịch không khớp được ghi vào
log của order-service và để admin đối chiếu tay. Hoàn tiền luôn do admin tự chuyển rồi ghi nhận.

### Tự hủy đơn chuyển khoản quá hạn
Đơn chuyển khoản chưa có tiền sau `ORDER_TRANSFER_EXPIRY` (mặc định 24 giờ) sẽ tự hủy và trả hàng về kho.
Tiền về muộn thì SePay hoặc admin vẫn ghi nhận được, đơn chuyển sang mục cần hoàn tiền.

### Hủy đơn đang đóng gói hoặc đang giao
Khách và shop không tự hủy được từ lúc đóng gói. Khi shop không giao được (ví dụ cá chết) hoặc khách không nhận hàng,
admin vào trang Xác nhận thanh toán, nhập mã đơn ở mục "Hủy đơn đang xử lý" rồi hủy phần của shop đó.
Đơn chuyển khoản đã trả tiền sẽ sang mục cần hoàn. Hủy lúc đang giao **không** tự cộng lại kho, shop nhập lại khi hàng về.

### Việc cần làm khi triển khai thật
- Đặt gateway sau reverse proxy HTTPS (nginx/Caddy), cho proxy thêm `X-Forwarded-For` (nginx: `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`)
  và **bắt buộc** đặt `RATE_LIMIT_TRUST_XFF=true`. Thiếu bước này mọi khách bị tính chung một IP, vài người nhập sai mật khẩu là cả site bị khóa đăng nhập.
- Đổi mật khẩu PostgreSQL (mật khẩu mặc định cũ từng nằm trong lịch sử git) và dùng `JWT_SECRET` riêng cho từng môi trường.
- Chạy nhiều instance: chuyển bộ đếm rate-limit / khóa đăng nhập sang Redis.

## Cấu trúc thư mục

Hai repo được clone nằm cạnh nhau trong cùng một thư mục:

```text
Web_Design_Aquarium/
├── Web_Design_Aquarium_3D_FE/     # Frontend React 19 + Vite + React Three Fiber
└── Web_Design_Aquarium_3D_BE/     # Repo này
    ├── services/                  # 7 service Spring Boot + common-core (Maven multi-module)
    ├── database/                  # 01_schema.sql, 02_seed_data.sql, 03_security_and_configurator.sql, 04_after_sales.sql
    ├── tests/                     # security_smoke_test.py
    ├── docs/                      # use-cases.xlsx
    ├── docker-compose.yml         # Hạ tầng tùy chọn: PostgreSQL, Redis, Kafka, MinIO
    ├── .env.example               # Biến môi trường mẫu
    ├── start_dev.ps1              # Chạy nhanh từ file JAR, ghi log vào logs/
    ├── start_dev.bat              # Chạy từng service bằng Maven, mỗi service một cửa sổ
    └── stop_dev.bat               # Dừng các tiến trình của dự án
```

## Ranh giới dịch vụ và quyền sở hữu bảng

Mỗi service quản lý độc lập nghiệp vụ của mình (Database-per-Service pattern trong logical schema):

| Service | Cổng Port | Trách nhiệm nghiệp vụ (Domain Scope) | Bảng Dữ Liệu Sở Hữu (Table Ownership) |
| :--- | :---: | :--- | :--- |
| **`gateway-service`** | `8080` | Định tuyến ngược (Reverse proxy), CORS, Rate Limit, Token Relay | *Không sở hữu bảng (Stateless)* |
| **`identity-service`** | `8081` | Đăng ký, đăng nhập, JWT, mã hóa mật khẩu, sổ địa chỉ | `users`, `roles`, `user_addresses`, `refresh_tokens` |
| **`supplier-service`** | `8082` | Hồ sơ shop, kho đa điểm (Showroom HN/HCM, Trại cá), ví tiền shop | `suppliers`, `warehouses`, `supplier_staff`, `supplier_wallets`, `wallet_transactions`, `payout_requests` |
| **`catalog-service`** | `8083` | Cây danh mục, sản phẩm, biến thể SKU, thư viện ảnh | `categories`, `products`, `product_variants`, `product_images` |
| **`aquarium-3d-service`** | `8084` | **Lõi 3D**: Bóc tách 6 tầng BOM, file GLB, tương thích sinh học cá, lưu phối cảnh | `product_boms`, `assets_3d`, `user_designs`, `biological_rules`, `species_compatibilities` |
| **`inventory-service`** | `8085` | Tồn kho theo từng showroom, trừ kho, cách ly cá nhập, nhật ký cá chết | `inventory_items`, `inventory_movements`, `livestock_quarantines`, `mortality_logs` |
| **`order-service`** | `8086` | Giỏ hàng, đơn hàng cha, **tách đơn theo từng shop**, shipper 2H, thợ lắp ráp | `carts`, `cart_items`, `orders`, `sub_orders`, `order_items`, `order_shipments`, `order_technician_services`; tạm giữ thêm `payment_transactions`, `warranty_claims`, `product_reviews`, `supplier_reviews`, `notifications` cho tới khi tách service riêng |
| **`payment-service`** *(dự kiến)* | `8087` | Cổng VNPAY/MoMo/COD, **giữ tiền ký quỹ Escrow** bảo vệ khách mua cá | `payment_transactions`, `escrow_wallets` |
| **`warranty-service`** *(dự kiến)* | `8088` | **Bảo hành cá chết mở bọc DOA 2H**, bảo hành bể rò rỉ 5 năm, đánh giá sao | `product_reviews`, `supplier_reviews`, `warranty_claims`, `disputes` |
| **`notification-service`** *(dự kiến)* | `8089` | Thông báo đơn hàng, còi báo DOA, WebSocket cập nhật trạng thái | *Lưu trữ tạm Redis / In-memory* |
| **`System Config`** | - | Cấu hình sàn chung & Nhật ký kiểm toán | `system_settings`, `audit_logs` |

## Giao tiếp giữa các service (thiết kế dự kiến)

> Sơ đồ dưới đây là thiết kế mục tiêu. Mã nguồn hiện tại chưa dùng Kafka và chưa có payment, warranty, notification service.

```mermaid
sequenceDiagram
    autonumber
    actor Customer as Khách Hàng
    participant Gateway as API Gateway
    participant OrderSvc as Order Service
    participant InventorySvc as Inventory Service
    participant PaymentSvc as Payment Service
    participant Kafka as Apache Kafka
    participant SupplierSvc as Supplier Service
    participant WarrantySvc as Warranty / DOA Service
    participant NotifSvc as Notification Service

    Customer->>Gateway: POST /api/v1/orders (Đặt mua bể cá 6 tầng)
    Gateway->>OrderSvc: Route request
    OrderSvc->>InventorySvc: [REST Feign] Kiểm tra tồn kho tại Showroom gần nhất
    InventorySvc-->>OrderSvc: Còn hàng (Stock Available)
    OrderSvc->>OrderSvc: Tạo Master Order & Tự động tách Sub-Orders theo Shop
    OrderSvc->>Kafka: [Event] order-created-topic
    OrderSvc-->>Customer: Trả về mã đơn hàng & link thanh toán VNPAY

    par Event Processing
        Kafka->>InventorySvc: [Consumer] Khóa tạm giữ tồn kho (Reserve Stock)
        Kafka->>NotifSvc: [Consumer] Gửi email/thông báo xác nhận đơn
    end

    Customer->>PaymentSvc: Thanh toán thành công qua VNPAY
    PaymentSvc->>Kafka: [Event] payment-succeeded-topic
    
    par Post-Payment Actions
        Kafka->>OrderSvc: Cập nhật trạng thái PAID
        Kafka->>PaymentSvc: Nạp tiền vào Ký Quỹ (Escrow Holding)
        Kafka->>SupplierSvc: Báo Showroom đóng gói và gọi Shipper 2H có bình oxy
    end

    Note over Customer,WarrantySvc: Khi Shipper giao cá sống thành công đến nhà:
    Kafka->>WarrantySvc: [Event] shipment-delivered-topic -> Kích hoạt đếm ngược 2H DOA!
```

### Chi Tiết Các Kafka Topics Trọng Yếu:
1. `order-created-topic`: Bắn khi khách chốt đơn. Payload: `{ orderId, userId, items: [{ sku, quantity, warehouseId }] }`.
2. `payment-succeeded-topic`: Bắn khi VNPAY/MoMo phản hồi IPN thành công.
3. `order-split-topic`: Bắn danh sách các sub-order đến từng nhà cung cấp.
4. `shipment-delivered-topic`: Kích hoạt bộ hẹn giờ đếm ngược 2 tiếng cho chính sách bảo hành cá sống DOA.
5. `doa-claim-submitted-topic`: Khách gửi video unbox cá chết -> Báo cho Admin & Chủ shop duyệt bồi hoàn.
6. `escrow-released-topic`: Quá hạn DOA hoặc khách bấm xác nhận cá sống khỏe -> Giải ngân tiền ký quỹ về ví shop.

## Phân định trách nhiệm 3D giữa FE và BE

3D trong nền tảng này **không phải chỉ là giao diện**, mà là sự cộng tác chặt chẽ giữa Frontend và Backend:

| Lĩnh vực | Frontend (React + Vite + Three.js + R3F + Drei) | Backend (`aquarium-3d-service`) |
| :--- | :--- | :--- |
| **Hiển thị & Thao tác** | - Render Canvas WebGL thời gian thực.<br>- Xoay 360°, bóc tách Exploded View theo trục thẳng đứng Y.<br>- Raycasting chuột để chọn và highlight từng tầng linh kiện.<br>- Animation nước chảy, cá bơi giả lập hạt particle. | - Không render hình ảnh.<br>- Quản lý metadata mô hình: bounding box (Dài x Rộng x Cao), mức độ chi tiết LOD, số lượng đa giác. |
| **Cấu trúc BOM (Bóc tách)** | - Đọc danh sách 6 tầng từ API.<br>- Cập nhật vị trí hiển thị các tầng khi người dùng kéo thanh trượt Exploded View.<br>- Cho phép nhấn nút "Bóc tách xem linh kiện lẻ". | - Quản lý bảng quan hệ `product_boms`.<br>- Quy định linh kiện nào bắt buộc, linh kiện nào cho phép tráo đổi (swap component).<br>- Tự động tính toán lại tổng giá tiền combo khi khách đổi linh kiện. |
| **Quy Chuẩn Sinh Học (Biology Engine)** | - Hiển thị thanh đo trực quan: Nhiệt độ (°C), độ pH, vạch báo quá tải sinh học (Bio-load meter).<br>- Đổi màu viền cảnh báo (Đỏ/Vàng/Xanh). | - **Engine thuật toán kiểm tra**: `calculateCompatibility(fishList, tankVolume)`.<br>- Xác định cá có sống được trong thể tích nước không.<br>- Kiểm tra ma trận xung đột (Ví dụ: Cá dữ cắn cá hiền, cá ăn tép con). |
| **Lưu & Chia sẻ Thiết Kế** | - Chụp ảnh snapshot render từ WebGL canvas dạng Base64 PNG.<br>- Bắt tọa độ Transform (Position, Rotation) của các vật thể trong bể. | - Lưu trữ bản vẽ vào bảng `user_designs`.<br>- Sinh mã định danh công khai (`share_slug`) để người dùng gửi link khoe tác phẩm lên Facebook/TikTok.<br>- Chuyển đổi bản vẽ 3D thành giỏ hàng thực tế để thanh toán. |

## Vai trò và use case

Trích từ [docs/use-cases.xlsx](docs/use-cases.xlsx). Đây là phạm vi mong muốn của sản phẩm, không phải danh sách tính năng đã xong.

| Actor | Account | Marketplace | 3D Design | Inventory | Order | Finance | Administration |
|---|---|---|---|---|---|---|---|
| User | ✓ | ✓ | ✓ | – | ✓ | Payment | – |
| Supplier | ✓ | ✓ Sell | – | ✓ | ✓ Fulfillment | ✓ | – |
| Admin | ✓ | ✓ Manage | ✓ Manage | ✓ Supervise | ✓ Monitor | ✓ Commission | ✓ |
| Payment Gateway | – | – | – | – | Payment | ✓ | – |
| Shipping Provider | – | – | – | – | ✓ | – | – |

<details>
<summary>User (64 use case)</summary>

| ID | Nhóm | Use case | Mô tả |
|---|---|---|---|
| U01 | Authentication | Đăng ký tài khoản (Register Account) | Cho phép khách hàng đăng ký tài khoản mới bằng email và mật khẩu |
| U02 | Authentication | Đăng nhập (Login) | Xác thực và đăng nhập hệ thống với tài khoản đã đăng ký |
| U03 | Authentication | Đăng xuất (Logout) | Kết thúc phiên đăng nhập của người dùng một cách an toàn |
| U04 | Authentication | Quên / Đặt lại mật khẩu (Reset Password) | Yêu cầu gửi liên kết đặt lại mật khẩu bảo mật qua email |
| U05 | Profile & Address | Quản lý thông tin cá nhân (Manage Profile) | Xem và cập nhật thông tin cá nhân (họ tên, số điện thoại, avatar) |
| U06 | Profile & Address | Quản lý sổ địa chỉ (Manage Addresses) | Thêm, sửa, xóa và thiết lập địa chỉ giao hàng mặc định |
| U07 | Product Discovery | Duyệt danh mục sản phẩm (Browse Products) | Duyệt sản phẩm theo danh mục bể kính, cá cảnh, cây thủy sinh, phụ kiện |
| U08 | Product Discovery | Tìm kiếm sản phẩm (Search Products) | Tìm kiếm sản phẩm theo từ khóa, tên sản phẩm hoặc thương hiệu |
| U09 | Product Discovery | Lọc và sắp xếp sản phẩm (Filter & Sort Products) | Lọc theo khoảng giá, thương hiệu, đánh giá; sắp xếp theo giá và độ phổ biến |
| U10 | Product Discovery | Xem chi tiết sản phẩm (View Product Details) | Xem thông số kỹ thuật, kích thước, ảnh chi tiết và mô tả sản phẩm |
| U11 | Product Discovery | Xem tồn kho theo Supplier (View Stock Availability) | Kiểm tra tồn kho thời gian thực và thông tin nhà cung cấp sản phẩm |
| U12 | Product Discovery | Xem đánh giá sản phẩm (View Product Reviews) | Đọc phản hồi, số sao đánh giá và hình ảnh thực tế từ người mua trước |
| U13 | Product Discovery | Xem gian hàng Supplier (View Supplier Profile) | Xem trang thông tin gian hàng nhà cung cấp, đánh giá uy tín và danh mục bán |
| U14 | Wishlist & Cart | Quản lý danh sách yêu thích (Manage Wishlist) | Lưu sản phẩm quan tâm vào danh sách yêu thích và xóa khi cần |
| U15 | Wishlist & Cart | Quản lý giỏ hàng (Manage Shopping Cart) | Thêm sản phẩm, điều chỉnh số lượng, xem tạm tính và xóa khỏi giỏ |
| U16 | Wishlist & Cart | Phân tách giỏ theo Supplier (Split Cart by Supplier) | Tự động phân nhóm các sản phẩm trong giỏ theo từng nhà cung cấp |
| U17 | Checkout & Payment | Áp dụng mã giảm giá (Apply Coupon/Voucher) | Nhập voucher ưu đãi toàn sàn hoặc voucher riêng của từng gian hàng |
| U18 | Checkout & Payment | Quy trình thanh toán (Checkout Process) | Kiểm tra lại đơn hàng, thông tin giao hàng và tổng chi phí đơn hàng |
| U19 | Checkout & Payment | Chọn đơn vị vận chuyển (Select Shipping Provider) | Chọn gói giao hàng tiêu chuẩn/hỏa tốc và xem chi phí vận chuyển ước tính |
| U20 | Checkout & Payment | Chọn phương thức thanh toán (Select Payment Method) | Lựa chọn phương thức thanh toán: COD, thẻ quốc tế hoặc ví điện tử |
| U21 | Checkout & Payment | Đặt hàng (Place Order) | Xác nhận đặt đơn hàng, tạo mã đơn và gửi thông báo xác nhận đơn hàng |
| U22 | Checkout & Payment | Thanh toán trực tuyến (Make Payment) | Thực hiện giao dịch thanh toán qua cổng thanh toán tích hợp an toàn |
| U23 | Checkout & Services | Đặt dịch vụ thi công & lắp đặt bể (Book Tank Setup & Installation Service) | Lựa chọn thêm dịch vụ kỹ thuật viên đến tận nhà giao hàng cồng kềnh, lắp đặt bể, bố trí bố cục và thiết bị trọn gói |
| U24 | Order Management | Xem lịch sử đơn hàng (View Order History) | Tra cứu toàn bộ danh sách đơn hàng đã mua cùng trạng thái xử lý |
| U25 | Order Management | Xem chi tiết đơn hàng (View Order Details) | Xem chi tiết mặt hàng, đơn giá, địa chỉ giao hàng và mã vận đơn theo dõi |
| U26 | Order Management | Theo dõi đơn hàng (Track Order) | Theo dõi hành trình bưu kiện thời gian thực từ đối tác vận chuyển |
| U27 | Order Management | Hủy đơn hàng (Cancel Order) | Yêu cầu hủy đơn trước khi nhà cung cấp đóng gói và bàn giao vận chuyển |
| U28 | Order Management | Yêu cầu trả hàng / hoàn tiền (Request Return/Refund) | Gửi yêu cầu đổi trả hoặc hoàn tiền kèm lý do và hình ảnh bằng chứng |
| U29 | Reviews & Feedback | Đánh giá sản phẩm (Review Product) | Đánh giá số sao, gửi nhận xét và tải ảnh cho sản phẩm đã mua thành công |
| U30 | Reviews & Feedback | Đánh giá Supplier (Review Supplier) | Đánh giá chất lượng phục vụ, thời gian giao hàng và thái độ của Supplier |
| U31 | Communication | Nhận thông báo hệ thống (Receive Notifications) | Nhận thông báo cập nhật đơn hàng, khuyến mãi và hệ thống qua web/email |
| U32 | Communication | Chat với Supplier (Chat with Supplier) | Trò chuyện trực tiếp với nhà cung cấp để được tư vấn sản phẩm |
| U33 | Order Management | Tải hóa đơn điện tử (Download Invoice) | Xem và tải hóa đơn mua hàng điện tử dạng PDF về máy |
| U34 | Order Management | Yêu cầu bảo hành & bồi thường DOA (Request Warranty & Dead On Arrival Claim) | Gửi yêu cầu bảo hành thiết bị kỹ thuật hoặc khiếu nại cá/cây chết khi vận chuyển (chính sách DOA) kèm hình ảnh, video mở hộp |
| D01 | 3D Configurator | Khởi tạo thiết kế bể mới (Create Aquarium Design) | Bắt đầu dự án thiết kế bể cá 3D mới từ không gian trống |
| D02 | 3D Configurator | Chọn kích thước & loại bể (Select Tank Type & Dimensions) | Chọn loại kính, tỷ lệ và kích thước ba chiều của bể cá |
| D03 | 3D Configurator | Chọn mẫu bố cục có sẵn (Select Aquarium Template) | Lựa chọn mẫu layout bố cục thủy sinh có sẵn làm nền tảng thiết kế |
| D04 | 3D Configurator | Thiết lập ngân sách dự kiến (Set Target Budget) | Đặt hạn mức ngân sách mong muốn để theo dõi và kiểm soát chi phí |
| D05 | 3D Configurator | Thêm phân nền & cát sỏi (Add Substrate & Sand) | Lựa chọn và thêm lớp nền thủy sinh, cát trang trí vào bể 3D |
| D06 | 3D Configurator | Thêm vật thể Hardscape (Add Hardscape) | Thêm đá cảnh, lũa thủy sinh và phụ kiện tạo hình vào bể |
| D07 | 3D Configurator | Xóa vật thể khỏi thiết kế (Remove Component) | Xóa bỏ thành phần hoặc vật thể không mong muốn khỏi mô hình bể |
| D08 | 3D Configurator | Di chuyển vật thể 3D (Move Component) | Kéo thả và định vị vật thể theo các trục tọa độ X, Y, Z trong bể |
| D09 | 3D Configurator | Xoay vật thể 3D (Rotate Component) | Xoay vật thể quanh các trục không gian 3D theo góc độ mong muốn |
| D10 | 3D Configurator | Thu phóng vật thể (Scale Component) | Điều chỉnh kích thước vật thể tự nhiên trong giới hạn cho phép |
| D11 | 3D Configurator | Thêm & bố trí cây thủy sinh (Add Aquatic Plants) | Chọn và bố trí cây thủy sinh vào các tầng tiền cảnh, trung cảnh, hậu cảnh |
| D12 | 3D Configurator | Thả cá & sinh vật cảnh (Add Fish & Livestock) | Thêm các loài cá, tép, ốc cảnh bơi lội sinh động trong mô hình 3D |
| D13 | 3D Configurator | Cấu hình hệ thống lọc (Configure Filter System) | Lựa chọn hệ thống lọc nước phù hợp với thể tích và loại bể cá |
| D14 | 3D Configurator | Cấu hình hệ thống đèn (Configure Lighting System) | Chọn đèn LED thủy sinh, tùy chỉnh quang phổ và thời gian chiếu sáng |
| D15 | 3D Configurator | Cấu hình sưởi & sục CO2 (Configure Heater & CO2) | Bố trí thiết bị sưởi nhiệt độ và hệ thống cung cấp khí CO2 cho cây |
| D16 | 3D Configurator | Xem góc nhìn 360 độ tương tác (Interactive 3D Preview) | Xoay, phóng to, thu nhỏ và đổi góc nhìn toàn cảnh bể cá 3D tương tác |
| D17 | 3D Configurator | Mô phỏng ánh sáng & dòng chảy (Simulate Lighting & Flow) | Mô phỏng chu trình chiếu sáng ngày/đêm và hướng luồng nước luân chuyển |
| D18 | 3D Configurator | Kiểm tra tương thích sinh học (Check Biological Compatibility) | Phân tích tính hòa hợp giữa các loài cá cảnh, cây thủy sinh và môi trường nước |
| D19 | 3D Configurator | Kiểm tra tương thích thiết bị (Check Equipment Compatibility) | Đánh giá công suất máy lọc, lưu lượng nước và độ sáng đèn có đủ chuẩn không |
| D20 | 3D Configurator | Xem cảnh báo xung đột cấu hình (View Configuration Warnings) | Hiển thị danh sách cảnh báo cá cắn nhau, thiếu sáng, bể quá tải |
| D21 | 3D Configurator | Tính toán vật tư nền tự động (Calculate Required Substrate) | Tự động tính toán lượng phân nền và cát trang trí cần thiết dựa trên kích thước bể |
| D22 | 3D Configurator | Ước tính tổng chi phí thời gian thực (Real-time Cost Estimation) | Tổng hợp chi phí toàn bộ linh kiện, thiết bị, cá và cây trong bể theo thời gian thực |
| D23 | 3D Configurator | Kiểm tra tồn kho linh kiện thiết kế (Check Component Inventory) | Kiểm tra số lượng tồn kho thực tế từ các Supplier cung ứng linh kiện trong thiết kế |
| D24 | 3D Configurator | Xuất danh mục vật tư BOM (Generate Bill of Materials) | Xuất danh sách bảng kê vật tư BOM chi tiết tên sản phẩm, số lượng, giá và gian hàng |
| D25 | 3D Configurator | Lưu & Quản lý thiết kế (Save & Manage Designs) | Lưu mẫu thiết kế vào tài khoản, đổi tên, sao chép hoặc chia sẻ bản thiết kế |
| D26 | 3D Configurator | Thêm toàn bộ vật tư thiết kế vào giỏ hàng (Add Design BOM to Cart) | Đưa toàn bộ sản phẩm và vật tư trong bản thiết kế 3D vào giỏ hàng để đặt mua |
| D27 | 3D Configurator | Chế độ bóc tách thành phần (Exploded View / Layer Breakdown) | Tách rời và hiển thị các lớp đáy, phân nền, hardscape, cây và thiết bị để kiểm tra chi tiết cấu trúc |
| D28 | 3D Configurator | Chiếu sáng điểm & làm nổi bật (Spotlight & Highlight Object) | Bật đèn chiếu điểm hoặc viền sáng nổi bật vật thể đã chọn trong không gian 3D |
| D29 | 3D Configurator | Xem trước trong không gian thực AR (View in Real Space AR) | Chiếu mô hình bể cá 3D theo kích thước thực vào không gian phòng thông qua camera điện thoại AR |
| D30 | 3D Configurator | Xuất hướng dẫn setup từng bước (Export Step-by-Step Setup Guide) | Tạo tài liệu hướng dẫn thi công và lắp đặt bố cục bể từng bước theo thiết kế đã hoàn thành |

</details>

<details>
<summary>Supplier (42 use case)</summary>

| ID | Nhóm | Use case | Mô tả |
|---|---|---|---|
| S01 | Store Management | Đăng ký tài khoản gian hàng (Register Supplier) | Đăng ký thông tin doanh nghiệp, giấy phép kinh doanh và mã số thuế |
| S02 | Store Management | Xác thực danh tính gian hàng (Verify Store) | Cung cấp giấy tờ định danh pháp lý để Admin xét duyệt mở gian hàng |
| S03 | Store Management | Đăng nhập Cổng Supplier (Supplier Login) | Đăng nhập vào trang quản trị dành riêng cho nhà cung cấp |
| S04 | Store Management | Cấu hình hồ sơ gian hàng (Configure Profile) | Cập nhật tên shop, logo, banner, địa chỉ kho xuất hàng và chính sách |
| S05 | Product Management | Thêm sản phẩm mới (Add New Product) | Nhập thông tin sản phẩm, mô tả, hình ảnh, giá bán và phân loại hàng |
| S06 | Product Management | Quản lý danh mục sản phẩm (Manage Catalog) | Xem, lọc, chỉnh sửa thông tin hoặc tạm dừng kinh doanh sản phẩm |
| S07 | Product Management | Thiết lập biến thể sản phẩm (Configure Variants) | Cấu hình kích thước, màu sắc, công suất và giá riêng từng phân loại |
| S08 | Product Management | Tải lên sản phẩm hàng loạt (Bulk Upload) | Nhập dữ liệu hàng loạt sản phẩm mới thông qua file mẫu Excel/CSV |
| S09 | Product Management | Gán thông số 3D cho sản phẩm (Assign 3D Data) | Khai báo kích thước chuẩn và liên kết model 3D cho Configurator |
| S10 | Inventory Management | Quản lý số lượng tồn kho (Manage Stock) | Cập nhật và điều chỉnh số lượng tồn kho khả dụng theo từng SKU |
| S11 | Inventory Management | Cấu hình cảnh báo sắp hết hàng (Low-Stock Alert) | Đặt ngưỡng tồn kho tối thiểu để hệ thống cảnh báo nhập thêm hàng |
| S12 | Inventory Management | Quản lý vị trí kho hàng (Manage Warehouses) | Khai báo địa chỉ nhiều kho hoặc điểm xuất hàng của nhà cung cấp |
| S13 | Inventory Management | Xem lịch sử biến động kho (Stock Movement Log) | Kiểm tra nhật ký xuất, nhập, điều chỉnh và hoàn trả hàng tồn kho |
| S14 | Inventory Management | Khóa tồn kho giữ chỗ (Lock Stock for Order) | Hệ thống tự động giữ tồn kho khi khách hàng tạo đơn đặt mua |
| S15 | Inventory Management | Quản lý tồn kho sinh vật sống & cách ly (Live Stock & Quarantine Inventory) | Theo dõi số lượng cá cảnh, tép cảnh, quản lý thời gian dưỡng cá và tình trạng sức khỏe bể cách ly y tế |
| S16 | Inventory Management | Ghi nhận tỷ lệ hao hụt & chết lưu kho (Record Mortality & Shrinkage Rate) | Khai báo số lượng cá chết, cây thủy sinh hư hỏng trong quá trình nuôi trữ tại kho và điều chỉnh giảm tồn kho |
| S17 | Inventory Management | Cấu hình môi trường bảo quản sinh vật (Configure Habitat & Storage Parameters) | Thiết lập các chỉ số nhiệt độ nước, độ pH, độ cứng TDS và chu kỳ chiếu sáng cho từng hồ chứa sinh vật cảnh |
| S18 | Order Fulfillment | Tiếp nhận đơn hàng mới (Receive Orders) | Nhận thông báo và kiểm tra danh sách đơn hàng mới cần xử lý |
| S19 | Order Fulfillment | Xác nhận đơn hàng (Confirm Order) | Xác nhận chuẩn bị hàng và sẵn sàng đóng gói cho đơn của khách |
| S20 | Order Fulfillment | Đóng gói sản phẩm (Pack Items) | Đóng gói kiện hàng theo tiêu chuẩn an toàn cho cá cảnh, cây thủy sinh |
| S21 | Order Fulfillment | In phiếu giao & mã vận đơn (Print Shipping Labels) | In vận đơn của đơn vị vận chuyển đối tác để dán lên kiện hàng |
| S22 | Order Fulfillment | Bàn giao cho vận chuyển (Handover to Carrier) | Bàn giao kiện hàng cho shipper và cập nhật trạng thái đã gửi hàng |
| S23 | Order Fulfillment | Theo dõi lộ trình giao đơn (Track Shipment) | Theo dõi hành trình bưu kiện từ kho xuất cho đến khi giao thành công |
| S24 | Order Fulfillment | Xử lý yêu cầu hủy đơn (Process Cancellation) | Xem xét và phản hồi yêu cầu hủy đơn của khách trước khi gửi hàng |
| S25 | Order Fulfillment | Tiếp nhận yêu cầu đổi trả (Process Returns) | Kiểm tra lý do khiếu nại và hình ảnh lỗi để chấp thuận đổi trả hàng |
| S26 | Order Fulfillment | Xác nhận nhận hàng hoàn (Confirm Returned Stock) | Xác nhận kiện hàng hoàn về kho và cập nhật tăng lại tồn kho khả dụng |
| S27 | Order Fulfillment | Đóng gói chuyên dụng sinh vật sống (Specialized Live Stock Packaging) | Quy trình đóng gói chuyên biệt: bơm sục khí oxy y tế, đóng thùng xốp giữ nhiệt, túi đá/túi sưởi và dán tem cảnh báo hàng sống |
| S28 | Promotion & Marketing | Tạo mã giảm giá gian hàng (Create Store Vouchers) | Thiết lập mã khuyến mãi áp dụng cho toàn gian hàng hoặc từng danh mục |
| S29 | Promotion & Marketing | Tạo gói combo ưu đãi (Create Product Bundles) | Tạo combo mua kèm bể + lọc + đèn hoặc tặng kèm phân nền thủy sinh |
| S30 | Promotion & Marketing | Quản lý Flash Sale gian hàng (Manage Flash Sales) | Cấu hình giảm giá đặc biệt theo các khung giờ vàng giới hạn |
| S31 | Finance & Settlement | Xem số dư ví doanh thu (View Revenue Balance) | Tra cứu số dư tạm giữ và số dư khả dụng từ các đơn đã giao thành công |
| S32 | Finance & Settlement | Yêu cầu rút tiền về ngân hàng (Request Withdrawal) | Tạo lệnh rút tiền từ ví doanh thu về tài khoản ngân hàng chính thức |
| S33 | Finance & Settlement | Xem đối soát & hoa hồng sàn (View Settlements) | Xem bảng đối soát chi tiết doanh thu sau khi trừ mức phí hoa hồng sàn |
| S34 | Finance & Settlement | Xuất báo cáo tài chính (Export Financials) | Tải file Excel/PDF bảng kê doanh thu và thuế theo tháng hoặc quý |
| S35 | Customer Service | Phản hồi đánh giá của khách (Reply to Reviews) | Trả lời nhận xét, giải đáp thắc mắc đánh giá chất lượng sản phẩm |
| S36 | Customer Service | Chat và tư vấn trực tiếp (Live Chat Support) | Hỗ trợ giải đáp kỹ thuật nuôi trồng, tư vấn bố cục bể qua chat trực tuyến |
| S37 | Customer Service | Quản lý khiếu nại tranh chấp (Manage Disputes) | Phối hợp với Admin giải quyết khiếu nại đơn hàng từ phía khách hàng |
| S38 | Analytics & Reports | Báo cáo hiệu quả kinh doanh (Sales Analytics) | Theo dõi biểu đồ tăng trưởng doanh thu, số đơn và giá trị đơn trung bình |
| S39 | Analytics & Reports | Báo cáo sản phẩm bán chạy (Top Selling Report) | Thống kê mặt hàng bán chạy nhất để lên kế hoạch dự trữ tồn kho |
| S40 | Analytics & Reports | Báo cáo tỉ lệ hoàn hủy (Return Rate Report) | Theo dõi tỷ lệ hoàn hủy và lý do chính để cải thiện khâu vận hành |
| S41 | Administration | Phân quyền nhân viên gian hàng (Manage Roles) | Cấp quyền tài khoản phụ cho nhân viên kho, nhân viên chăm sóc khách |
| S42 | Administration | Cấu hình thông báo vận hành (Configure Alerts) | Bật/tắt thông báo qua email/SMS khi phát sinh đơn mới hoặc cảnh báo kho |

</details>

<details>
<summary>Admin (50 use case)</summary>

| ID | Nhóm | Use case | Mô tả |
|---|---|---|---|
| A01 | Platform Governance | Đăng nhập Cổng Quản trị (Admin Login) | Xác thực hai lớp (2FA) và đăng nhập an toàn vào trang quản trị |
| A02 | Platform Governance | Quản lý tài khoản người dùng (Manage Users) | Xem danh sách, tìm kiếm, kích hoạt, khóa hoặc mở khóa tài khoản khách |
| A03 | Platform Governance | Phân quyền vai trò quản trị (RBAC Management) | Thiết lập phân quyền chi tiết cho từng nhóm quản trị viên phụ |
| A04 | Supplier Onboarding | Xét duyệt hồ sơ Supplier (Approve Supplier) | Kiểm tra pháp lý doanh nghiệp và duyệt đăng ký mở gian hàng mới |
| A05 | Supplier Onboarding | Quản lý danh sách nhà cung cấp (Supplier Directory) | Tra cứu hồ sơ, đánh giá hiệu suất và xếp hạng uy tín của từng Supplier |
| A06 | Supplier Onboarding | Khóa / Tạm dừng gian hàng vi phạm (Suspend Supplier) | Tạm ngừng kinh doanh hoặc đóng vĩnh viễn gian hàng vi phạm chính sách |
| A07 | Supplier Onboarding | Cấu hình tỷ lệ hoa hồng (Set Commission Rates) | Cài đặt mức phí sàn và hoa hồng theo từng danh mục hoặc Supplier |
| A08 | Product Moderation | Kiểm duyệt sản phẩm mới (Approve Products) | Kiểm tra mô tả, ảnh, thông số kỹ thuật và duyệt sản phẩm lên sàn |
| A09 | Product Moderation | Duyệt nội dung sản phẩm cập nhật (Moderate Edits) | Kiểm soát các thay đổi quan trọng về giá bán hoặc cấu hình sản phẩm |
| A10 | Product Moderation | Gỡ bỏ sản phẩm vi phạm (Take Down Products) | Hạ và ẩn khỏi sàn các mặt hàng kém chất lượng hoặc vi phạm pháp luật |
| A11 | Product Moderation | Quản lý cây danh mục sản phẩm (Manage Categories) | Tạo mới, sắp xếp cấu trúc cây danh mục bể cá, thủy sinh và thiết bị |
| A12 | Product Moderation | Quản lý bộ thuộc tính kỹ thuật (Manage Attributes) | Định nghĩa các trường thông số (kích thước, công suất, thể tích) cho sản phẩm |
| A13 | Inventory Oversight | Giám sát tồn kho toàn hệ thống (Cross-Store Stock) | Theo dõi tổng mức tồn kho toàn sàn và phát hiện các mặt hàng thiếu hụt |
| A14 | Inventory Oversight | Cảnh báo khan hiếm linh kiện (Platform Stock Alert) | Tự động cảnh báo khi linh kiện dùng trong 3D Configurator bị hết hàng |
| A15 | Inventory Oversight | Điều phối kho trong đơn tách (Coordinate Split Orders) | Giám sát và kiểm soát tồn kho đa điểm khi đơn hàng được tách cho nhiều bên |
| A16 | Order Governance | Tra cứu toàn bộ đơn hàng (View All Platform Orders) | Tra cứu mọi đơn hàng trên sàn kèm chi tiết người mua, gian hàng xử lý |
| A17 | Order Governance | Can thiệp trạng thái đơn hàng (Intervene Orders) | Cập nhật trạng thái khẩn cấp đối với các đơn hàng bị tranh chấp hoặc tắc nghẽn |
| A18 | Order Governance | Phân xử tranh chấp đơn hàng (Arbitrate Disputes) | Đóng vai trò trọng tài hòa giải khiếu nại giữa khách mua và gian hàng |
| A19 | Order Governance | Phê duyệt hoàn tiền cho khách (Authorize Refunds) | Duyệt lệnh hoàn tiền vào tài khoản người mua cho các khiếu nại hợp lệ |
| A20 | 3D System Config | Quản lý thư viện Asset 3D (Manage 3D Assets) | Tải lên, phân loại và lưu trữ các file mô hình 3D (GLTF/GLB) cho hệ thống |
| A21 | 3D System Config | Duyệt Model 3D từ Supplier (Approve 3D Models) | Kiểm tra tỷ lệ kích thước thực, chất lượng polygon và texture mô hình |
| A22 | 3D System Config | Cấu hình quy tắc tương thích sinh học (Biological Rules) | Thiết lập ma trận tương thích giữa các loài cá cảnh, pH, nhiệt độ nước |
| A23 | 3D System Config | Cấu hình quy tắc thiết bị (Equipment Rules) | Thiết lập công thức tính lưu lượng lọc/giờ và quang phổ đèn cho bể |
| A24 | 3D System Config | Cấu hình công thức tính vật tư BOM (BOM Rules) | Cài đặt công thức tính lượng phân nền, cát, sục khí theo kích thước bể |
| A25 | 3D System Config | Quản lý mẫu bể 3D dựng sẵn (Manage Templates) | Tạo và xuất bản các mẫu bể cá thủy sinh tiêu chuẩn cho khách lựa chọn |
| A26 | 3D System Config | Kiểm soát hiệu năng rendering (Monitor 3D Health) | Theo dõi tốc độ tải và hiệu năng đồ họa 3D trên nền tảng web |
| A27 | 3D System Config | Quản lý tài nguyên AR & tỷ lệ thực (Manage AR Assets & Spatial Calibration) | Thiết lập thông số hiển thị AR, tỷ lệ kích thước thực tế và kiểm soát chất lượng mô hình 3D tăng cường |
| A28 | Financial Management | Quản lý đối soát doanh thu sàn (Platform Settlement) | Tổng hợp bảng đối soát doanh thu, khấu trừ hoa hồng và thuế theo chu kỳ |
| A29 | Financial Management | Phê duyệt rút tiền Supplier (Approve Payouts) | Kiểm tra và duyệt lệnh giải ngân từ ví doanh thu về tài khoản gian hàng |
| A30 | Financial Management | Cấu hình cổng thanh toán (Configure Gateways) | Cấu hình kết nối API Cổng thanh toán (VNPAY, MoMo, Thẻ quốc tế) |
| A31 | Financial Management | Quản lý tài khoản ký quỹ (Monitor Escrow Accounts) | Giám sát dòng tiền tạm giữ trước khi đơn hàng giao thành công cho khách |
| A32 | Financial Management | Xử lý sự cố thanh toán (Handle Payment Exceptions) | Đối soát và xử lý các giao dịch thất bại hoặc khiếu nại hoàn trả từ cổng |
| A33 | Shipping Integration | Tích hợp đối tác vận chuyển (Shipping Integration) | Cấu hình thông số kết nối API đơn vị vận chuyển (GHN, GHTK, ViettelPost) |
| A34 | Shipping Integration | Quản lý bảng giá cước vận chuyển (Configure Rates) | Cài đặt chính sách trợ giá vận chuyển sàn và bảng biểu phí chuẩn |
| A35 | Shipping Integration | Giám sát SLA giao hàng đối tác (Monitor Shipping SLA) | Theo dõi tỷ lệ đúng hạn giao nhận hàng của các đơn vị đối tác vận chuyển |
| A36 | Content & Marketing | Tạo chiến dịch khuyến mãi toàn sàn (Platform Campaigns) | Khởi tạo các đợt Mega Sale và chương trình trợ giá toàn sàn |
| A37 | Content & Marketing | Quản lý mã giảm giá hệ thống (Manage Global Coupons) | Phát hành và kiểm soát các voucher giảm giá chung cho toàn hệ thống |
| A38 | Content & Marketing | Quản lý Banner & Giao diện trang chủ (Manage CMS) | Cập nhật banner quảng cáo, bố cục các bộ sưu tập nổi bật trên trang chủ |
| A39 | Content & Marketing | Quản trị bài viết thủy sinh (Manage Aquascaping Blog) | Đăng tải và quản lý các bài hướng dẫn chăm sóc cá, setup bố cục bể thủy sinh |
| A40 | Content & Marketing | Kiểm duyệt đánh giá & bình luận (Moderate Reviews) | Duyệt hoặc ẩn các bình luận, đánh giá chứa nội dung không phù hợp |
| A41 | Analytics & BI | Báo cáo GMV & Doanh thu sàn (Platform GMV Report) | Theo dõi tổng giá trị hàng hóa giao dịch (GMV) và doanh thu hoa hồng sàn |
| A42 | Analytics & BI | Báo cáo tăng trưởng người dùng (User & Store Growth) | Phân tích tốc độ tăng trưởng tài khoản User và Supplier trên sàn |
| A43 | Analytics & BI | Báo cáo danh mục bán chạy (Trending Categories) | Thống kê các ngành hàng và sản phẩm mang lại doanh thu cao nhất |
| A44 | Analytics & BI | Báo cáo xu hướng thiết kế 3D (3D Configurator Insights) | Thống kê các mẫu bể, phong cách bố cục 3D được khách ưa chuộng nhất |
| A45 | System Administration | Nhật ký kiểm toán hệ thống (Audit Logs) | Ghi nhận toàn bộ thao tác của đội ngũ quản trị để phục vụ bảo mật |
| A46 | System Administration | Cấu hình thông số toàn sàn (Global System Settings) | Cài đặt đơn vị tiền tệ, ngôn ngữ, thời gian tự động hoàn tất đơn |
| A47 | System Administration | Quản lý sao lưu dữ liệu (Database Backup Management) | Giám sát tiến trình sao lưu tự động và sẵn sàng khôi phục thảm họa |
| A48 | System Administration | Giám sát trạng thái máy chủ (System Uptime & Health) | Theo dõi trạng thái uptime máy chủ, vi dịch vụ và độ trễ các API |
| A49 | Field Service Dispatch | Điều phối dịch vụ thi công thực địa (Dispatch Field Setup Technicians) | Tiếp nhận yêu cầu thi công bể tại nhà, điều phối kỹ thuật viên chuyên trách và giám sát tiến độ thực hiện |
| A50 | Logistics Governance | Giám sát bảo hiểm & bồi thường vận chuyển (Logistics Insurance & DOA Claims) | Giám sát chính sách bảo hiểm vận chuyển sinh vật sống, kiểm duyệt hồ sơ khiếu nại bồi thường rủi ro cá chết |

</details>

<details>
<summary>Payment Gateway (3 use case)</summary>

| ID | Nhóm | Use case | Mô tả |
|---|---|---|---|
| P01 | Payment Processing | Xử lý giao dịch thanh toán (Process Transaction) | Tiếp nhận thông tin thẻ/ví từ sàn và thực hiện giao dịch thanh toán an toàn |
| P02 | Payment Processing | Gửi Webhook kết quả thanh toán (Send Webhook/IPN) | Bắn Webhook thông báo kết quả thành công/thất bại về hệ thống theo thời gian thực |
| P03 | Payment Processing | Xử lý hoàn tiền giao dịch (Process Gateway Refund) | Thực hiện lệnh hoàn tiền về tài khoản ngân hàng hoặc ví gốc của người mua |

</details>

<details>
<summary>Shipping Provider (6 use case)</summary>

| ID | Nhóm | Use case | Mô tả |
|---|---|---|---|
| SH01 | Logistics Integration | Tính toán phí vận chuyển tự động (Calculate Shipping Rates) | Cung cấp API tính cước phí giao hàng theo trọng lượng, khoảng cách và gói dịch vụ |
| SH02 | Logistics Integration | Tạo mã vận đơn & đơn lấy hàng (Create Waybill & Pickup) | Tiếp nhận đơn lấy hàng từ kho nhà cung cấp và phát hành mã vận đơn tracking |
| SH03 | Logistics Integration | Lấy hàng từ kho Supplier (Pickup from Warehouse) | Shipper đến địa chỉ kho của nhà cung cấp nhận kiện hàng và quét mã tiếp nhận |
| SH04 | Logistics Integration | Cập nhật trạng thái hành trình (Push Tracking Updates) | Bắn cập nhật hành trình bưu kiện (đang luân chuyển, đang giao, đã giao) qua Webhook |
| SH05 | Logistics Integration | Đối soát tiền thu hộ COD (Settle Cash on Delivery) | Đối soát và chuyển khoản tiền thu hộ COD từ người nhận về tài khoản sàn |
| SH06 | Logistics Integration | Dịch vụ giao hỏa tốc cá sống 2H (Express Live Fish 2H Delivery) | Dịch vụ vận chuyển chuyên biệt nội thành 2 giờ cho cá cảnh và cây thủy sinh, có bảo quản nhiệt và sục khí |

</details>
