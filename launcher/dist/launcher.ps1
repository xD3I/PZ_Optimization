<#
.SYNOPSIS
Puts the PZ Optimization launcher on this computer (Windows), with an entry in the Start menu, and starts it.

.DESCRIPTION
  irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.ps1 | iex

  -Dir <folder>   the game's folder (the one with projectzomboid.jar), when it is not found by itself
  -Zip <file>     pzopt-launcher.zip from a release instead of downloading it
  -Tag <release>  that release instead of the latest
  -NoStart        do not start it
  -Uninstall      remove it again (also: Windows Settings > Apps); the game, saves, worktrees and PZ Optimization stay as they are

No administrator rights, nothing outside your user folder, the game is not touched. Windows PowerShell 5.1 or newer.
#>
param([string]$Dir, [string]$Zip, [string]$Tag, [switch]$NoStart, [switch]$Uninstall, [switch]$Pause)
# in a scriptblock: "irm | iex" runs in the player's own window, which "exit" would close and settings would stay in
& {
  $ErrorActionPreference = 'Stop'
  $ProgressPreference = 'SilentlyContinue'      # the bar makes Windows PowerShell's downloads many times slower
  $releases = 'https://github.com/xD3I/PZ_Optimization/releases'
  $own = Join-Path $env:LOCALAPPDATA 'pzopt-launcher'
  $app = Join-Path $own 'app'
  $link = Join-Path ([Environment]::GetFolderPath('Programs')) 'PZ Optimization.lnk'
  $entry = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\pzopt-launcher'
  $tmp = Join-Path ([IO.Path]::GetTempPath()) ('pzopt-launcher-' + [Guid]::NewGuid().ToString('N'))
  try {
    if ($Uninstall) {
      if (Test-Path -LiteralPath $app) {
        # in use = its jar cannot be renamed
        $jar = Join-Path $app 'pzopt-launcher.jar'
        if (Test-Path -LiteralPath $jar) { try { Rename-Item -LiteralPath $jar 'pzopt-launcher.jar.old' } catch { throw 'the launcher is open: close it, then try again' } }
        Remove-Item -LiteralPath $app -Recurse -Force
      }
      foreach ($n in 'installer', 'lwjgl.jar', 'launch.log', 'crash.log') { Remove-Item -LiteralPath (Join-Path $own $n) -Recurse -Force -ErrorAction SilentlyContinue }
      Remove-Item -LiteralPath $link -Force -ErrorAction SilentlyContinue
      Remove-Item -LiteralPath $entry -Recurse -Force -ErrorAction SilentlyContinue
      Write-Host 'The launcher is removed. PZ Optimization, your saves and your worktrees are untouched.'
      return
    }
    [void](New-Item -ItemType Directory -Force -Path $tmp)
    if (-not $Zip) {
      # GitHub needs TLS 1.2; Windows PowerShell 5.1 on older Windows offers 1.0 / 1.1 only by default
      [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
      $url = if ($Tag) { "$releases/download/$Tag/pzopt-launcher.zip" } else { "$releases/latest/download/pzopt-launcher.zip" }
      $Zip = Join-Path $tmp 'pzopt-launcher.zip'
      Write-Host "downloading $url"
      Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $Zip
    } else { $Zip = (Resolve-Path -LiteralPath $Zip).ProviderPath }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($Zip, (Join-Path $tmp 'x'))
    $new = [IO.Path]::Combine($tmp, 'x', 'pzopt-launcher')
    if (-not (Test-Path -LiteralPath (Join-Path $new 'pzopt-launcher.jar'))) { throw "$Zip is not the launcher" }

    [void](New-Item -ItemType Directory -Force -Path $app)
    if ($Dir) {
      $Dir = (Resolve-Path -LiteralPath $Dir).ProviderPath
      if (-not (Test-Path -LiteralPath (Join-Path $Dir 'projectzomboid.jar')) -and -not (Test-Path -LiteralPath ([IO.Path]::Combine($Dir, 'zombie', 'core', 'Core.class')))) { throw "no Project Zomboid in $Dir" }
      [IO.File]::WriteAllText((Join-Path $app 'game.txt'), $Dir + "`r`n", (New-Object Text.UTF8Encoding $false))
    }
    foreach ($f in Get-ChildItem -LiteralPath $new -File) {
      $to = Join-Path $app $f.Name
      # an open launcher holds its jar: the starter puts the new one in place the next time (as after an update). Removed first:
      # Windows refuses that for a file in use, but would let it be written over under the running launcher.
      try { if (Test-Path -LiteralPath $to) { Remove-Item -LiteralPath $to -Force }; Copy-Item -LiteralPath $f.FullName $to; Remove-Item -LiteralPath "$to.new" -Force -ErrorAction SilentlyContinue }
      catch { if ($f.Name -ne 'pzopt-launcher.jar') { throw }; Copy-Item -LiteralPath $f.FullName "$to.new" -Force; $NoStart = $true; Write-Host 'The launcher is open: close it and start it again for the new version.' }
    }

    $icon = Join-Path $app 'app.ico'
    $s = (New-Object -ComObject WScript.Shell).CreateShortcut($link)
    $s.TargetPath = Join-Path $app 'pzopt-launcher.cmd'
    $s.WorkingDirectory = $app
    $s.IconLocation = $icon
    $s.WindowStyle = 7                          # the console that starts it stays out of sight
    $s.Description = 'Launcher for Project Zomboid with PZ Optimization'
    $s.Save()
    [void](New-Item -Path $entry -Force)
    $values = @{ DisplayName = 'PZ Optimization launcher'; DisplayIcon = $icon; Publisher = 'PZ_Optimization'; InstallLocation = $app
      UninstallString = "powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$(Join-Path $app 'launcher.ps1')`" -Uninstall -Pause" }
    foreach ($k in $values.Keys) { Set-ItemProperty -LiteralPath $entry -Name $k -Value $values[$k] }
    foreach ($k in 'NoModify', 'NoRepair') { Set-ItemProperty -LiteralPath $entry -Name $k -Value 1 -Type DWord }
    Write-Host 'The launcher is installed: "PZ Optimization" in your Start menu.'
    if (-not $NoStart) { Start-Process -FilePath $s.TargetPath -WorkingDirectory $app -WindowStyle Minimized }
  } catch { Write-Host "error: $($_.Exception.Message)" -ForegroundColor Red; $global:LASTEXITCODE = 1 }
  finally {
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    if ($Pause) { [void](Read-Host 'Press Enter to close') }
  }
}
