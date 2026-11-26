@echo off
cd /d "%~dp0"
echo Building GoldDesk Windows Installer and Standalone EXE...
where npm >nul 2>nul
if %errorlevel% neq 0 (
    echo Error: Node.js and npm are required. Please install from https://nodejs.org
    pause
    exit /b 1
)

if not exist node_modules (
    echo Installing dependencies...
    call npm install
    if %errorlevel% neq 0 (
        echo Failed to install dependencies.
        pause
        exit /b %errorlevel%
    )
)

echo Packaging GoldDesk for Windows (x64)...
call npm run dist:win
if %errorlevel% neq 0 (
    echo Build failed! Check the error output above.
    pause
    exit /b %errorlevel%
)

echo.
echo Build complete! Check the dist\ folder for:
echo   - GoldDesk Setup 1.0.0.exe (Installer)
echo   - GoldDesk 1.0.0.exe (Portable Standalone)
pause
