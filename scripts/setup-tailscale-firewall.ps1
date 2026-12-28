# ADMIN-ONLY helper script to restrict TCP 18080 inbound access to the Tailscale interface.
# - DO NOT run automatically without explicit user administrator approval.
# - Does NOT delete existing firewall rules.
# - Does NOT allow Public network profiles.
param(
    [int]$Port = 18080,
    [string]$RuleName = "MY-MONEY Backend Tailscale TCP 18080"
)

$ErrorActionPreference = "Stop"

$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Write-Host "[INFO] This script requires Administrator privileges."
    Write-Host "[INFO] Command to run manually in an elevated PowerShell:"
    Write-Host "  New-NetFirewallRule -DisplayName '$RuleName' -Direction Inbound -Action Allow -Protocol TCP -LocalPort $Port -InterfaceAlias 'Tailscale' -RemoteAddress '100.64.0.0/10' -Profile Private"
    exit 1
}

$existing = Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "[INFO] Firewall rule '$RuleName' already exists. No changes made."
    $existing | Format-List DisplayName, Enabled, Direction, Action, Profile
    exit 0
}

New-NetFirewallRule `
    -DisplayName $RuleName `
    -Direction Inbound `
    -Action Allow `
    -Protocol TCP `
    -LocalPort $Port `
    -InterfaceAlias "Tailscale" `
    -RemoteAddress "100.64.0.0/10" `
    -Profile Private

Write-Host "[OK] Firewall rule created for Tailscale interface only (100.64.0.0/10 -> TCP $Port)."
