@echo off
setlocal EnableExtensions
rem =====================================================================
rem  NeonNav - Android Auto en el PC
rem
rem  Abre la pantalla de coche de Google (Desktop Head Unit) conectada al
rem  movil por USB, para probar la app sin ir al coche. La primera vez la
rem  descarga de dl.google.com (6,7 MB) y comprueba su huella oficial.
rem
rem  Antes, en el movil (con el cable USB y la depuracion USB activada):
rem    Android Auto > menu de 3 puntos > Iniciar servidor de unidad principal
rem
rem  Uso:  android-auto-pc.cmd            pantalla 1280x720
rem        android-auto-pc.cmd 1080p      pantalla 1920x1080
rem        android-auto-pc.cmd wide       pantalla panoramica
rem        android-auto-pc.cmd small      pantalla 800x480
rem        android-auto-pc.cmd /instalar  solo instalarla
rem =====================================================================

if defined ANDROID_HOME (set "SDK=%ANDROID_HOME%") else (set "SDK=%LOCALAPPDATA%\Android\Sdk")
set "ADB=%SDK%\platform-tools\adb.exe"
set "DHUDIR=%SDK%\extras\google\auto"
set "DHU=%DHUDIR%\desktop-head-unit.exe"

if not exist "%ADB%" (
    echo No encuentro adb en "%SDK%\platform-tools".
    goto :fail
)
if not exist "%DHU%" call :install || goto :fail
if /i "%~1"=="/instalar" (
    echo Lista en "%DHUDIR%"
    exit /b 0
)

set "CONFIG=config\default_720p.ini"
if /i "%~1"=="1080p" set "CONFIG=config\default_1080p.ini"
if /i "%~1"=="wide" set "CONFIG=config\default_wide.ini"
if /i "%~1"=="small" set "CONFIG=config\default.ini"

set "SERIAL="
for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do call :pick "%%a" "%%b"
if not defined SERIAL (
    echo No veo el movil. Conectalo por USB con la depuracion USB activada
    echo y acepta el aviso "Permitir depuracion USB" si aparece.
    goto :fail
)
"%ADB%" -s %SERIAL% forward tcp:5277 tcp:5277 >nul || goto :fail
echo Conectando con el movil %SERIAL%...
echo Si no conecta: en el movil, Android Auto ^> menu de 3 puntos ^> Iniciar servidor de unidad principal.
echo Para terminar, cierra la ventana del coche o pulsa Ctrl+C aqui.
cd /d "%DHUDIR%"
"%DHU%" -c "%CONFIG%"
exit /b %errorlevel%

:pick
if not "%~2"=="device" exit /b 0
echo %~1| findstr /b /c:"emulator-" >nul && exit /b 0
if not defined SERIAL set "SERIAL=%~1"
exit /b 0

:install
set "ZIP=desktop-head-unit-windows-x64_r02.1.zip"
set "SHA1=c27bf84e59dda7b79315b6ca2a314063feffd6ac"
set "TMPD=%TEMP%\neonnav-dhu"
echo Descargando la pantalla de coche de Google: %ZIP% (6,7 MB)
if exist "%TMPD%" rd /s /q "%TMPD%"
md "%TMPD%\x" || exit /b 1
curl.exe -fSL --retry 2 -o "%TMPD%\%ZIP%" "https://dl.google.com/android/repository/%ZIP%" || exit /b 1
certutil -hashfile "%TMPD%\%ZIP%" SHA1 | findstr /i /x "%SHA1%" >nul
if errorlevel 1 (
    echo La descarga no coincide con la huella oficial: no se instala.
    exit /b 1
)
tar -xf "%TMPD%\%ZIP%" -C "%TMPD%\x" || exit /b 1
if not exist "%DHUDIR%" md "%DHUDIR%" || exit /b 1
xcopy /e /i /y /q "%TMPD%\x" "%DHUDIR%" >nul || exit /b 1
rd /s /q "%TMPD%"
echo Instalada en "%DHUDIR%"
exit /b 0

:fail
echo.
pause
exit /b 1
