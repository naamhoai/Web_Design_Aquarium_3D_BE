@echo off
setlocal
chcp 65001 > nul
title AquaRealm - Dừng dịch vụ

echo Đang dừng các dịch vụ AquaRealm...

REM 1. Đóng đúng các cửa sổ do start_dev.bat mở (kèm toàn bộ tiến trình con: Maven, JVM, Node)
taskkill /FI "WINDOWTITLE eq AquaRealm: *" /T /F > nul 2>&1

REM 2. Dự phòng: dừng tiến trình đang LẮNG NGHE đúng các cổng của dự án.
REM    (Không còn kill toàn bộ java.exe / node.exe trên máy như trước.)
for %%P in (8080 8081 8082 8083 8084 8085 8086 5173) do (
    for /f "tokens=5" %%I in ('netstat -ano ^| findstr /R /C:":%%P .*LISTENING"') do (
        taskkill /PID %%I /T /F > nul 2>&1
    )
)

echo.
echo Đã dừng Backend Microservices và Frontend dev server của AquaRealm.
echo.
pause
endlocal
