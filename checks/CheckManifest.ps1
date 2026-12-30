param(
  [string]$Apk = "$PSScriptRoot/../app/build/outputs/apk/debug/app-debug.apk",
  [string]$Aapt = "$env:ANDROID_HOME/build-tools/36.0.0/aapt.exe"
)
$ErrorActionPreference = 'Stop'
$manifest = & $Aapt dump permissions $Apk
if ($LASTEXITCODE -ne 0 -or $manifest -notcontains 'package: dev.harbor') {
  throw 'Expected the compiled Harbor APK'
}
foreach ($permission in 'INTERNET','ACCESS_NETWORK_STATE','RECEIVE_BOOT_COMPLETED') {
  if ($manifest -notcontains "uses-permission: name='android.permission.$permission'") {
    throw "Missing permission for connected, persistent filter updates: $permission"
  }
}
Write-Output 'Harbor APK has the required filter update permissions.'
