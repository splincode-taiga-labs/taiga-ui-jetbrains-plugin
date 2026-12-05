@echo off
setlocal
set "TAIGA_RUNTIME=%~dp0..\runtime"
set "TAIGA_JAVA="
set /p "TAIGA_JAVA="<"%TAIGA_RUNTIME%\java-path"
if not defined TAIGA_JAVA exit /b 1
"%TAIGA_JAVA%" -cp "%TAIGA_RUNTIME%\lib\*" org.taigaui.designtokens.cli.MainKt --offline %*
exit /b %errorlevel%
