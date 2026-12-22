@echo off
setlocal
chcp 65001 > nul
title AquaRealm - Khởi động hệ thống

REM Repo frontend được clone nằm cạnh repo backend này
set "BE_ROOT=%~dp0"
set "BE_DIR=%BE_ROOT%services"
set "FE_DIR=%BE_ROOT%..\Web_Design_Aquarium_3D_FE"
set "ENV_FILE=%BE_ROOT%.env"

echo ====================================================================
echo   AQUAREALM - KHỞI ĐỘNG 7 MICROSERVICES ^& FRONTEND
echo ====================================================================
echo.

REM ---------------------------------------------------------------------
REM 1. Nạp biến môi trường từ Web_Design_Aquarium_3D_BE\.env
REM    (bỏ qua dòng trống và dòng bắt đầu bằng #). Xem .env.example.
REM ---------------------------------------------------------------------
if exist "%ENV_FILE%" (
    for /f "usebackq eol=# tokens=1,* delims==" %%A in ("%ENV_FILE%") do (
        if not "%%A"=="" set "%%A=%%B"
    )
    echo [OK] Đã nạp cấu hình từ .env
) else (
    echo [!] Không tìm thấy "%ENV_FILE%".
    echo     Hãy sao chép .env.example thành .env và điền POSTGRES_PASSWORD.
)

REM ---------------------------------------------------------------------
REM 2. Kiểm tra biến bắt buộc — không còn mật khẩu mặc định trong mã nguồn
REM ---------------------------------------------------------------------
if not defined POSTGRES_PASSWORD (
    echo.
    echo [LỖI] Chưa đặt POSTGRES_PASSWORD trong file .env - dừng khởi động.
    pause
    exit /b 1
)

if not defined JWT_SECRET (
    for /f "usebackq delims=" %%S in (`powershell -NoProfile -Command "$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)"`) do set "JWT_SECRET=%%S"
    echo [!] Chưa có JWT_SECRET trong .env - đã sinh khóa ngẫu nhiên cho phiên này.
    echo     Sau mỗi lần khởi động lại, người dùng cần đăng nhập lại. Nên đặt JWT_SECRET cố định trong .env.
)
if not defined JWT_SECRET (
    echo [LỖI] Không tạo được JWT_SECRET - dừng khởi động.
    pause
    exit /b 1
)

if not defined SWAGGER_ENABLED set "SWAGGER_ENABLED=true"
if not defined GATEWAY_PORT set "GATEWAY_PORT=8080"

REM ---------------------------------------------------------------------
REM 3. Build common-core (các service dùng bản cài trong ~/.m2)
REM ---------------------------------------------------------------------
echo.
echo [build] Đang build thư viện dùng chung common-core...
pushd "%BE_DIR%"
call mvnw.cmd -q -DskipTests -pl common-core -am install
if errorlevel 1 (
    popd
    echo [LỖI] Build common-core thất bại. Xem lỗi phía trên.
    pause
    exit /b 1
)
popd
echo [OK] common-core đã sẵn sàng
echo.

REM ---------------------------------------------------------------------
REM 4. Khởi động các service (mỗi cửa sổ kế thừa biến môi trường ở trên)
REM    Tiêu đề cửa sổ bắt đầu bằng "AquaRealm:" để stop_dev.bat dừng đúng tiến trình.
REM ---------------------------------------------------------------------
echo [1/8] Identity Service (:8081)...
start "AquaRealm: Identity Service (:8081)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl identity-service spring-boot:run"

echo [2/8] Supplier Service (:8082)...
start "AquaRealm: Supplier Service (:8082)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl supplier-service spring-boot:run"

echo [3/8] Catalog Service (:8083)...
start "AquaRealm: Catalog Service (:8083)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl catalog-service spring-boot:run"

echo [4/8] Aquarium 3D Service (:8084)...
start "AquaRealm: Aquarium 3D Service (:8084)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl aquarium-3d-service spring-boot:run"

echo [5/8] Inventory Service (:8085)...
start "AquaRealm: Inventory Service (:8085)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl inventory-service spring-boot:run"

echo [6/8] Order Service (:8086)...
start "AquaRealm: Order Service (:8086)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl order-service spring-boot:run"

echo [7/8] API Gateway (:%GATEWAY_PORT%)...
start "AquaRealm: Gateway Service (:%GATEWAY_PORT%)" /D "%BE_DIR%" cmd /k "mvnw.cmd -pl gateway-service spring-boot:run"

if exist "%FE_DIR%\package.json" (
    echo [8/8] Frontend Vite ^(:5173^)...
    start "AquaRealm: Frontend Vite (:5173)" /D "%FE_DIR%" cmd /k "npm run dev"
) else (
    echo [!] Không tìm thấy repo frontend cạnh repo backend - chỉ chạy backend.
)

echo.
echo Đã mở tất cả cửa sổ dịch vụ. Frontend: http://localhost:5173
echo Dừng toàn bộ: chạy stop_dev.bat
endlocal
