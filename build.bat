@echo off
setlocal
cd /d "%~dp0"

if not defined WTK set "WTK=C:\WTK2.5.2_01"
if not defined JDK8 set "JDK8=C:\Program Files (x86)\Eclipse Adoptium\jdk-8.0.472.8-hotspot"

set "NAME=NokiGram"
set "VERSION=1.0.0"
set "VENDOR=avava-sudo"
set "LIB=%WTK%\lib\cldcapi11.jar;%WTK%\lib\midpapi20.jar;%WTK%\lib\mmapi.jar"

if not exist "%WTK%\bin\preverify.exe" goto no_wtk
if not exist "%JDK8%\bin\javac.exe" goto no_jdk

if exist build rmdir /s /q build
mkdir build\classes build\preverified

echo [1/4] javac
"%JDK8%\bin\javac.exe" -source 1.3 -target 1.3 -nowarn -encoding UTF-8 -bootclasspath "%LIB%" -d build\classes src\*.java || goto fail

echo [2/4] preverify
"%WTK%\bin\preverify.exe" -classpath "%LIB%" -d build\preverified build\classes || goto fail

echo [3/4] jar
> build\MANIFEST.MF (
    echo MIDlet-Name: %NAME%
    echo MIDlet-Version: %VERSION%
    echo MIDlet-Vendor: %VENDOR%
    echo MIDlet-1: %NAME%, , %NAME%
    echo MicroEdition-Configuration: CLDC-1.1
    echo MicroEdition-Profile: MIDP-2.0
)
"%JDK8%\bin\jar.exe" cfm build\%NAME%.jar build\MANIFEST.MF -C build\preverified . || goto fail

echo [4/4] jad
for %%F in (build\%NAME%.jar) do set "SIZE=%%~zF"
> build\%NAME%.jad (
    echo MIDlet-Name: %NAME%
    echo MIDlet-Version: %VERSION%
    echo MIDlet-Vendor: %VENDOR%
    echo MIDlet-1: %NAME%, , %NAME%
    echo MIDlet-Jar-URL: %NAME%.jar
    echo MIDlet-Jar-Size: %SIZE%
    echo MicroEdition-Configuration: CLDC-1.1
    echo MicroEdition-Profile: MIDP-2.0
)

echo.
echo Done: build\%NAME%.jar  build\%NAME%.jad
pause
exit /b 0

:no_wtk
echo WTK not found: "%WTK%"
echo Set WTK=path\to\WTK2.5.2 and run again.
goto fail

:no_jdk
echo JDK 8 not found: "%JDK8%"
echo Set JDK8=path\to\jdk8 and run again.
goto fail

:fail
echo.
echo Build failed.
pause
exit /b 1
