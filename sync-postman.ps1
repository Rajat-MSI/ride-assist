# sync-postman.ps1
# Syncs ride-assist.json to your Postman collection via the Postman API.
# Usage: .\sync-postman.ps1
# Or run automatically on file change using: .\sync-postman.ps1 -Watch

param(
    [switch]$Watch
)

# ─── CONFIG ────────────────────────────────────────────────────────────────────
$POSTMAN_API_KEY    = "PMAK-6ade03623909c90001040815-0e30345d7483d5fe3debc0ac37aa554138"       # Replace with your Postman API key
$COLLECTION_UID     = "55420d7d-25b7-4004-b885-c63ea576fd20"         # Replace with your collection UID
$COLLECTION_FILE    = "$PSScriptRoot\ride-assist.json"
# ───────────────────────────────────────────────────────────────────────────────

function Sync-ToPostman {
    Write-Host "[$(Get-Date -Format 'HH:mm:ss')] Syncing ride-assist.json to Postman..." -ForegroundColor Cyan

    $collectionJson = Get-Content -Raw -Path $COLLECTION_FILE
    $collectionObj  = $collectionJson | ConvertFrom-Json

    $body = @{ collection = $collectionObj } | ConvertTo-Json -Depth 20

    try {
        $response = Invoke-RestMethod `
            -Uri "https://api.getpostman.com/collections/$COLLECTION_UID" `
            -Method PUT `
            -Headers @{ "X-Api-Key" = $POSTMAN_API_KEY; "Content-Type" = "application/json" } `
            -Body $body

        Write-Host "[$(Get-Date -Format 'HH:mm:ss')] ✅ Postman collection updated: $($response.collection.name)" -ForegroundColor Green
    }
    catch {
        Write-Host "[$(Get-Date -Format 'HH:mm:ss')] ❌ Failed to update Postman: $_" -ForegroundColor Red
    }
}

if ($Watch) {
    Write-Host "👀 Watching $COLLECTION_FILE for changes... (Ctrl+C to stop)" -ForegroundColor Yellow

    $watcher = New-Object System.IO.FileSystemWatcher
    $watcher.Path   = Split-Path $COLLECTION_FILE
    $watcher.Filter = Split-Path $COLLECTION_FILE -Leaf
    $watcher.NotifyFilter = [System.IO.NotifyFilters]::LastWrite
    $watcher.EnableRaisingEvents = $true

    $lastSync = [DateTime]::MinValue

    while ($true) {
        $event = Wait-Event -SourceIdentifier "FileChanged" -Timeout 1

        $changed = $watcher.WaitForChanged([System.IO.WatcherChangeTypes]::Changed, 500)
        if (-not $changed.TimedOut) {
            # Debounce: skip if synced in the last 2 seconds
            if (([DateTime]::Now - $lastSync).TotalSeconds -gt 2) {
                Start-Sleep -Milliseconds 300   # Let the file finish writing
                Sync-ToPostman
                $lastSync = [DateTime]::Now
            }
        }
    }
}
else {
    # One-shot sync
    Sync-ToPostman
}
