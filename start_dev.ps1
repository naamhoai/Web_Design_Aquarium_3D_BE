# AquaRealm - Khởi động nhanh toàn bộ hệ thống (PostgreSQL + 7 Backend + Frontend) trong 1 lệnh duy nhất
# Cách dùng:
#   .\start_dev.ps1          -> Chạy nhanh trực tiếp từ file JAR (không mở 8 cửa sổ, khởi động ~10-15 giây)
#   .\start_dev.ps1 -Build   -> Build lại Backend (khi vừa sửa code Java) rồi khởi động toàn bộ
#   .\start_dev.ps1 -NoFe    -> Chỉ chạy Backend (bỏ qua Frontend)

param(
    [switch]$Build,
    [switch]$NoFe
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Repo frontend được clone nằm cạnh repo backend này
$beRoot  = $PSScriptRoot
$beDir   = Join-Path $beRoot "services"
$feDir   = Join-Path (Split-Path $beRoot -Parent) "Web_Design_Aquarium_3D_FE"
$envFile = Join-Path $beRoot ".env"
$logDir  = Join-Path $beRoot "logs"

if (-not $NoFe -and -not (Test-Path (Join-Path $feDir "package.json"))) {
    Write-Host "[!] Không tìm thấy repo frontend cạnh repo backend - chỉ chạy backend." -ForegroundColor Yellow
    $NoFe = $true
}

if (-not (Test-Path $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }

Write-Host "====================================================================" -ForegroundColor Cyan
Write-Host "  AQUAREALM - FAST LAUNCHER (POSTGRES + 7 BACKEND + FRONTEND)" -ForegroundColor Cyan
Write-Host "====================================================================" -ForegroundColor Cyan

# ---------------------------------------------------------------------
# 1. Kiểm tra & khởi động PostgreSQL Windows Service
# ---------------------------------------------------------------------
$pgService = Get-Service -Name "postgresql*" -ErrorAction SilentlyContinue | Select-Object -First 1
if ($pgService) {
    if ($pgService.Status -ne "Running") {
        Write-Host "[DB] Đang khởi động $($pgService.Name)..." -ForegroundColor Yellow
        try {
            Start-Service -Name $pgService.Name
            Write-Host "[OK] PostgreSQL đã chạy." -ForegroundColor Green
        } catch {
            Write-Host "[!] Không đủ quyền tự bật service. Hãy chạy PowerShell bằng Administrator hoặc gõ: net start $($pgService.Name)" -ForegroundColor Red
            exit 1
        }
    } else {
        Write-Host "[OK] PostgreSQL ($($pgService.Name)) đang chạy trên cổng 5432." -ForegroundColor Green
    }
} else {
    Write-Host "[!] Không tìm thấy Windows Service PostgreSQL. Đảm bảo DB đang chạy ở cổng 5432." -ForegroundColor Yellow
}

# ---------------------------------------------------------------------
# 2. Nạp biến môi trường từ Web_Design_Aquarium_3D_BE\.env
# ---------------------------------------------------------------------
if (Test-Path $envFile) {
    Get-Content $envFile | Where-Object { $_ -notmatch '^\s*#' -and $_.Trim() -ne '' } | ForEach-Object {
        $parts = $_.Split('=', 2)
        if ($parts.Length -eq 2) {
            [Environment]::SetEnvironmentVariable($parts[0].Trim(), $parts[1].Trim(), "Process")
        }
    }
    Write-Host "[OK] Đã nạp cấu hình từ .env" -ForegroundColor Green
} else {
    Write-Host "[LỖI] Không tìm thấy $envFile. Hãy copy .env.example thành .env." -ForegroundColor Red
    exit 1
}

if (-not $env:POSTGRES_PASSWORD) {
    Write-Host "[LỖI] Chưa đặt POSTGRES_PASSWORD trong .env" -ForegroundColor Red
    exit 1
}
if (-not $env:JWT_SECRET) {
    $bytes = New-Object byte[] 48
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $env:JWT_SECRET = [Convert]::ToBase64String($bytes)
}
if (-not $env:SWAGGER_ENABLED) { $env:SWAGGER_ENABLED = "true" }
if (-not $env:GATEWAY_PORT) { $env:GATEWAY_PORT = "8080" }

# ---------------------------------------------------------------------
# 3. Danh sách 7 Microservices
# ---------------------------------------------------------------------
$services = @(
    @{ Name = "identity-service";    Port = 8081 },
    @{ Name = "supplier-service";    Port = 8082 },
    @{ Name = "catalog-service";     Port = 8083 },
    @{ Name = "aquarium-3d-service"; Port = 8084 },
    @{ Name = "inventory-service";   Port = 8085 },
    @{ Name = "order-service";       Port = 8086 },
    @{ Name = "gateway-service";     Port = [int]$env:GATEWAY_PORT }
)

# Kiểm tra thiếu file JAR nào không
$missingJar = $false
foreach ($svc in $services) {
    $jar = Join-Path $beDir "$($svc.Name)\target\$($svc.Name)-1.0.0-SNAPSHOT.jar"
    if (-not (Test-Path $jar)) { $missingJar = $true; break }
}

if ($Build -or $missingJar) {
    Write-Host ""
    Write-Host "[BUILD] Đang đóng gói toàn bộ Backend song song (-T 1C)..." -ForegroundColor Yellow
    Push-Location $beDir
    try {
        & .\mvnw.cmd -T 1C -q -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw "Maven build thất bại." }
        Write-Host "[OK] Build thành công tất cả 7 services." -ForegroundColor Green
    } finally {
        Pop-Location
    }
}

# ---------------------------------------------------------------------
# 4. Khởi động song song 7 Backend Services (chạy nền, ghi log vào logs/)
# ---------------------------------------------------------------------
Write-Host ""
Write-Host "[START] Đang bật song song 7 Microservices (chạy nền, không mở cửa sổ thừa)..." -ForegroundColor Cyan

function Test-PortOpen($port) {
    foreach ($addr in @("127.0.0.1", "::1")) {
        try {
            $ip = [System.Net.IPAddress]::Parse($addr)
            $tcp = New-Object System.Net.Sockets.TcpClient($ip.AddressFamily)
            $async = $tcp.BeginConnect($ip, $port, $null, $null)
            $wait = $async.AsyncWaitHandle.WaitOne(150, $false)
            if ($wait -and $tcp.Connected) { $tcp.Close(); return $true }
            $tcp.Close()
        } catch {}
    }
    return $false
}

foreach ($svc in $services) {
    if (Test-PortOpen $svc.Port) {
        Write-Host "  - $($svc.Name) (:$($svc.Port)) đã đang chạy -> bỏ qua" -ForegroundColor DarkGray
        continue
    }
    $jar    = Join-Path $beDir "$($svc.Name)\target\$($svc.Name)-1.0.0-SNAPSHOT.jar"
    $outLog = Join-Path $logDir "$($svc.Name).log"
    $errLog = Join-Path $logDir "$($svc.Name).err.log"

    Start-Process -FilePath "java" `
        -ArgumentList "-Xms128m", "-Xmx384m", "-jar", "`"$jar`"" `
        -WorkingDirectory $beDir `
        -WindowStyle Hidden `
        -RedirectStandardOutput $outLog `
        -RedirectStandardError $errLog
}

# ---------------------------------------------------------------------
# 5. Khởi động Frontend Vite (:5173)
# ---------------------------------------------------------------------
if (-not $NoFe) {
    if (Test-PortOpen 5173) {
        Write-Host "  - Frontend Vite (:5173) đã đang chạy -> bỏ qua" -ForegroundColor DarkGray
    } else {
        Write-Host "[START] Đang bật Frontend Vite (:5173)..." -ForegroundColor Cyan
        $feOut = Join-Path $logDir "frontend.log"
        $feErr = Join-Path $logDir "frontend.err.log"
        Start-Process -FilePath "cmd.exe" `
            -ArgumentList "/c", "npm run dev" `
            -WorkingDirectory $feDir `
            -WindowStyle Hidden `
            -RedirectStandardOutput $feOut `
            -RedirectStandardError $feErr
    }
}

# ---------------------------------------------------------------------
# 6. Chờ các cổng sẵn sàng (tối đa 45 giây)
# ---------------------------------------------------------------------
Write-Host ""
Write-Host "[WAIT] Đang chờ các cổng sẵn sàng..." -ForegroundColor Yellow

$allPorts = @($services | ForEach-Object { @{ Name = $_.Name; Port = $_.Port; Log = "$($_.Name).log" } })
if (-not $NoFe) { $allPorts += @{ Name = "frontend-vite"; Port = 5173; Log = "frontend.log" } }

$deadline = (Get-Date).AddSeconds(45)
while ((Get-Date) -lt $deadline) {
    $readyCount = 0
    foreach ($p in $allPorts) {
        if (Test-PortOpen $p.Port) { $readyCount++ }
    }
    Write-Host "`r  Đã sẵn sàng: $readyCount / $($allPorts.Count) dịch vụ..." -NoNewline -ForegroundColor Gray
    if ($readyCount -eq $allPorts.Count) { break }
    Start-Sleep -Seconds 1
}

Write-Host "`n"
Write-Host "------------------- TRẠNG THÁI HỆ THỐNG -------------------" -ForegroundColor Cyan
foreach ($p in $allPorts) {
    if (Test-PortOpen $p.Port) {
        Write-Host ("  [ONLINE ] {0,-22} -> http://localhost:{1}" -f $p.Name, $p.Port) -ForegroundColor Green
    } else {
        Write-Host ("  [OFFLINE] {0,-22} -> Xem log: logs\{1}" -f $p.Name, $p.Log) -ForegroundColor Red
    }
}
Write-Host "-----------------------------------------------------------" -ForegroundColor Cyan
Write-Host "  Web App  : http://localhost:5173" -ForegroundColor Yellow
Write-Host "  Gateway  : http://localhost:$env:GATEWAY_PORT" -ForegroundColor Yellow
Write-Host "  Xem log  : Get-Content logs\<ten-service>.log -Tail 50 -Wait" -ForegroundColor Gray
Write-Host "  Dừng hết : .\stop_dev.bat" -ForegroundColor Gray
