@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0install-dependencies.ps1"
if errorlevel 1 (
    echo Dependency setup did not complete. Read the error above.
    pause
    exit /b 1
)
pause
