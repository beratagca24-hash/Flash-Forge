@echo off
rem Starts FlashForge with a double click: database, backend, web interface and sample data (demo/demo.sh start).
rem Needs Docker Desktop and Git for Windows. The development database (compose.yaml) is not touched.
setlocal
chcp 65001 >nul
title FlashForge
cd /d "%~dp0"
if not defined DEMO_UI_PORT set "DEMO_UI_PORT=4183"

rem Not simply "bash": on Windows that command is usually WSL, and the scripts need the one of Git for Windows.
set "GIT_BASH="
for %%D in ("%ProgramFiles%\Git" "%LocalAppData%\Programs\Git") do if exist "%%~D\bin\bash.exe" set "GIT_BASH=%%~D\bin\bash.exe"
for %%G in (git.exe) do if exist "%%~dp$PATH:G..\bin\bash.exe" set "GIT_BASH=%%~dp$PATH:G..\bin\bash.exe"
if not defined GIT_BASH (
  echo Git Bash bulunamadı. Git for Windows'u kurup yeniden deneyin: https://git-scm.com/download/win
  goto failed
)

where /q docker
if errorlevel 1 (
  echo Docker bulunamadı. Docker Desktop'ı kurup yeniden deneyin: https://www.docker.com/products/docker-desktop/
  goto failed
)
docker ps >nul 2>nul && goto docker_ready
echo Docker Desktop başlatılıyor. Bu birkaç dakika sürebilir...
docker desktop start --timeout 180 >nul 2>nul
rem Older versions do not know that command; then there is still time to open Docker Desktop by hand.
for /l %%I in (1,1,30) do (
  docker ps >nul 2>nul && goto docker_ready
  ping -n 4 127.0.0.1 >nul
)
echo Docker yanıt vermiyor. Docker Desktop'ı açın, hazır olmasını bekleyin ve yeniden deneyin.
goto failed

:docker_ready
"%GIT_BASH%" demo/demo.sh start || goto failed
start "" "http://localhost:%DEMO_UI_PORT%"
echo.
echo Bu pencereyi kapatırsanız sistem arka planda çalışmaya devam eder.
choice /c D /n /m "Sistemi durdurmak ve bu kurulumun verilerini silmek için D tuşuna basın."
if %errorlevel% equ 1 "%GIT_BASH%" demo/demo.sh down || pause
exit /b

:failed
echo.
echo FlashForge başlatılamadı.
pause
exit /b 1
