@echo off
rem Starts the PZ Optimization launcher with the game's own Java and LWJGL (Windows).
rem Finds the game: %PZ_GAME_DIR%, else game.txt beside this file (launcher.ps1 -Dir writes it), else the Steam libraries.
rem build.sh gives this file Windows line ends: cmd loses its labels without them.
setlocal EnableExtensions DisableDelayedExpansion
chcp 65001 >nul
set "HERE=%~dp0"
set "JAR=%HERE%pzopt-launcher.jar"
if exist "%JAR%.new" call :swap
set "GAME="
if defined PZ_GAME_DIR call :try "%PZ_GAME_DIR%"
if not defined GAME if exist "%HERE%game.txt" for /f "usebackq delims=" %%A in ("%HERE%game.txt") do call :try "%%A"
if not defined GAME for /f "tokens=2,*" %%A in ('reg query "HKCU\Software\Valve\Steam" /v SteamPath 2^>nul') do if /i "%%A"=="REG_SZ" call :steam "%%B"
if not defined GAME call :steam "%ProgramFiles(x86)%\Steam"
if not defined GAME call :steam "%ProgramFiles%\Steam"
if not defined GAME (
  echo Project Zomboid was not found. Install it in Steam, or put the path of its folder into
  echo "%HERE%game.txt"
  pause
  exit /b 1
)
rem LWJGL: the copy the launcher kept the first time it ran on a 42.21 or newer, else the game's (an older game's cannot draw it)
rem (in the launcher's own folder, never in a Zomboid folder, where a game could replace it)
set "LWJGL=%LOCALAPPDATA%\pzopt-launcher\lwjgl.jar"
if not exist "%LWJGL%" set "LWJGL=%GAME%\projectzomboid.jar"
if not exist "%LWJGL%" (
  echo Build 41 alone cannot run the launcher: start the launcher once while the game is on Build 42.21 or newer.
  pause
  exit /b 1
)
if not exist "%GAME%\jre64\bin\javaw.exe" (
  echo The game's own Java was not found: "%GAME%\jre64\bin\javaw.exe"
  pause
  exit /b 1
)
start "" "%GAME%\jre64\bin\javaw.exe" --enable-native-access=ALL-UNNAMED -cp "%JAR%;%LWJGL%" pzopt.launcher.MainKt --game "%GAME%" %*
exit /b 0

rem The folder %1 is the game: Build 42 keeps its classes in projectzomboid.jar, Build 41 loose in the folder
:try
if defined GAME exit /b 0
if exist "%~1\projectzomboid.jar" set "GAME=%~1"
if exist "%~1\zombie\core\Core.class" set "GAME=%~1"
exit /b 0

rem Every library of the Steam in %1 (a game on another drive is common)
:steam
set "STEAM=%~1"
set "STEAM=%STEAM:/=\%"
call :try "%STEAM%\steamapps\common\ProjectZomboid"
if defined GAME exit /b 0
if not exist "%STEAM%\steamapps\libraryfolders.vdf" exit /b 0
for /f "usebackq tokens=1,*" %%A in ("%STEAM%\steamapps\libraryfolders.vdf") do if /i "%%~A"=="path" call :library "%%~B"
exit /b 0

:library
set "LIB=%~1"
set "LIB=%LIB:\\=\%"
call :try "%LIB%\steamapps\common\ProjectZomboid"
exit /b 0

rem An update the launcher downloaded (SelfUpdate.kt): its jar is in use until the old window is gone
:swap
for /l %%N in (1,1,15) do if exist "%JAR%.new" (
  move /y "%JAR%.new" "%JAR%" >nul 2>nul || ping -n 2 127.0.0.1 >nul
)
exit /b 0
