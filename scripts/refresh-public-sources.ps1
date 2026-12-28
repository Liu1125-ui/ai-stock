$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$env:PYTHONPATH = Join-Path $root 'runtime\akshare-feasibility-20261201\deps'
$env:PYTHONIOENCODING = 'utf-8'
$env:PYTHONWARNINGS = 'ignore'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$python = 'D:\DSH\Data\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe'
$script = Join-Path $root 'runtime\h10\refresh_public_sources.py'
$log = Join-Path $root 'runtime\h10\refresh.log'
$importScript = Join-Path $root 'scripts\import_public_sources.py'
$importLog = Join-Path $root 'runtime\h11\import.log'
$command = '"' + $python + '" -u "' + $script + '" > "' + $log + '" 2>&1'
cmd /c $command
$code = $LASTEXITCODE
Get-Content $log -Encoding UTF8 -Tail 12
if ($code -ne 0) { exit $code }
$importCommand = '"' + $python + '" -u "' + $importScript + '" > "' + $importLog + '" 2>&1'
cmd /c $importCommand
$importCode = $LASTEXITCODE
Get-Content $importLog -Encoding UTF8 -Tail 20
exit $importCode
