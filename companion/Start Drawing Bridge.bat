@echo off
cd /d "%~dp0"
where pyw >nul 2>nul && (start "" pyw -3 "Start Drawing Bridge.pyw" & exit /b)
where pythonw >nul 2>nul && (start "" pythonw "Start Drawing Bridge.pyw" & exit /b)
echo Python was not found. Install it from python.org, tick "Add python.exe to PATH", then try again.
pause
