@echo off
rem Starts the PZ Optimization launcher with the game's own Java and LWJGL (Windows). Untested prototype.
rem Finds the game: %PZ_GAME_DIR%, else the Steam library this Workshop item sits in
rem (...\steamapps\workshop\content\108600\<item>\mods\PZ_Optimization\42 -> ...\steamapps\common\ProjectZomboid).
setlocal
set "HERE=%~dp0"
set "GAME=%PZ_GAME_DIR%"
if not defined GAME (
  for %%A in ("%HERE%..\..\..\..\..\..\..") do set "GAME=%%~fA\common\ProjectZomboid"
)
rem Build 42 keeps its classes in projectzomboid.jar, Build 41 loose in the folder
set "IS="
if exist "%GAME%\projectzomboid.jar" set "IS=1"
if exist "%GAME%\zombie\core\Core.class" set "IS=1"
if not defined IS set "GAME=C:\Program Files (x86)\Steam\steamapps\common\ProjectZomboid"
if exist "%GAME%\projectzomboid.jar" set "IS=1"
if exist "%GAME%\zombie\core\Core.class" set "IS=1"
if not defined IS (
  echo Project Zomboid not found. Set PZ_GAME_DIR to its folder.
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
start "" "%GAME%\jre64\bin\javaw.exe" --enable-native-access=ALL-UNNAMED -cp "%HERE%pzopt-launcher.jar;%LWJGL%" pzopt.launcher.MainKt --game "%GAME%" %*
