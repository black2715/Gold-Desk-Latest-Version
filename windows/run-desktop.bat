@echo off
cd /d "%~dp0"
echo Starting GoldDesk Desktop Application...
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

echo Launching GoldDesk...
call npm start
