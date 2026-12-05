# Rilascio di Moneta: test, APK firmato, tag e GitHub Release con le note di CHANGELOG.md.
# Uso:  powershell -ExecutionPolicy Bypass -File scripts/rilascia.ps1 [-Prova]
# -Prova si ferma dopo build e verifica della firma, senza tag né pubblicazione.
param([switch]$Prova)

$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$Repo = 'leafranger/Moneta'

function Fail([string]$msg) { Write-Host "ERRORE: $msg" -ForegroundColor Red; exit 1 }

# Versione da app/build.gradle.kts
$gradle = Get-Content app/build.gradle.kts -Raw
if ($gradle -notmatch 'versionName = "(\d+\.\d+\.\d+)"') { Fail 'versionName (X.Y.Z) non trovato in app/build.gradle.kts' }
$version = $Matches[1]
if ($gradle -notmatch 'versionCode = (\d+)') { Fail 'versionCode non trovato in app/build.gradle.kts' }
$code = $Matches[1]
$tag = "v$version"
Write-Host "Moneta $version (versionCode $code)" -ForegroundColor Cyan

# Segreti dal file .env della radice (ignorato da git), se non sono già variabili d'ambiente
if (Test-Path .env) {
    foreach ($riga in Get-Content .env -Encoding UTF8) {
        $riga = $riga.Trim()
        if (-not $riga -or $riga.StartsWith('#') -or -not $riga.Contains('=')) { continue }
        $nome = $riga.Substring(0, $riga.IndexOf('=')).Trim()
        $valore = $riga.Substring($riga.IndexOf('=') + 1).Trim().Trim('"').Trim("'")
        if ($valore -and -not [Environment]::GetEnvironmentVariable($nome)) { [Environment]::SetEnvironmentVariable($nome, $valore) }
    }
}

# Controlli prima di compilare
if (git status --porcelain --untracked-files=no) { Fail 'Ci sono modifiche non salvate: fai commit prima di rilasciare' }
if (-not $env:MONETA_GITHUB_TOKEN) { Fail 'Manca MONETA_GITHUB_TOKEN (token di sola lettura per gli aggiornamenti)' }
if (-not $env:MONETA_KEYSTORE_PASSWORD) { Fail 'Manca MONETA_KEYSTORE_PASSWORD' }
$keystore = if ($env:MONETA_KEYSTORE_PATH) { $env:MONETA_KEYSTORE_PATH } else { Join-Path $env:USERPROFILE '.moneta\moneta-release.jks' }
if (-not (Test-Path $keystore)) { Fail "Chiave di firma non trovata: $keystore" }
if (git tag -l $tag) { Fail "Il tag $tag esiste già: alza la versione" }
if (git ls-remote --tags origin "refs/tags/$tag") { Fail "Il tag $tag esiste già su GitHub: alza la versione" }

# Note della versione da CHANGELOG.md
$righe = Get-Content CHANGELOG.md -Encoding UTF8
$inizio = -1
for ($i = 0; $i -lt $righe.Count; $i++) { if ($righe[$i] -match ('^## \[' + [regex]::Escape($version) + '\]')) { $inizio = $i; break } }
if ($inizio -lt 0) { Fail "CHANGELOG.md non ha la sezione ## [$version]" }
$note = @()
for ($i = $inizio + 1; $i -lt $righe.Count; $i++) { if ($righe[$i] -match '^## ') { break }; $note += $righe[$i] }
$note = ($note -join [Environment]::NewLine).Trim()
if (-not $note) { Fail "La sezione ## [$version] di CHANGELOG.md è vuota" }

$ramo = (git rev-parse --abbrev-ref HEAD).Trim()
if ($ramo -ne 'main') {
    Write-Host "Attenzione: il ramo è $ramo, non main" -ForegroundColor Yellow
    if (-not $Prova) {
        $ok = Read-Host "Pubblicare dal ramo $ramo? (s/N)"
        if ($ok -ne 's') { Fail 'Rilascio annullato' }
    }
}

# Test e APK firmato
& .\gradlew.bat :ezb-api:test :app:testDebugUnitTest :app:assembleRelease
if ($LASTEXITCODE -ne 0) { Fail 'Test o build non riusciti' }
$apk = 'app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $apk)) { Fail 'APK firmato non trovato (la build ha prodotto solo quello non firmato?)' }

$sdk = ((Get-Content local.properties | Where-Object { $_ -like 'sdk.dir=*' }) -replace '^sdk.dir=', '') -replace '\\:', ':' -replace '\\\\', '\'
$buildTools = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory | Sort-Object { [version]($_.Name -replace '[^\d.].*$', '') } -Descending | Select-Object -First 1
$apksigner = Join-Path $buildTools.FullName 'apksigner.bat'
& $apksigner verify --print-certs $apk
if ($LASTEXITCODE -ne 0) { Fail 'Firma dell APK non valida' }

Write-Host ''
Write-Host "Note della release $($tag):" -ForegroundColor Cyan
Write-Host $note
if ($Prova) { Write-Host ''; Write-Host 'Prova riuscita: niente tag e niente pubblicazione.' -ForegroundColor Green; exit 0 }

# Tag e push. Se qualcosa fallisce da qui in poi, si torna indietro (tag e bozza) e si può rilanciare.
$token = $env:MONETA_GITHUB_PUBLISH_TOKEN
if (-not $token) {
    $cred = 'protocol=https', 'host=github.com', '' | git credential fill
    $token = (($cred | Where-Object { $_ -like 'password=*' }) -replace '^password=', '')
}
if (-not $token) { Fail 'Nessuna credenziale per pubblicare: imposta MONETA_GITHUB_PUBLISH_TOKEN' }
$headers = @{ Authorization = "Bearer $token"; Accept = 'application/vnd.github+json'; 'X-GitHub-Api-Version' = '2022-11-28' }

git tag -a $tag -m "Moneta $version"
if ($LASTEXITCODE -ne 0) { Fail 'Tag non creato' }
git push origin $ramo $tag
if ($LASTEXITCODE -ne 0) { git tag -d $tag | Out-Null; Fail 'Push non riuscito: tag locale tolto, puoi rilanciare' }

$release = $null
try {
    # Prima come bozza (l'app ignora le bozze), poi l'APK, infine la pubblicazione
    $corpo = @{ tag_name = $tag; name = "Moneta $version"; body = $note; draft = $true; prerelease = $false } | ConvertTo-Json
    $release = Invoke-RestMethod -Method Post -Uri "https://api.github.com/repos/$Repo/releases" -Headers $headers `
        -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($corpo))

    $nome = "moneta-$version.apk"
    Invoke-RestMethod -Method Post -Uri "https://uploads.github.com/repos/$Repo/releases/$($release.id)/assets?name=$nome" `
        -Headers $headers -ContentType 'application/vnd.android.package-archive' -InFile $apk | Out-Null

    $pubblica = @{ draft = $false } | ConvertTo-Json
    $release = Invoke-RestMethod -Method Patch -Uri "https://api.github.com/repos/$Repo/releases/$($release.id)" -Headers $headers `
        -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($pubblica))
} catch {
    $motivo = $_.Exception.Message
    if ($release) { try { Invoke-RestMethod -Method Delete -Uri "https://api.github.com/repos/$Repo/releases/$($release.id)" -Headers $headers | Out-Null } catch { } }
    git push origin ":refs/tags/$tag" | Out-Null
    git tag -d $tag | Out-Null
    Fail "Pubblicazione non riuscita ($motivo): bozza e tag tolti, puoi rilanciare"
}

Write-Host ''
Write-Host "Pubblicata: $($release.html_url)" -ForegroundColor Green
