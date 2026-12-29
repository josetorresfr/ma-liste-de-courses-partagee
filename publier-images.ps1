<#
.SYNOPSIS
  Construit les deux images du serveur (API et site) et les publie sur Docker Hub.

.DESCRIPTION
  Le numéro de version est lu dans le fichier VERSION, à côté de ce script. Pour publier une nouvelle version :
  changer ce numéro, faire un commit, lancer le script.

  Avant : enregistrer les changements dans Git, et se connecter une fois sur ce PC avec « docker login ».
  Demande Docker Desktop, Node.js 24 et Git pour Windows.

  Docker Hub crée chaque dépôt à la première publication, PUBLIC sauf réglage contraire du compte. Pour une image
  privée, créez d'abord le dépôt en privé sur https://hub.docker.com.

  Rien n'est publié si un test échoue ou si une des deux images ne se construit pas. Une version publiée ne change
  plus : le script refuse un numéro déjà pris. Les images ne contiennent ni mot de passe ni clé.

.EXAMPLE
  .\publier-images.ps1 -Essai    teste et construit, ne publie rien
  .\publier-images.ps1
  .\publier-images.ps1 -Plateformes linux/amd64,linux/arm64
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [ValidatePattern('^[a-z0-9]+$')]
    [string]$Compte = 'josetorrescourriel',
    [ValidateSet('linux/amd64', 'linux/arm64')]
    [string[]]$Plateformes = 'linux/amd64',
    [switch]$Essai
)

$ErrorActionPreference = 'Stop'
$versionFile = Join-Path $PSScriptRoot 'VERSION'
if (-not (Test-Path -LiteralPath $versionFile)) { throw 'Le fichier VERSION est introuvable : créez-le avec un numéro comme 1.0.0.' }
$Version = "$(Get-Content -LiteralPath $versionFile -Raw)".Trim()
if ($Version -notmatch '^[0-9]+\.[0-9]+\.[0-9]+$') { throw "Le fichier VERSION doit contenir un seul numéro comme 1.0.0, et non « $Version »." }

$images = @(
    @{ Nom = "$Compte/listecourses-api"; Fichier = 'application/server/Dockerfile' },
    @{ Nom = "$Compte/listecourses-web"; Fichier = 'application/edge/Dockerfile' }
)

function Assert-Success([string]$Etape) {
    if ($LASTEXITCODE -ne 0) { throw "$Etape : échec. Rien n'a été publié." }
}

function Test-Published([string]$Image) {
    # Windows PowerShell s'arrêterait sur le message d'erreur attendu ici
    $ErrorActionPreference = 'Continue'
    $answer = docker buildx imagetools inspect $Image 2>&1 | Out-String
    if ($LASTEXITCODE -eq 0) { return $true }
    # Sans réseau, on ne sait pas : mieux vaut s'arrêter que remplacer une version
    if ($answer -notmatch 'not found|does not exist|insufficient_scope|authorization failed') { throw "Docker Hub ne répond pas : $answer" }
    return $false
}

Push-Location $PSScriptRoot
try {
    $changes = git status --porcelain
    Assert-Success 'git status'
    if ($changes) {
        if (-not $Essai) { throw 'Des changements ne sont pas enregistrés dans Git : faites un commit, pour que les images correspondent au code.' }
        Write-Warning 'Des changements ne sont pas enregistrés dans Git : une vraie publication s''arrêterait ici.'
    }
    foreach ($image in $images) {
        if (Test-Published "$($image.Nom):$Version") { throw "$($image.Nom):$Version est déjà publiée : changez le numéro dans le fichier VERSION, puis faites un commit." }
    }

    Write-Host '>> Tests du site'
    Push-Location application/web
    try {
        npm ci --no-audit --no-fund; Assert-Success 'Installation des dépendances du site'
        npm run lint; Assert-Success 'Style du site'
        npm test; Assert-Success 'Tests du site'
    }
    finally { Pop-Location }

    Write-Host '>> Tests du serveur'
    $sh = Join-Path (git --exec-path) '..\..\..\bin\sh.exe'
    if (-not (Test-Path -LiteralPath $sh)) { throw 'sh.exe est introuvable : installez Git pour Windows.' }
    & $sh application/server/check.sh; Assert-Success 'Tests du serveur'

    # Les deux sont construites avant de publier la première ; le second passage reprend tout du cache
    $revision = git rev-parse HEAD
    $outputs = if ($Essai) { , 'type=cacheonly' } else { 'type=cacheonly', 'type=registry' }
    foreach ($output in $outputs) {
        foreach ($image in $images) {
            Write-Host ">> $(if ($output -eq 'type=registry') { 'Publication' } else { 'Construction' }) de $($image.Nom)"
            docker buildx build --platform ($Plateformes -join ',') -f $image.Fichier `
                -t "$($image.Nom):$Version" -t "$($image.Nom):latest" --output $output `
                --label "org.opencontainers.image.version=$Version" `
                --label "org.opencontainers.image.revision=$revision" .
            if ($LASTEXITCODE -ne 0) {
                if ($output -eq 'type=registry') { throw "Publication de $($image.Nom) : échec. Avez-vous fait « docker login » ?" }
                throw "Construction de $($image.Nom) : échec. Rien n'a été publié."
            }
        }
    }
}
finally { Pop-Location }

if ($Essai) { Write-Host 'Essai terminé : rien n''a été publié.' -ForegroundColor Green }
else {
    Write-Host "Version $Version publiée :" -ForegroundColor Green
    foreach ($image in $images) { Write-Host "  https://hub.docker.com/r/$($image.Nom)" }
}
