param(
    [ValidateSet("Release", "Debug")]
    [string]$Configuration = "Release",
    [switch]$SelfContained = $true
)

$ErrorActionPreference = "Stop"
Write-Host "Building SWIFT 3.4.0 Windows PC & Multi-Phone Companion ($Configuration, win-x64)..."

$publishDir = Join-Path $PSScriptRoot "publish\win-x64"
if (Test-Path $publishDir) {
    Remove-Item $publishDir -Recurse -Force
}

$scFlag = if ($SelfContained) { "true" } else { "false" }

dotnet restore "$PSScriptRoot\SwiftCompanion.csproj"
if ($LASTEXITCODE -ne 0) {
    throw "dotnet restore failed with exit code $LASTEXITCODE"
}

dotnet publish "$PSScriptRoot\SwiftCompanion.csproj" `
    -c $Configuration `
    -r win-x64 `
    --self-contained $scFlag `
    -p:PublishSingleFile=true `
    -p:IncludeNativeLibrariesForSelfExtract=true `
    -o $publishDir
if ($LASTEXITCODE -ne 0) {
    throw "dotnet publish failed with exit code $LASTEXITCODE"
}

$exePath = Join-Path $publishDir "SwiftCompanion.exe"
if (-not (Test-Path $exePath)) {
    throw "Expected Windows executable not found at: $exePath"
}

Write-Host "Published binary ready at: $exePath"

$iscc = Get-Command "ISCC.exe" -ErrorAction SilentlyContinue
if ($null -ne $iscc) {
    Write-Host "Running Inno Setup Compiler to produce SwiftCompanionSetup-3.4.0.exe..."
    & $iscc.Source "$PSScriptRoot\installer\SwiftCompanionSetup.iss"
} else {
    Write-Host "Inno Setup (ISCC.exe) not found on PATH. Portable EXE is ready in $publishDir\SwiftCompanion.exe"
}
