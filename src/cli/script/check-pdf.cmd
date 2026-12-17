@ECHO OFF

:::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::
::
:: check-pdf.cmd
::
:: Copyright by toolarium, all rights reserved.
::
:: This file is part of the toolarium-sanitize-content.
::
:: This Source Code Form is subject to the terms of the Mozilla Public
:: License, v. 2.0. If a copy of the MPL was not distributed with this
:: file, You can obtain one at https://mozilla.org/MPL/2.0/.
::
:::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::


:: Checks PDF files for executable content (JavaScript, actions, embedded
:: files) and writes a sanitized copy <name>-clean.pdf if something was found.
::
:: Usage: check-pdf.cmd [-o <directory>] <file|directory> [...]
::        or drag and drop PDF files onto this script in the Explorer.
::
:: Java: uses %CHECK_PDF_JAVA% (path to java.exe) if set, otherwise the
::       environment of the common build (cb --setenv) if cb is available,
::       then java from the PATH and at last %JAVA_HOME%. The jar needs
::       the Java version the project was built with.
::
:: Exit codes: 0 = clean, 1 = executable content found, 2 = error

SETLOCAL DisableDelayedExpansion

:: project home: three levels above the script directory (src\cli\script)
FOR %%H IN ("%~dp0..\..\..") DO SET "CHECK_PDF_HOME=%%~fH"

:: find the command line jar
SET "CHECK_PDF_JAR="
FOR %%F IN ("%CHECK_PDF_HOME%\build\libs\toolarium-sanitize-content-*-cli.jar") DO SET "CHECK_PDF_JAR=%%~fF"

:: find java: %CHECK_PDF_JAVA% if set, otherwise the environment of the common build (cb --setenv) if cb is available,
:: then java from the PATH and at last %JAVA_HOME%
SET "CHECK_PDF_JAVA_EXE="
IF DEFINED CHECK_PDF_JAVA SET "CHECK_PDF_JAVA_EXE=%CHECK_PDF_JAVA%"
IF NOT DEFINED CHECK_PDF_JAVA_EXE WHERE /Q cb.bat && CALL cb.bat --setenv --silent >NUL 2>NUL
IF NOT DEFINED CHECK_PDF_JAVA_EXE FOR %%J IN (java.exe) DO IF NOT "%%~$PATH:J"=="" SET "CHECK_PDF_JAVA_EXE=%%~$PATH:J"
IF NOT DEFINED CHECK_PDF_JAVA_EXE IF DEFINED JAVA_HOME IF EXIST "%JAVA_HOME%\bin\java.exe" SET "CHECK_PDF_JAVA_EXE=%JAVA_HOME%\bin\java.exe"
IF NOT DEFINED CHECK_PDF_JAVA_EXE SET "CHECK_PDF_JAVA_EXE=java"
SET "CHECK_PDF_LOG=%CHECK_PDF_HOME%\logs\toolarium-sanitize-content.log"

:: Started by cmd.exe /c ""...\check-pdf.cmd" ..." (Explorer drag and drop, PowerShell): the arguments are taken from the
:: unparsed command line of cmd.exe and not from %*. Explorer and PowerShell do not quote a file name with & but without
:: spaces, e.g. x&calc&.pdf: cmd.exe would run calc after this script. The arguments are only used by delayed expansion,
:: which does not interpret &, and the script ends cmd.exe with EXIT, so the rest of the command line is never executed.
:: The tool pauses at the end only if it really was started from the Explorer, so the window stays open to read the results.
SETLOCAL EnableDelayedExpansion
SET "CHECK_PDF_CMDLINE=!CMDCMDLINE!"
SET "CHECK_PDF_TEST=!CHECK_PDF_CMDLINE:"=#!"
SET "CHECK_PDF_REST="
IF /I NOT "!CHECK_PDF_TEST:/c ##=!"=="!CHECK_PDF_TEST!" SET "CHECK_PDF_REST=!CHECK_PDF_CMDLINE:*%~nx0"=!"
IF NOT DEFINED CHECK_PDF_REST GOTO CALLED
IF "!CHECK_PDF_REST!"=="!CHECK_PDF_CMDLINE!" GOTO CALLED

:: remove the closing quote of cmd.exe /c "..."
SET "CHECK_PDF_ARGS=!CHECK_PDF_REST:~0,-1!"
IF NOT DEFINED CHECK_PDF_JAR (
	ECHO The command line jar is missing, build it first with:
	ECHO   cd /d "!CHECK_PDF_HOME!" ^&^& gradlew cliJar
	PAUSE
	EXIT 2
)
"!CHECK_PDF_JAVA_EXE!" "-Dtoolarium.sanitize.content.log=!CHECK_PDF_LOG!" -jar "!CHECK_PDF_JAR!" --pause-if-explorer !CHECK_PDF_ARGS!
EXIT !ERRORLEVEL!

:CALLED
:: called from a console or another script: the arguments were already parsed by the caller
ENDLOCAL
IF NOT DEFINED CHECK_PDF_JAR (
	ECHO The command line jar is missing, build it first with:
	ECHO   cd /d "%CHECK_PDF_HOME%" ^&^& gradlew cliJar
	EXIT /B 2
)
"%CHECK_PDF_JAVA_EXE%" "-Dtoolarium.sanitize.content.log=%CHECK_PDF_LOG%" -jar "%CHECK_PDF_JAR%" %*
EXIT /B %ERRORLEVEL%


:::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::
:: EOF
:::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::
