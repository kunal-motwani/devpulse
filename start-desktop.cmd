@echo off
setlocal
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-desktop.ps1"
if %ERRORLEVEL% neq 0 (
  echo Desktop application exited with code %ERRORLEVEL%.
  pause
)
