# Read-only consistency check. An evidence link covers a predicate, never a whole scenario.
param([string]$Reports)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$docs = Join-Path $root 'docs'
$tests = Join-Path $root 'src/test/java/com/zerored/gmie'
$scenarioFile = 'testing/gmie-01.md'
$inventory = @{}

function Assert-RegisterIds([string]$File, [string]$Prefix, [int]$First, [int]$Last) {
    $text = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $docs $File)
    $pattern = '(?m)^(?:\||## )(' + $Prefix + '\d+)(?=[ |])'
    foreach ($hit in [regex]::Matches($text, $pattern)) {
        $id = $hit.Groups[1].Value
        if ($inventory.ContainsKey($id)) { throw "Duplicate $id in $File" }
        $inventory.Add($id, $File)
    }
    foreach ($number in $First..$Last) {
        $id = $Prefix + $number.ToString('00')
        if (!$inventory.ContainsKey($id)) { throw "Missing $id in $File" }
    }
}

Assert-RegisterIds 'requirements/gmie-01.md' R 1 11
Assert-RegisterIds 'status/gmie-01.md' F 1 35
Assert-RegisterIds 'data-providers/gmie-01.md' D 1 13
Assert-RegisterIds 'data-providers/gmie-01.md' I 1 14
Assert-RegisterIds 'financial-research/gmie-01.md' E 1 24
Assert-RegisterIds 'financial-research/gmie-01.md' C 21 28
Assert-RegisterIds 'financial-research/gmie-01.md' S 1 8
Assert-RegisterIds 'financial-research/methods.md' T 11 46
Assert-RegisterIds 'financial-research/methods.md' U 1 8
Assert-RegisterIds $scenarioFile P 1 100
Assert-RegisterIds $scenarioFile X 1 7
Assert-RegisterIds $scenarioFile N 1 9
Assert-RegisterIds $scenarioFile M 1 76

$classes = @(Get-ChildItem -Recurse -File -LiteralPath $tests -Filter '*.java' | Select-Object -ExpandProperty BaseName)
$passed = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::Ordinal)
if ($Reports) {
    $files = @(Get-ChildItem -LiteralPath $Reports -File -Filter 'TEST-com.zerored.gmie.*.xml')
    if (!$files) { throw 'No GMIE Surefire reports' }
    foreach ($file in $files) {
        $report = [System.Xml.XmlDocument]::new()
        $reader = [System.Xml.XmlReader]::Create($file.FullName, [System.Xml.XmlReaderSettings]::new())
        try { $report.Load($reader) } finally { $reader.Dispose() }
        foreach ($case in $report.SelectNodes('/testsuite/testcase')) {
            if ($case.SelectSingleNode('failure|error|skipped')) { throw "Non-passing case in $($file.Name)" }
            $class = $case.GetAttribute('classname').Split('.')[-1]
            $method = $case.GetAttribute('name') -replace '[\[(].*$', ''
            [void]$passed.Add("$class.$method")
        }
    }
}

foreach ($line in Get-Content -Encoding UTF8 -LiteralPath (Join-Path $docs 'status/gmie-01.md')) {
    if ($line -cnotmatch '^\|F\d+ ') { continue }
    $fields = $line.Split('|')
    if ($fields.Length -ne 5 -or $fields[1] -cnotmatch '^F\d+ P\d (R\d+) G\d+$' -or
        !$inventory.ContainsKey($Matches[1]) -or !$fields[2].Trim() -or !$fields[3].Trim()) {
        throw "Missing requirement, disposition or acceptance for $($fields[1])"
    }
}

$links = 0
$pending = 0
foreach ($line in Get-Content -Encoding UTF8 -LiteralPath (Join-Path $docs $scenarioFile)) {
    if ($line -cmatch '^\|M\d+\|') {
        $reaction = $line.Split('|')
        if ($reaction.Length -ne 5 -or !$reaction[2].Trim() -or !$reaction[3].Trim()) {
            throw "Missing reaction case or oracle for $($reaction[1])"
        }
        continue
    }
    if ($line -cnotmatch '^\|[PXN]\d+\|') { continue }
    $cells = $line.Split('|')
    if ($cells.Length -ne 8 -or $cells[2] -cnotmatch '^R\d+$' -or !$inventory.ContainsKey($cells[2]) -or
        !$cells[3].Trim() -or !$cells[4].Trim() -or $cells[5] -cnotin $classes) {
        throw "Incomplete trace for $($cells[1])"
    }
    if ($cells[6] -ceq 'Pending') { $pending++; continue }
    $evidence = $cells[6].Trim([char]96)
    if ($evidence -cnotmatch '^[A-Za-z0-9]+Test\.[A-Za-z0-9]+$' -or ($Reports -and !$passed.Contains($evidence))) {
        throw "Unverified trace for $($cells[1]) to $evidence"
    }
    $links++
}

Write-Output "GMIE-01 core IDs=$($inventory.Count) baseline links=$links pending baseline links=$pending reports checked=$([bool]$Reports)"
