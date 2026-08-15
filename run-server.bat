@echo off
call build.bat
if errorlevel 1 exit /b 1
echo Visit http://localhost:8090 in your browser.
java -cp out shop.app.Server 8090
