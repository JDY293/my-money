# MY-MONEY Local Backend Launcher (Tailscale Private Network ONLY)
# - NEVER kills existing processes automatically (e.g. PID 38060).
# - NEVER falls back to 0.0.0.0 or :: wildcard binding.
# - NEVER modifies Windows Firewall or Services without admin approval.
param(
    [switch]$BindTailscale = $true,
    [int]$Port = 18080,
    [string]$OverrideIp = ""
)

$ErrorActionPreference = "Stop"

# 1. Check Oracle password env var (never print value)
$pw = [Environment]::GetEnvironmentVariable("ORACLE_DB_PASSWORD", "User")
if (-not $pw) {
    Write-Error "[FAIL] ORACLE_DB_PASSWORD user environment variable is not set."
    exit 1
}

# 2. Validate Tailscale service & IPv4
$bindAddr = "127.0.0.1"
if ($BindTailscale) {
    if ($OverrideIp) {
        if ($OverrideIp -eq "0.0.0.0" -or $OverrideIp -eq "::" -or $OverrideIp -eq "*") {
            Write-Error "[FAIL] Wildcard binding ($OverrideIp) is forbidden in Tailscale mode."
            exit 1
        }
        $parsed = $null
        if (-not [System.Net.IPAddress]::TryParse($OverrideIp, [ref]$parsed)) {
            Write-Error "[FAIL] Invalid IPv4 address: $OverrideIp"
            exit 1
        }
        $bindAddr = $OverrideIp
    } else {
        $ts = Get-Command tailscale -ErrorAction SilentlyContinue
        if (-not $ts) {
            Write-Error "[FAIL] Tailscale CLI not found. Install Tailscale Personal first."
            exit 1
        }
        $tsIp = (tailscale ip -4 2>$null | Select-Object -First 1)
        if (-not $tsIp -or -not $tsIp.Trim()) {
            Write-Error "[FAIL] Tailscale IPv4 is not assigned. Connect Tailscale first (no fallback allowed)."
            exit 1
        }
        $bindAddr = $tsIp.Trim()
    }
}

# 3. Check existing listener on target port (do NOT auto-kill!)
$existing = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "[WARN] Port $Port is already LISTENING:"
    $existing | Select-Object LocalAddress, LocalPort, OwningProcess | Format-Table -AutoSize
    Write-Host "[INFO] Refusing to auto-kill existing process. Stop it manually before starting Tailscale-only mode."
    exit 2
}

$env:ORACLE_DB_PASSWORD = $pw
$env:SPRING_PROFILES_ACTIVE = if ($BindTailscale) { "local,tailscale" } else { "local" }
$env:TAILSCALE_BIND_IP = $bindAddr
$env:SERVER_PORT = "$Port"

# 4. Forward optional SMTP / Email verification env vars from Windows User scope (never print values!)
$emailEnvKeys = @(
    "EMAIL_PROVIDER_CONFIGURED",
    "MAIL_HOST",
    "MAIL_PORT",
    "MAIL_USERNAME",
    "MAIL_PASSWORD",
    "MAIL_FROM",
    "APP_PUBLIC_URL"
)
foreach ($k in $emailEnvKeys) {
    $v = [Environment]::GetEnvironmentVariable($k, "User")
    if (-not [string]::IsNullOrEmpty($v)) {
        [Environment]::SetEnvironmentVariable($k, $v, "Process")
    }
}

Write-Host "[INFO] Starting MY-MONEY Backend strictly on http://${bindAddr}:${Port} (profiles: $env:SPRING_PROFILES_ACTIVE)"
Write-Host "[INFO] Health check URL: http://${bindAddr}:${Port}/api/banks"
Set-Location (Join-Path $PSScriptRoot "..\backend")
.\gradlew.bat bootRun --no-daemon
