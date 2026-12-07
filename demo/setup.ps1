<#
Sets up QuantumLock for a demo on this computer, once (KAN-26). Double-click setup.cmd, or run:

    demo\setup.ps1 [-DbName NAME] [-EnvFile PATH] [-ShowKey] [-Tls]

Creates the PostgreSQL database and its user with a random password, loads database\schema.sql and seed.sql,
writes backend\.env with that password and a random MASTER_KEY, builds the backend and issues the first API key
for the demo team. The key is shown once. The database password and MASTER_KEY are never shown.
It refuses to run when the settings file, the database or the user already exists, so it never overwrites
anything. If a step fails, everything it created is removed again.

NAME is the database and user name (default quantumlock). PATH is the settings file (default backend\.env).
-Tls sets the demo up to run over TLS on this computer (KAN-59): it also makes a private key and a certificate for
the backend (PATH.tls-key.pem and PATH.tls-cert.pem) and names them in the settings file. start.ps1 then serves the
API and the dashboard over https:// only. See "TLS on this computer" in the README.
The API key is shown masked, with keys to copy or show it, so it does not appear on screen unless you ask. Without a
terminal setup stops before it changes anything. -ShowKey prints the key instead, for scripts: keep that output private.
PostgreSQL administrator: PGHOST, PGPORT, PGUSER (defaults 127.0.0.1, 5432, postgres) and PGPASSWORD,
which is asked for when it is not set. macOS and Linux: demo/setup.sh does the same.
#>
param(
    [string]$DbName = 'quantumlock',
    [string]$EnvFile = '',
    [switch]$ShowKey,
    [switch]$Tls
)
. (Join-Path $PSScriptRoot 'common.ps1')

$createdDb = $false
$wroteEnv = $false
$wroteTlsKey = $false
$wroteTlsCert = $false
$code = 0
try {
    Test-DbName $DbName
    if (-not $ShowKey -and -not (Test-Terminal)) {
        Fail 'Setup hands over the API key in a terminal window, and this is not one. Run it in a terminal, or add -ShowKey to print the key (then keep the output private). Nothing was changed.'
    }
    if ($EnvFile) { $EnvFile = Get-FullPath $EnvFile } else { $EnvFile = Join-Path $Root 'backend\.env' }
    $tlsKeyFile = "$EnvFile.tls-key.pem"
    $tlsCertFile = "$EnvFile.tls-cert.pem"

    Step 'Check the tools'
    $java = Find-Java
    Find-Node | Out-Null
    $psql = Find-Psql
    if (Test-Path -LiteralPath $EnvFile) {
        Fail "$EnvFile already exists. Setup never overwrites it. Use -EnvFile for another file, or remove.ps1 first."
    }
    if ($Tls) {
        foreach ($file in @($tlsKeyFile, $tlsCertFile)) {
            if (Test-Path -LiteralPath $file) {
                Fail "$file already exists. Setup never overwrites it. Use -EnvFile for another file, or delete it if it is left over."
            }
        }
    }
    Connect-Admin $psql
    if (Test-DbOrUserExists $psql $DbName) {
        Fail "A database or user named $DbName already exists. Setup never overwrites it. Use -DbName for another name, or remove.ps1 first."
    }
    Write-Host "Java, Node.js and PostgreSQL ($env:PGUSER on ${env:PGHOST}:$env:PGPORT) are ready."

    Step "Create the database $DbName"
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $bytes = New-Object byte[] 24
    $rng.GetBytes($bytes)
    $dbPassword = -join ($bytes | ForEach-Object { $_.ToString('x2') })
    $bytes = New-Object byte[] 32
    $rng.GetBytes($bytes)
    $masterKey = [Convert]::ToBase64String($bytes)
    $rng.Dispose()
    Mask $dbPassword
    Mask $masterKey
    $createdDb = $true
    # The password reaches psql through its environment, not the command line, so other programs cannot see it.
    Set-TempEnv 'QL_NEW_DB_PASSWORD' $dbPassword
    $sql = "\getenv pw QL_NEW_DB_PASSWORD`nCREATE ROLE :`"db`" LOGIN PASSWORD :'pw';`nCREATE DATABASE :`"db`" OWNER :`"db`";"
    $ok = Invoke-AdminSql $psql $sql @("db=$DbName")
    Set-TempEnv 'QL_NEW_DB_PASSWORD' ''
    if (-not $ok) { Fail "Could not create the database $DbName." }
    $adminUser = $env:PGUSER
    $adminPassword = $env:PGPASSWORD
    Set-TempEnv 'PGUSER' $DbName
    Set-TempEnv 'PGPASSWORD' $dbPassword
    try {
        foreach ($file in @('schema.sql', 'seed.sql')) {
            Invoke-Native { & $psql -X -w -q -v ON_ERROR_STOP=1 -d $DbName -f (Join-Path $Root "database\$file") }
            if ($LASTEXITCODE -ne 0) { Fail "Loading database\$file failed." }
        }
    }
    finally {
        Set-TempEnv 'PGUSER' $adminUser
        Set-TempEnv 'PGPASSWORD' $adminPassword
    }
    Write-Host 'Tables and demo data loaded.'

    Step "Write $EnvFile"
    $dbUrl = "jdbc:postgresql://${env:PGHOST}:$env:PGPORT/$DbName"
    $nl = [Environment]::NewLine
    $text = "# Written by demo\setup.ps1 on $([DateTime]::UtcNow.ToString('yyyy-MM-dd')). Local secrets: never commit or share this file.$nl" +
        "# MASTER_KEY encrypts every stored private key. Keep a copy somewhere safe: without it they cannot be used.$nl" +
        "DB_URL=$dbUrl${nl}DB_USERNAME=$DbName${nl}DB_PASSWORD=$dbPassword${nl}MASTER_KEY=$masterKey$nl" +
        "DB_REQUIRE_AUTH=$env:PGREQUIREAUTH$nl"
    if ($Tls) {
        # Written with / also on Windows: Java and Node.js take it, and \ would be read as an escape character when the
        # backend loads this file itself (mvnw spring-boot:run in backend\).
        $text += "# TLS on this computer: the API and the dashboard answer over https:// only. Clients are given the certificate file.$nl" +
            "TLS_ENABLED=true${nl}TLS_CERTIFICATE=$($tlsCertFile.Replace('\', '/'))${nl}TLS_PRIVATE_KEY=$($tlsKeyFile.Replace('\', '/'))$nl"
    }
    New-SecretFile $EnvFile $text
    $wroteEnv = $true
    Write-Host 'Written, readable by you only.'

    Step 'Build the backend and issue the first API key'
    $jar = Build-Backend
    if ($Tls) {
        # The backend prints a new private key and its certificate. Neither is shown: each goes straight into a new
        # file that only you can read, created like the settings file above.
        Push-Location $RunDir
        try { $pem = @(Invoke-Native { & $java -jar $jar new-tls-certificate 2>$null | ForEach-Object { "$_" } }) }
        finally { Pop-Location }
        if ($LASTEXITCODE -ne 0) { Fail 'Creating the TLS certificate failed.' }
        $keyEnd = [Array]::IndexOf($pem, '-----END PRIVATE KEY-----')
        $certEnd = [Array]::IndexOf($pem, '-----END CERTIFICATE-----')
        if ($pem.Count -eq 0 -or $pem[0] -ne '-----BEGIN PRIVATE KEY-----' -or $keyEnd -lt 1 -or
            $pem[$keyEnd + 1] -ne '-----BEGIN CERTIFICATE-----' -or $certEnd -ne ($pem.Count - 1)) {
            Fail 'Creating the TLS certificate gave no key or no certificate.'
        }
        New-SecretFile $tlsKeyFile ((($pem[0..$keyEnd]) -join "`n") + "`n")
        $wroteTlsKey = $true
        New-SecretFile $tlsCertFile ((($pem[($keyEnd + 1)..$certEnd]) -join "`n") + "`n")
        $wroteTlsCert = $true
        $pem = $null
        Write-Host 'TLS private key and certificate written, readable by you only.'
    }
    # Run from demo\.run so no other .env file is picked up, with the new settings in the environment.
    Set-TempEnv 'DB_URL' $dbUrl
    Set-TempEnv 'DB_USERNAME' $DbName
    Set-TempEnv 'DB_PASSWORD' $dbPassword
    Set-TempEnv 'MASTER_KEY' $masterKey
    Set-TempEnv 'DB_REQUIRE_AUTH' $env:PGREQUIREAUTH
    Push-Location $RunDir
    try { $out = Invoke-Native { & $java -jar $jar issue-api-key 2>&1 | ForEach-Object { "$_" } } }
    finally { Pop-Location }
    $issueCode = $LASTEXITCODE
    foreach ($name in @('DB_URL', 'DB_USERNAME', 'DB_PASSWORD', 'MASTER_KEY', 'DB_REQUIRE_AUTH')) { Set-TempEnv $name '' }
    $match = [regex]::Match(($out -join "`n"), 'ql_test_[A-Za-z0-9_-]{43}')
    if ($issueCode -ne 0 -or -not $match.Success) {
        $out | Select-Object -Last 30 | ForEach-Object { Write-Host $_ }
        Fail "Issuing the API key failed (exit code $issueCode)."
    }
    $apiKey = $match.Value
    $out = $null
    Mask $apiKey

    $createdDb = $false
    $wroteEnv = $false
    $wroteTlsKey = $false
    $wroteTlsCert = $false
    Step 'Done'
    Write-Host "The database $DbName and $EnvFile are ready."
    if ($Tls) {
        Write-Host "TLS is on. Clients are given this certificate to trust: $tlsCertFile"
        Write-Host "The private key next to it ($tlsKeyFile) stays on this computer: never share or commit it."
    }
    Write-Host ''
    Send-ApiKey $apiKey $ShowKey.IsPresent
    $apiKey = $null
    $next = 'demo/start.ps1'
    if ($OnWindows) { $next = 'demo\start.cmd' }
    if ($EnvFile -ne (Join-Path $Root 'backend\.env')) { $next += " -EnvFile `"$EnvFile`"" }
    Write-Host "Next: run $next, open the dashboard address it prints and paste the key."
}
catch {
    Write-Host "ERROR: $($_.Exception.Message)" -ForegroundColor Red
    $code = 1
}
finally {
    # Also runs after Ctrl+C.
    if ($wroteEnv -and (Test-Path -LiteralPath $EnvFile)) { Remove-Item -LiteralPath $EnvFile -Force }
    if ($wroteTlsKey -and (Test-Path -LiteralPath $tlsKeyFile)) { Remove-Item -LiteralPath $tlsKeyFile -Force }
    if ($wroteTlsCert -and (Test-Path -LiteralPath $tlsCertFile)) { Remove-Item -LiteralPath $tlsCertFile -Force }
    if ($createdDb) {
        $null = Invoke-AdminSql $psql "DROP DATABASE IF EXISTS :`"db`";`nDROP ROLE IF EXISTS :`"db`";" @("db=$DbName")
    }
    if ($createdDb -or $wroteEnv) {
        Write-Host 'Setup failed. What it had created was removed again, so it can simply be run again.'
        $code = 1
    }
    Restore-Env
}
exit $code
