@echo off
setlocal
chcp 65001 >nul
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File "%~dp0scripts\spring-community.ps1" demo -OpenBrowser %*
if errorlevel 1 pause
