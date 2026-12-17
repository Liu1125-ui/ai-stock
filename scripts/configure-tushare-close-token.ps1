#requires -Version 7.0
[CmdletBinding()]
param([switch]$Check, [switch]$Replace)

$ErrorActionPreference = 'Stop'
$directory = Join-Path (Split-Path $PSScriptRoot -Parent) 'runtime/tushare-close-secrets'
$file = Join-Path $directory 'token'
if ($Check) {
    if (Test-Path -LiteralPath $file -PathType Leaf) {
        Write-Host '本机 Tushare 凭据文件已存在。'
    } else {
        Write-Host '本机 Tushare 凭据尚未配置。'
    }
    return
}

if ((Test-Path -LiteralPath $file) -and -not $Replace) {
    throw '已有凭据文件。需要替换时请明确使用 -Replace。'
}
Write-Host '此操作为后台只读取数保存一份受本机权限保护的 Tushare Token。'
Write-Host '配置凭据本身不会打开调度开关。'
$secure = Read-Host '请粘贴 Token 然后按回车' -AsSecureString
$bstr = [IntPtr]::Zero
$temporary = $null
$value = $null
try {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    $value = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr).Trim()
    if ($value -cnotmatch '^[A-Za-z0-9_-]{24,256}$') { throw 'Token 格式不正确。' }
    [IO.Directory]::CreateDirectory($directory) | Out-Null
    $temporary = Join-Path $directory ('token.' + [guid]::NewGuid().ToString('N') + '.tmp')
    [IO.File]::Open($temporary, [IO.FileMode]::CreateNew).Dispose()
    $owner = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $system = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
    $acl = [Security.AccessControl.FileSecurity]::new()
    $acl.SetOwner($owner)
    $acl.SetAccessRuleProtection($true, $false)
    foreach ($account in @($owner, $system)) {
        $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($account, 'FullControl', 'Allow'))
    }
    Set-Acl -LiteralPath $temporary -AclObject $acl
    [IO.File]::WriteAllText($temporary, $value, [Text.UTF8Encoding]::new($false))
    [IO.File]::Move($temporary, $file, $Replace.IsPresent)
    Write-Host '本机凭据已保存。'
} finally {
    $value = $null
    if ($bstr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
    $secure.Dispose()
    if ($temporary -and [IO.File]::Exists($temporary)) { [IO.File]::Delete($temporary) }
}
