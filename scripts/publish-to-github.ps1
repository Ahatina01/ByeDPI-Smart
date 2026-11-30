<#
.SYNOPSIS
    Publishes ByeDPI Smart to a private GitHub repository and waits for CI.

.DESCRIPTION
    Fully automated, no git required:
      1. Creates (or reuses) a private repository via the GitHub REST API.
      2. Uploads every project file through the Git Data API
         (blobs -> tree -> commit -> ref update).
      3. The push triggers the "Build APK" workflow automatically.
      4. Waits for the run to finish and downloads APK artifacts locally.

    Run it yourself on your own machine (PowerShell 5.1+ / 7+):
        $env:GITHUB_TOKEN = "<your-token>"     # classic PAT: scope `repo`
        .\scripts\publish-to-github.ps1

    The token is read from the environment variable only; nothing is logged.
    Source files are sent ONLY to your GitHub account.

.PARAMETER RepoName
    Repository name, default: byedpi-smart

.PARAMETER Owner
    GitHub login. Default: the account that owns the token.

.PARAMETER WaitMinutes
    Max time to wait for the CI run, default: 40

.PARAMETER SkipUpload
    Only create the repo and skip file upload (debugging).

.EXAMPLE
    $env:GITHUB_TOKEN = "<token>"
    .\scripts\publish-to-github.ps1
#>
[CmdletBinding()]
param(
    [string]$RepoName = 'byedpi-smart',
    [string]$Owner = '',
    [int]$WaitMinutes = 40,
    [switch]$SkipUpload
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$ProgressPreference = 'SilentlyContinue'

$Api = 'https://api.github.com'
$Token = $env:GITHUB_TOKEN
if ([string]::IsNullOrWhiteSpace($Token)) {
    throw "Set the token first: `$env:GITHUB_TOKEN = '<your-token>' (classic PAT with scope 'repo')"
}
$Headers = @{
    Authorization = "Bearer $Token"
    Accept        = 'application/vnd.github+json'
}

function Invoke-GH {
    param(
        [Parameter(Mandatory)][string]$Method,
        [Parameter(Mandatory)][string]$Path,
        $Body
    )
    $uri = "$Api$Path"
    try {
        if ($null -ne $Body) {
            # Explicit UTF-8 bytes: PowerShell 5.1 otherwise mangles non-ASCII
            # (e.g. the proxytest_türkiye.sites asset path).
            $jsonBytes = [Text.Encoding]::UTF8.GetBytes(
                ($Body | ConvertTo-Json -Depth 100 -Compress))
            return Invoke-RestMethod -Method $Method -Uri $uri -Headers $Headers `
                -Body $jsonBytes -ContentType 'application/json; charset=utf-8'
        }
        return Invoke-RestMethod -Method $Method -Uri $uri -Headers $Headers
    } catch {
        $resp = $_.Exception.Response
        $status = if ($resp) { $resp.StatusCode.value__ } else { 0 }
        throw "GitHub API $Method $Path failed (HTTP $status): $($_.ErrorDetails.Message)"
    }
}

$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Write-Host "Project root: $ProjectRoot"

# ---------------------------------------------------------------- owner
if (-not $Owner) {
    $me = Invoke-GH -Method Get -Path '/user'
    $Owner = $me.login
}
Write-Host "Owner: $Owner"

# ---------------------------------------------------------------- repo
Write-Host "Ensuring private repository $Owner/$RepoName ..."
try {
    $null = Invoke-GH -Method Post -Path '/user/repos' -Body @{
        name        = $RepoName
        private     = $true
        description = 'ByeDPI Smart - automatic ByeDPI configuration optimizer for Android'
    }
    Write-Host "  created"
} catch {
    if ($_.Exception.Message -match '422') {
        Write-Host "  already exists, reusing"
    } else {
        throw
    }
}

# ---------------------------------------------------------------- files
if (-not $SkipUpload) {
    $files = Get-ChildItem -Path $ProjectRoot -Recurse -File |
        Where-Object {
            $_.FullName -notmatch '\\.git\\' -and
            $_.FullName -notmatch '\\.gradle\\' -and
            $_.FullName -notmatch '\\build\\' -and
            $_.FullName -notmatch '\\jniLibs\\'
        }

    Write-Host "Uploading $($files.Count) files via Git Data API ..."
    $treeItems = @()
    $index = 0
    foreach ($file in $files) {
        $index++
        $relative = $file.FullName.Substring($ProjectRoot.Length + 1).Replace('\', '/')
        $bytes = [IO.File]::ReadAllBytes($file.FullName)
        $b64 = [Convert]::ToBase64String($bytes)

        $blob = Invoke-GH -Method Post -Path "/repos/$Owner/$RepoName/git/blobs" -Body @{
            content  = $b64
            encoding = 'base64'
        }
        $treeItems += @{ path = $relative; mode = '100644'; type = 'blob'; sha = $blob.sha }
        Write-Host ("  [{0}/{1}] {2}" -f $index, $files.Count, $relative)
        Start-Sleep -Milliseconds 60   # gentle on the API
    }

    $tree = Invoke-GH -Method Post -Path "/repos/$Owner/$RepoName/git/trees" -Body @{ tree = $treeItems }
    Write-Host "Tree created: $($tree.sha)"

    $commit = Invoke-GH -Method Post -Path "/repos/$Owner/$RepoName/git/commits" -Body @{
        message = "ByeDPI Smart v1.0.0 - initial import (agent)"
        tree    = $tree.sha
    }
    Write-Host "Commit created: $($commit.sha)"

    # Move main to the new commit (create the ref if the repo was empty).
    try {
        $null = Invoke-GH -Method Patch -Path "/repos/$Owner/$RepoName/git/refs/heads/main" -Body @{
            sha   = $commit.sha
            force = $true
        }
        Write-Host "main updated"
    } catch {
        if ($_.Exception.Message -match '404') {
            $null = Invoke-GH -Method Post -Path "/repos/$Owner/$RepoName/git/refs" -Body @{
                ref = 'refs/heads/main'
                sha = $commit.sha
            }
            Write-Host "main created"
        } else {
            throw
        }
    }
}

# ---------------------------------------------------------------- CI
Write-Host "Waiting for the Build APK workflow ..."
$runId = $null
$deadline = (Get-Date).AddMinutes($WaitMinutes)
while ((Get-Date) -lt $deadline) {
    try {
        $runs = Invoke-GH -Method Get -Path "/repos/$Owner/$RepoName/actions/runs?per_page=1"
        if ($runs.workflow_runs -and $runs.workflow_runs.Count -gt 0) {
            $run = $runs.workflow_runs[0]
            $runId = $run.id
            if ($run.status -eq 'completed') {
                Write-Host "Run $runId completed: $($run.conclusion)"
                break
            }
            Write-Host "  run $runId status: $($run.status) ..."
        } else {
            Write-Host "  no runs yet ..."
        }
    } catch {
        Write-Host "  (transient) $($_.Exception.Message)"
    }
    Start-Sleep -Seconds 20
}
if (-not $runId) {
    Write-Warning "No CI run detected; check the Actions tab manually."
    exit 0
}

# ---------------------------------------------------------------- artifacts
$artifacts = Invoke-GH -Method Get -Path "/repos/$Owner/$RepoName/actions/runs/$runId/artifacts"
if (-not $artifacts.artifacts -or $artifacts.artifacts.Count -eq 0) {
    Write-Warning "Run finished but produced no artifacts."
    exit 0
}

$dest = Join-Path $ProjectRoot 'artifacts'
New-Item -ItemType Directory -Force -Path $dest | Out-Null
foreach ($artifact in $artifacts.artifacts) {
    $target = Join-Path $dest ($artifact.name + '.zip')
    Write-Host "Downloading $($artifact.name) -> $target"
    Invoke-WebRequest -Uri "$Api/repos/$Owner/$RepoName/actions/artifacts/$($artifact.id)/zip" `
        -Headers $Headers -OutFile $target
}

Write-Host ""
Write-Host "Done. APK artifacts are in: $dest"
Write-Host "  universal debug APK: apk-debug-universal.zip -> install on your phone"
Write-Host "  release (unsigned): apk-release-universal-unsigned.zip"
Write-Host "  gradle wrapper jar: gradle-wrapper-jar.zip"
