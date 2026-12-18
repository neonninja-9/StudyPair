$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (!(Get-Command java -ErrorAction SilentlyContinue) -or !(Get-Command mvn -ErrorAction SilentlyContinue)) {
    throw 'Install JDK 21 and Maven 3.9, then reopen PowerShell.'
}
mvn -B package
if ($LASTEXITCODE -ne 0) { throw 'Build failed. Check JDK 21 and Maven Central access.' }
function Read-StudyPairSecret([string]$Prompt) {
    $secret = Read-Host $Prompt -AsSecureString
    return [System.Net.NetworkCredential]::new('', $secret).Password
}
try {
    $cluster = (Read-Host 'Atlas cluster hostname (for example cluster0.example.mongodb.net)').Trim()
    if ($cluster -notmatch '^[a-zA-Z0-9-]+\.[a-zA-Z0-9-]+\.mongodb\.net$') { throw 'Enter only the Atlas hostname.' }
    $user = (Read-Host 'Atlas database username').Trim()
    $pass = Read-StudyPairSecret 'New Atlas database password'
    if (!$user -or !$pass) {throw 'Both Atlas fields are required.'}
    $env:MONGODB_URI = 'mongodb+srv://' + [Uri]::EscapeDataString($user) + ':' + [Uri]::EscapeDataString($pass) + '@' + $cluster + '/studypair?authSource=admin&retryWrites=true&w=majority&serverSelectionTimeoutMS=8000'
    $pass = $null
    $env:GOURAV_PASSWORD = Read-StudyPairSecret 'Gourav first password (12-128 characters, blank if already set)'
    $env:SOURAV_PASSWORD = Read-StudyPairSecret 'Sourav first password (different, blank if already set)'
    $env:STUDYPAIR_SECURE_COOKIE = 'false'
    $env:BIND_ADDRESS = '127.0.0.1'
    $env:PORT = '8080'
    Write-Host 'Open http://localhost:8080 once Spring Boot starts. Stop with Ctrl+C.'
    java -jar target/studypair-1.0.0.jar
} finally {
    $pass = $null
    $env:MONGODB_URI = $null
    $env:GOURAV_PASSWORD = $null
    $env:SOURAV_PASSWORD = $null
    $env:STUDYPAIR_SECURE_COOKIE = $null
    $env:BIND_ADDRESS = $null
    $env:PORT = $null
}
