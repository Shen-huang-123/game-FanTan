# Requires PowerShell 7. The generated block is the only part of README modified.
[CmdletBinding()]
param(
    [string]$CodexDirectory = $(if ($env:CODEX_HOME) { $env:CODEX_HOME } else { Join-Path ([Environment]::GetFolderPath('UserProfile')) '.codex' }),
    [switch]$IncludeCommitDate
)

$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$offset = [TimeSpan]::FromHours(8)
$dates = [Collections.Generic.HashSet[string]]::new()
$culture = [Globalization.CultureInfo]::InvariantCulture
$latest = [DateTimeOffset]::MinValue
$records = @{}
$legacy = @{}
$modernTurns = [Collections.Generic.HashSet[string]]::new()

function ProjectPath([string]$Path) {
    if (!$Path -or ![IO.Path]::IsPathFullyQualified($Path)) { return $false }
    $resolved = [IO.Path]::GetFullPath($Path)
    $comparison = if ($IsWindows) { [StringComparison]::OrdinalIgnoreCase } else { [StringComparison]::Ordinal }
    return $resolved.Equals($root, $comparison) -or
        $resolved.StartsWith($root + [IO.Path]::DirectorySeparatorChar, $comparison)
}

function RecordDate([DateTimeOffset]$Time) {
    [void]$dates.Add($Time.ToOffset($offset).ToString('yyyy-MM-dd', $culture))
}

foreach ($date in (git -C $root log --all --format=%aI)) {
    RecordDate ([DateTimeOffset]::Parse($date, $culture))
}
if ($LASTEXITCODE -ne 0) { throw 'Unable to read Git history.' }
if ($IncludeCommitDate) { RecordDate ([DateTimeOffset]::Now) }

foreach ($directory in 'sessions', 'archived_sessions') {
    $path = Join-Path $CodexDirectory $directory
    if (!(Test-Path -LiteralPath $path -PathType Container)) { continue }
    foreach ($file in (Get-ChildItem -LiteralPath $path -Filter '*.jsonl' -File -Recurse)) {
        $session = $file.BaseName
        $turn = ''
        $workingDirectory = ''
        $turnContexts = @{}
        $turnStarted = $null
        try {
            $stream = [IO.File]::Open($file.FullName, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]'ReadWrite, Delete')
        } catch [IO.IOException] {
            Write-Warning "Unable to read a Codex session log."
            continue
        }
        $reader = [IO.StreamReader]::new($stream)
        try {
            while ($null -ne ($line = $reader.ReadLine())) {
                if ($line -notmatch '"type":"(session_meta|turn_context|token_usage_record|token_count)"') { continue }
                try { $event = ConvertFrom-Json -InputObject $line -AsHashtable } catch { continue }
                $payload = $event.payload
                switch ($event.type) {
                    'session_meta' {
                        $session = $payload.id
                        $workingDirectory = $payload.cwd
                    }
                    'turn_context' {
                        $turn = $payload.turn_id
                        $workingDirectory = $payload.cwd
                        $turnStarted = [DateTimeOffset]$event.timestamp
                        if ($turn) { $turnContexts[$turn] = @{ cwd = $workingDirectory; started = $turnStarted } }
                    }
                    'token_usage_record' {
                        $id = $payload.turn_id
                        $context = if ($id -and $turnContexts.ContainsKey($id)) { $turnContexts[$id] } else { @{ cwd = $workingDirectory; started = $turnStarted } }
                        if (!(ProjectPath $context.cwd) -or !$payload.response_id -or !$payload.usage.total_tokens) { continue }
                        [void]$modernTurns.Add("$session/$id")
                        $records[$payload.response_id] = @{
                            time = [DateTimeOffset]$event.timestamp
                            started = $context.started
                            tokens = [long]$payload.usage.total_tokens
                        }
                    }
                    'event_msg' {
                        if ($payload.type -ne 'token_count' -or !$payload.info.last_token_usage.total_tokens -or !(ProjectPath $workingDirectory)) { continue }
                        $time = [DateTimeOffset]$event.timestamp
                        $legacy["$session/${turn}/$($time.ToString('o'))"] = @{
                            time = $time
                            started = $turnStarted
                            tokens = [long]$payload.info.last_token_usage.total_tokens
                            turn = "$session/$turn"
                        }
                    }
                }
            }
        } finally {
            $reader.Dispose()
        }
    }
}

$total = 0L
foreach ($entry in @($records.Values) + @($legacy.Values | Where-Object { !$modernTurns.Contains($_.turn) })) {
    $total += $entry.tokens
    $workDate = if ($entry.started) { $entry.started } else { $entry.time }
    RecordDate $workDate
    if ($entry.time -gt $latest) { $latest = $entry.time }
}

$readmePath = Join-Path $root 'README.md'
$readme = [IO.File]::ReadAllText($readmePath)
$pattern = '(?s)(<!-- project-stats:start -->).*?(<!-- project-stats:end -->)'
if ([regex]::Matches($readme, $pattern).Count -ne 1) { throw 'README must contain one project stats block.' }
if (!$total -and $readme -match '\*\*AI 协作累计用量[^\r\n]*\*\*[0-9,]+ Token\*\*') {
    Write-Warning 'No local project usage found. Existing README totals were preserved.'
    exit 0
}
$lineEnd = if ($readme.Contains("`r`n")) { "`r`n" } else { "`n" }
$stamp = if ($total) { $latest.ToOffset($offset).ToString('yyyy-MM-dd HH:mm:ss', $culture) + '（北京时间）' } else { '尚无可核对的本机 Codex 用量' }
$sortedDates = @($dates | Sort-Object)
$dateList = if ($sortedDates.Count) { $sortedDates -join '、' } else { '暂无记录' }
$stats = @(
    '<!-- project-stats:start -->'
    "**AI 协作累计用量（本机可核对）** · **$($total.ToString('N0', $culture)) Token**"
    ''
    "**实际操作天数** · **$($dates.Count) 天**（$dateList）"
    ''
    "用量记录更新至 $stamp"
    '<!-- project-stats:end -->'
) -join $lineEnd
$output = [regex]::Replace($readme, $pattern, [System.Text.RegularExpressions.MatchEvaluator]{ param($match) $stats })
if ($output -cne $readme) {
    [IO.File]::WriteAllText($readmePath, $output, [Text.UTF8Encoding]::new($false))
}
