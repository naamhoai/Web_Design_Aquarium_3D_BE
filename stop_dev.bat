@echo off
setlocal
chcp 65001 > nul
title AquaRealm - Dừng dịch vụ

echo Đang dừng các dịch vụ AquaRealm...

REM 1. Đóng đúng các cửa sổ do start_dev.bat mở (kèm toàn bộ tiến trình con: Maven, JVM, Node)
taskkill /FI "WINDOWTITLE eq AquaRealm: *" /T /F > nul 2>&1

REM 2. Dự phòng: dừng tiến trình đang LẮNG NGHE đúng các cổng của dự án.
REM    (Không còn kill toàn bộ java.exe / node.exe trên máy như trước.)
REM    Cổng gateway lấy từ .env (GATEWAY_PORT), mặc định 8080.
set "GATEWAY_PORT=8080"
if exist "%~dp0.env" for /f "usebackq eol=# tokens=1,* delims==" %%A in ("%~dp0.env") do if "%%A"=="GATEWAY_PORT" set "GATEWAY_PORT=%%B"
for %%P in (%GATEWAY_PORT% 8081 8082 8083 8084 8085 8086 5173) do (
    for /f "tokens=5" %%I in ('netstat -ano ^| findstr /R /C:":%%P .*LISTENING"') do (
        taskkill /PID %%I /T /F > nul 2>&1
    )
)

echo.
echo Đã dừng Backend Microservices và Frontend dev server của AquaRealm.
echo.
pause
endlocal
