@echo off
rem Builds build\php_worldgen.dll for PHP 8.5 TS x64 (VS17).
rem Usage: build-windows.cmd ^<php-sdk-dir^> [--bedrock-only]
rem Optional environment: JAVA_HOME (Java 21), MINGW_BIN, LLD_LINK, WORLDGEN_BUILD_DIR (relative to this script).
rem No labels on purpose: cmd can miss them in a file saved with LF line endings.
setlocal EnableExtensions DisableDelayedExpansion

set "USAGE="
if "%~1"=="" set "USAGE=1"
if not "%~2"=="" if not "%~2"=="--bedrock-only" set "USAGE=1"
if not "%~3"=="" set "USAGE=1"
if defined USAGE (
	echo Usage: %~nx0 ^<php-sdk-dir^> [--bedrock-only] 1>&2
	exit /b 1
)
set "TERRAFORM=1"
if "%~2"=="--bedrock-only" set "TERRAFORM="

rem Resolved before changing directory, so a relative SDK path follows the caller.
for %%I in ("%~1") do set "SDK=%%~fI"
if not defined MINGW_BIN set "MINGW_BIN=C:\msys64\ucrt64\bin"
if not defined LLD_LINK set "LLD_LINK=C:\Program Files\LLVM\bin\lld-link.exe"
set "VSDIR=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer"

for %%F in ("%SDK%\include\main\php.h" "%SDK%\lib\php8ts.lib" "%MINGW_BIN%\gcc.exe" "%MINGW_BIN%\objcopy.exe" "%LLD_LINK%" "%VSDIR%\vswhere.exe") do if not exist "%%~F" (
	echo Missing: "%%~F" 1>&2
	exit /b 1
)

set "TF_FLAGS="
set "TF_SOURCE="
set "TF_OBJECT="
if defined TERRAFORM if not exist "%JAVA_HOME%\include\win32\jni_md.h" (
	echo JAVA_HOME must point to a Java 21 JDK, or pass --bedrock-only 1>&2
	exit /b 1
)
if defined TERRAFORM set TF_FLAGS=/DEWG_TERRAFORM /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32"
if defined TERRAFORM set "TF_SOURCE=php\terraform.c"

pushd "%~dp0" || exit /b 1
set "OUT=build"
if defined WORLDGEN_BUILD_DIR set "OUT=%WORLDGEN_BUILD_DIR%"
for %%I in ("%OUT%") do set "OUT=%%~fI"
if defined TERRAFORM set TF_OBJECT="%OUT%\terraform.obj"
if not exist "%OUT%\" mkdir "%OUT%" || (popd & exit /b 1)
if not exist extension\registry\ mkdir extension\registry || (popd & exit /b 1)

go mod download || (popd & exit /b 1)
set "MODULE="
for /f "delims=" %%I in ('go list -m -f "{{.Dir}}" github.com/helix-bedrock/worldgen') do set "MODULE=%%I"
if not defined MODULE (popd & exit /b 1)
for %%T in (block_palette.nbt block_types.json block_light.json block_translucency.json biomes.json) do (
	rem The module cache is read-only and so are earlier copies.
	if exist "extension\registry\%%T" attrib -r "extension\registry\%%T"
	copy /y "%MODULE%\overworld\testdata\%%T" "extension\registry\%%T" >nul || (popd & exit /b 1)
)

set "PATH=%MINGW_BIN%;%VSDIR%;%PATH%"
set "CC=gcc"
set "CGO_ENABLED=1"
go build -buildmode=c-archive -tags erodia -trimpath -o "%OUT%\backend.a" ./extension || (popd & exit /b 1)
rem MSVC only runs the Go runtime initializer from .CRT$XCU.
objcopy --rename-section ".ctors=.CRT$XCU" "%OUT%\backend.a" "%OUT%\backend-win.a" || (popd & exit /b 1)

set "VCVARS="
for /f "delims=" %%I in ('vswhere -latest -products * -find VC\Auxiliary\Build\vcvars64.bat') do set "VCVARS=%%I"
if not defined VCVARS (
	echo vcvars64.bat not found: install the Visual Studio C++ x64 tools 1>&2
	popd & exit /b 1
)
rem Keeps vcvars64.bat from changing the current directory.
set "VSCMD_START_DIR=%CD%"
call "%VCVARS%" >nul || (popd & exit /b 1)

set "INC=%SDK%\include"
cl /nologo /c /O2 /MD /std:c11 /DZTS /DZEND_DEBUG=0 /DZEND_WIN32_FORCE_INLINE /DPHP_COMPILER_ID=\"VS17\" /DZEND_WIN32 /DPHP_WIN32 /DWIN32 /D_WINDOWS /D_USE_MATH_DEFINES /D_CRT_SECURE_NO_WARNINGS /I"%INC%" /I"%INC%\main" /I"%INC%\Zend" /I"%INC%\win32" /I"%INC%\TSRM" /I"%INC%\ext" /I"%INC%\ext\date\lib" %TF_FLAGS% /Fo"%OUT%\\" php\worldgen.c %TF_SOURCE% || (popd & exit /b 1)
rem Some MinGW versions emit a call to the out-of-line UCRT fprintf in _cgo_beginthread.
"%LLD_LINK%" /nologo /dll /out:"%OUT%\php_worldgen.dll" /export:get_module "%OUT%\worldgen.obj" %TF_OBJECT% "%OUT%\backend-win.a" "%SDK%\lib\php8ts.lib" legacy_stdio_definitions.lib kernel32.lib advapi32.lib ws2_32.lib ntdll.lib winmm.lib bcrypt.lib user32.lib || (popd & exit /b 1)

echo Built "%OUT%\php_worldgen.dll"
popd
