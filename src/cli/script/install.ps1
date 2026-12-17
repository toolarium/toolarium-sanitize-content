#########################################################################
#
# install.ps1
#
# Copyright by toolarium, all rights reserved.
#
# This file is part of the toolarium-sanitize-content.
#
# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at https://mozilla.org/MPL/2.0/.
#
#########################################################################


# Installs the toolarium-sanitize-content command line tool on Windows:
# downloads the cli JAR from Maven Central into %LOCALAPPDATA%\toolarium and
# creates the command check-pdf.cmd in %LOCALAPPDATA%\toolarium\bin, which
# is added to the user PATH.
#
# Usage: powershell -ExecutionPolicy Bypass -File install.ps1
#        irm https://raw.githubusercontent.com/toolarium/toolarium-sanitize-content/master/src/cli/script/install.ps1 | iex
#
# Environment:
#   TOOLARIUM_SANITIZE_CONTENT_VERSION  version to install (default: 1.1.0)
#   TOOLARIUM_MAVEN_REPOSITORY          Maven repository (default: https://repo1.maven.org/maven2)
#   TOOLARIUM_NO_PATH_UPDATE            set to any value to keep the user PATH unchanged
#
# The script does not call exit: started with "irm ... | iex" it runs in the
# PowerShell session of the user, which must stay open.

# Verifies a downloaded file with the strongest checksum the repository provides: SHA-512, SHA-256 or SHA-1.
# Returns $null if the checksum matches, otherwise the reason: a file which can't be verified is not installed.
function Test-ToolariumChecksum {
    param([string]$Url, [string]$File)

    foreach ($algorithm in '512', '256', '1') {
        $checksumFile = "$File.checksum"
        try {
            Invoke-WebRequest -UseBasicParsing -OutFile $checksumFile "$Url.sha$algorithm"
        } catch {
            continue
        }

        $expected = ((Get-Content -Raw $checksumFile) -split '\s+' | Where-Object { $_ } | Select-Object -First 1)
        Remove-Item -Force $checksumFile -ErrorAction SilentlyContinue
        $actual = (Get-FileHash -Algorithm "SHA$algorithm" -LiteralPath $File).Hash
        if ($expected -and ($expected.ToLowerInvariant() -eq $actual.ToLowerInvariant())) {
            Write-Host "  Checksum SHA-$algorithm verified"
            return $null
        }
        return "the SHA-$algorithm checksum of $Url does not match, the JAR is not installed"
    }
    return "no checksum of $Url found, the JAR is not installed"
}


function Install-ToolariumSanitizeContent {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'

    $name = 'toolarium-sanitize-content'
    $version = $env:TOOLARIUM_SANITIZE_CONTENT_VERSION
    if ([string]::IsNullOrWhiteSpace($version)) { $version = '1.1.0' }
    $repository = $env:TOOLARIUM_MAVEN_REPOSITORY
    if ([string]::IsNullOrWhiteSpace($repository)) { $repository = 'https://repo1.maven.org/maven2' }

    # the version becomes part of paths and of the generated command: digits, letters, dots and dashes only
    if ($version -notmatch '^[0-9A-Za-z.-]+$') {
        Write-Host "ERROR: invalid version: $version" -ForegroundColor Red
        return
    }

    $toolariumHome = Join-Path $env:LOCALAPPDATA 'toolarium'
    $binDir = Join-Path $toolariumHome 'bin'
    $jarName = "$name-$version-cli.jar"
    $jarDir = Join-Path (Join-Path $toolariumHome $name) $version
    $jar = Join-Path $jarDir $jarName
    # the temporary download file is unique per run: installers running at the same time do not write into the same file
    $part = "$jar.$PID.part"
    $url = "$repository/com/github/toolarium/$name/$version/$jarName"
    $command = Join-Path $binDir 'check-pdf.cmd'

    Write-Host "Install $name $version"

    # download the jar: into a temporary file, renamed only after a complete download with a verified checksum
    if ((Test-Path $jar) -and ((Get-Item $jar).Length -gt 0)) {
        Write-Host "  JAR already installed: $jar"
    } else {
        New-Item -ItemType Directory -Force $jarDir | Out-Null
        Write-Host "  Download $url"
        # Windows PowerShell 5.1 does not enable TLS 1.2 by default
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
        $failure = $null
        try {
            Invoke-WebRequest -UseBasicParsing -OutFile $part $url
            $failure = Test-ToolariumChecksum -Url $url -File $part
        } catch {
            $failure = "could not download ${url}: $($_.Exception.Message)"
        }

        if ($failure) {
            Remove-Item -Force $part, "$part.checksum" -ErrorAction SilentlyContinue
            if (-not (Get-ChildItem $jarDir -Force)) { Remove-Item -Force $jarDir -ErrorAction SilentlyContinue }
            Write-Host "ERROR: $failure" -ForegroundColor Red
            return
        }
        # another installer may have completed in the meantime: the same version, its JAR is kept
        if ((Test-Path $jar) -and ((Get-Item $jar).Length -gt 0)) {
            Remove-Item -Force $part
        } else {
            Move-Item -Force $part $jar
        }
        Write-Host "  JAR: $jar"
    }

    # create the command: it finds the jar relative to its own directory, so the file contains no user specific path
    # (cmd.exe reads batch files in the OEM code page, a path with e.g. umlauts would break)
    $launcher = @'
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


:: Checks files for executable content, created by the @NAME@ installer (@VERSION@).
:: Java: uses %CHECK_PDF_JAVA% (path to java.exe) if set, otherwise the environment of the common build (cb --setenv)
:: if cb is available, then java from the PATH and at last %JAVA_HOME%.

SETLOCAL DisableDelayedExpansion
FOR %%H IN ("%~dp0..") DO SET "CHECK_PDF_HOME=%%~fH"
SET "CHECK_PDF_JAR=%CHECK_PDF_HOME%\@NAME@\@VERSION@\@NAME@-@VERSION@-cli.jar"
SET "CHECK_PDF_LOG=%CHECK_PDF_HOME%\@NAME@\logs\@NAME@.log"
SET "CHECK_PDF_JAVA_EXE="
IF DEFINED CHECK_PDF_JAVA SET "CHECK_PDF_JAVA_EXE=%CHECK_PDF_JAVA%"
IF NOT DEFINED CHECK_PDF_JAVA_EXE WHERE /Q cb.bat && CALL cb.bat --setenv --silent >NUL 2>NUL
IF NOT DEFINED CHECK_PDF_JAVA_EXE FOR %%J IN (java.exe) DO IF NOT "%%~$PATH:J"=="" SET "CHECK_PDF_JAVA_EXE=%%~$PATH:J"
IF NOT DEFINED CHECK_PDF_JAVA_EXE IF DEFINED JAVA_HOME IF EXIST "%JAVA_HOME%\bin\java.exe" SET "CHECK_PDF_JAVA_EXE=%JAVA_HOME%\bin\java.exe"
IF NOT DEFINED CHECK_PDF_JAVA_EXE SET "CHECK_PDF_JAVA_EXE=java"

:: Started by cmd.exe /c ""...\check-pdf.cmd" ..." (Explorer drag and drop, PowerShell): the arguments are taken from the
:: unparsed command line of cmd.exe and not from %*. Explorer and PowerShell do not quote a file name with & but without
:: spaces, e.g. x&calc&.pdf: cmd.exe would run calc after this script. The arguments are only used by delayed expansion,
:: which does not interpret &, and the script ends cmd.exe with EXIT, so the rest of the command line is never executed.
SETLOCAL EnableDelayedExpansion
SET "CHECK_PDF_CMDLINE=!CMDCMDLINE!"
SET "CHECK_PDF_TEST=!CHECK_PDF_CMDLINE:"=#!"
SET "CHECK_PDF_REST="
IF /I NOT "!CHECK_PDF_TEST:/c ##=!"=="!CHECK_PDF_TEST!" SET "CHECK_PDF_REST=!CHECK_PDF_CMDLINE:*%~nx0"=!"
IF NOT DEFINED CHECK_PDF_REST GOTO CALLED
IF "!CHECK_PDF_REST!"=="!CHECK_PDF_CMDLINE!" GOTO CALLED
SET "CHECK_PDF_ARGS=!CHECK_PDF_REST:~0,-1!"
"!CHECK_PDF_JAVA_EXE!" "-Dtoolarium.sanitize.content.log=!CHECK_PDF_LOG!" -jar "!CHECK_PDF_JAR!" --pause-if-explorer !CHECK_PDF_ARGS!
EXIT !ERRORLEVEL!

:CALLED
:: called from a console or another script: the arguments were already parsed by the caller
ENDLOCAL
"%CHECK_PDF_JAVA_EXE%" "-Dtoolarium.sanitize.content.log=%CHECK_PDF_LOG%" -jar "%CHECK_PDF_JAR%" %*
EXIT /B %ERRORLEVEL%


:::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::
:: EOF
:::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::
'@
    $launcher = $launcher.Replace('@NAME@', $name).Replace('@VERSION@', $version) -replace "`r?`n", "`r`n"
    New-Item -ItemType Directory -Force $binDir | Out-Null
    [System.IO.File]::WriteAllText("$command.$PID.tmp", $launcher, [System.Text.Encoding]::ASCII)
    Move-Item -Force "$command.$PID.tmp" $command
    Write-Host "  Command: $command"

    # add the bin directory to the user PATH (persistent) and to the PATH of this session
    if ($env:TOOLARIUM_NO_PATH_UPDATE) {
        Write-Host "  User PATH not changed (TOOLARIUM_NO_PATH_UPDATE), add $binDir to the PATH to call check-pdf."
    } else {
        # read and write the registry value without expanding it: entries like %USERPROFILE%\bin must stay as they are
        $environmentKey = Get-Item 'HKCU:\Environment'
        $userPath = [string]$environmentKey.GetValue('Path', '', 'DoNotExpandEnvironmentNames')
        $userPathEntries = @($userPath.Split(';') | Where-Object { $_ })
        if ($userPathEntries -notcontains $binDir) {
            Set-ItemProperty -Path 'HKCU:\Environment' -Name 'Path' -Value ((@($userPathEntries) + $binDir) -join ';') -Type ExpandString
            # notify the running programs (e.g. the Explorer) about the changed environment
            [Environment]::SetEnvironmentVariable('TOOLARIUM_PATH_UPDATE', '1', 'User')
            [Environment]::SetEnvironmentVariable('TOOLARIUM_PATH_UPDATE', $null, 'User')
            Write-Host "  Added $binDir to the user PATH (new terminals)."
        }
    }
    if (($env:Path.Split(';')) -notcontains $binDir) {
        $env:Path = "$env:Path;$binDir"
    }

    # check java: the command is started, so it finds java in the same way as later
    # (a too old Java writes to stderr: in Windows PowerShell this must not stop the script)
    $javaStarts = $false
    try {
        $ErrorActionPreference = 'Continue'
        & $command --version *> $null
        $javaStarts = ($LASTEXITCODE -eq 0)
    } catch {
        $javaStarts = $false
    } finally {
        $ErrorActionPreference = 'Stop'
    }
    if (-not $javaStarts) {
        Write-Host "  WARNING: check-pdf does not start, Java 21 or later is required (install it with cb, or set JAVA_HOME or CHECK_PDF_JAVA)." -ForegroundColor Yellow
    }

    Write-Host ""
    Write-Host "Done, usage: check-pdf [-o <directory>] <file|directory> [...]"
}

Install-ToolariumSanitizeContent


#########################################################################
# EOF
#########################################################################
