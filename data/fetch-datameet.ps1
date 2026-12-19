# Downloads the datameet/railways dataset (CC0) at the exact version the importer was checked against,
# and verifies every file's SHA-256. Run from the repository root:
#   powershell -ExecutionPolicy Bypass -File data\fetch-datameet.ps1
$ErrorActionPreference = 'Stop'

$commit = 'e0c538a1e41ae5eace454d2818902e1065608e16'
$expected = @{
    'stations.json'  = '9bd5e1da3a859e5359a95f40b6009aa468efb177da4faac57ffdcd7daeb4df18'
    'trains.json'    = 'e434d9c56016ccdf2291ccd446586ef87a7fab101084efa5f68871ab27800167'
    'schedules.json' = '105d63816acb177eac30a7d156eb2d312625a42ddebd273edee810d2989878ec'
}
$target = Join-Path $PSScriptRoot 'raw\datameet'
New-Item -ItemType Directory -Force -Path $target | Out-Null

foreach ($file in $expected.Keys) {
    $path = Join-Path $target $file
    $have = if (Test-Path $path) { (Get-FileHash -Algorithm SHA256 $path).Hash.ToLower() } else { '' }
    if ($have -eq $expected[$file]) {
        Write-Host "$file already present and verified"
        continue
    }
    $url = "https://raw.githubusercontent.com/datameet/railways/$commit/$file"
    Write-Host "Downloading $file ..."
    Invoke-WebRequest -Uri $url -OutFile $path -UseBasicParsing
    $actual = (Get-FileHash -Algorithm SHA256 $path).Hash.ToLower()
    if ($actual -ne $expected[$file]) {
        Remove-Item $path
        throw "$file does not match the expected checksum; it was deleted. Expected $($expected[$file]), got $actual."
    }
    Write-Host "$file verified"
}
Write-Host "Dataset ready in $target"
