@echo off
rem Runs SubtitleMaker with a console window so that error messages are visible.
cd /d "%~dp0"
chcp 65001 >nul
"runtime\bin\java.exe" --enable-native-access=ALL-UNNAMED -cp "app\*" com.subtitlemaker.desktop.MainKt
echo.
echo Exit code: %ERRORLEVEL%
echo Error log: %APPDATA%\SubtitleMaker\error-log.txt
pause
