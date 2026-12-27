@echo off
rem TV OS on this computer, in a window of its own, full screen. F11 leaves full screen, Alt+F4 closes it.
setlocal EnableDelayedExpansion
set "U=%~dp0..\web\index.html"
set "U=!U:\=/!"
set "U=!U: =%%20!"
set "E=%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe"
if not exist "!E!" set "E=%ProgramFiles%\Microsoft\Edge\Application\msedge.exe"
if not exist "!E!" set "E=%ProgramFiles%\Google\Chrome\Application\chrome.exe"
if exist "!E!" (start "" "!E!" "--app=file:///!U!" --start-fullscreen) else (start "" "%~dp0..\web\index.html")
