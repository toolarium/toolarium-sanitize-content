[![License](https://img.shields.io/github/license/toolarium/toolarium-sanitize-content)](https://github.com/toolarium/toolarium-sanitize-content/blob/master/LICENSE)
[![Maven Central](https://img.shields.io/maven-central/v/com.github.toolarium/toolarium-sanitize-content/1.1.0)](https://search.maven.org/artifact/com.github.toolarium/toolarium-sanitize-content/1.1.0/jar)
[![javadoc](https://javadoc.io/badge2/com.github.toolarium/toolarium-sanitize-content/javadoc.svg)](https://javadoc.io/doc/com.github.toolarium/toolarium-sanitize-content)

# toolarium-sanitize-content

Implements a sanitize content java library.


## Built With

* [cb](https://github.com/toolarium/common-build) - The toolarium common build

## Versioning

We use [SemVer](http://semver.org/) for versioning. For the versions available, see the [tags on this repository](https://github.com/toolarium/toolarium-sanitize-content/tags). 


### Gradle:

```groovy
dependencies {
    implementation "com.github.toolarium:toolarium-sanitize-content:1.1.0"
}
```

### Maven:

```xml
<dependency>
    <groupId>com.github.toolarium</groupId>
    <artifactId>toolarium-sanitize-content</artifactId>
    <version>1.1.0</version>
</dependency>
```

## Getting Started

Different file types can contain executable code as example java script. This library allows to eliminate the executable code.

```java
        String filename = "test.pdf";
        SanitizeContentResult result = SanitizeContentFactory.getInstance().getSanitizeContentProcessor().sanitize(filename, 
                new FileInputStream(Paths.get("src/test/resources",filename).toFile()),
                new FileOutputStream(Paths.get("build", filename).toFile()), 
                null);
```


## Command-Line Tool

The self-contained executable JAR (classifier `cli`) checks files without writing any code. Build it with
`gradlew cliJar` (also part of `gradlew build`); it is written to `build/libs`.

```bash
java -jar toolarium-sanitize-content-1.1.0-cli.jar [options] FILE|DIR...
```

### Install

Copy and paste the line for your system. The install script downloads the `cli` JAR from Maven Central and
creates the command `check-pdf`. The JAR is only installed if its checksum (SHA-512, SHA-256 or SHA-1, as published
with the JAR) matches. Java 21 or later is required.

Windows (PowerShell):

```powershell
irm https://raw.githubusercontent.com/toolarium/toolarium-sanitize-content/master/src/cli/script/install.ps1 | iex
```

Linux and macOS:

```bash
curl -fsSL https://raw.githubusercontent.com/toolarium/toolarium-sanitize-content/master/src/cli/script/install.sh | bash
```

Then check files with:

```bash
check-pdf ~/Downloads/invoice.pdf
```

| | Windows | Linux and macOS |
|---|---|---|
| JAR | `%LOCALAPPDATA%\toolarium\toolarium-sanitize-content\<version>` | `~/.local/share/toolarium/toolarium-sanitize-content/<version>` |
| Command | `%LOCALAPPDATA%\toolarium\bin\check-pdf.cmd` (added to the user `PATH`) | `~/.local/bin/check-pdf` |
| Log file | `%LOCALAPPDATA%\toolarium\toolarium-sanitize-content\logs` | `~/.local/share/toolarium/toolarium-sanitize-content/logs` |

The installer is controlled by environment variables:

| Variable | Default | Description |
|----------|---------|-------------|
| `TOOLARIUM_SANITIZE_CONTENT_VERSION` | `1.1.0` | Version to install; on Linux and macOS also as argument: `... \| bash -s -- 1.1.0` |
| `TOOLARIUM_MAVEN_REPOSITORY` | `https://repo1.maven.org/maven2` | Maven repository, e.g. a company mirror |
| `TOOLARIUM_HOME` | `~/.local/share/toolarium` | Installation directory (Linux and macOS) |
| `TOOLARIUM_BIN` | `~/.local/bin` | Directory of the command (Linux and macOS) |
| `TOOLARIUM_NO_PATH_UPDATE` | | Keep the user `PATH` unchanged (Windows) |

The command finds Java by `CHECK_PDF_JAVA` (path to the java executable) if set, otherwise by the environment of the
[common build](https://github.com/toolarium/common-build) (`cb --setenv`) if `cb` is available, then by the `PATH` and at last by `JAVA_HOME`.
To uninstall, delete the directories listed above (and on Windows remove the `bin` directory from the user `PATH`).

### Options

| Option | Short | Default | Description |
|--------|-------|---------|-------------|
| `--output` | `-o` | directory of the checked file | Output directory for the sanitized copies; the folders below an input directory are kept, a name already written in the same run gets a number (`invoice-clean-2.pdf`) |
| `--help` | `-h` | | Show help and exit |
| `--version` | `-V` | | Print version and exit |

For each file the tool reports whether executable content (JavaScript, actions, embedded files) was found.
If so, a sanitized copy `<name>-clean.pdf` is written; open only the copy, never the original.
A directory is searched recursively for PDF files. For password protected files the password is asked on the console.
The tool logs into `logs/toolarium-sanitize-content.log`.

Exit codes: `0` all files clean, `1` executable content found, `2` error or unsupported file.

The scripts in `src/cli/script` start the tool from the project's `build/libs`: `src/cli/script/check-pdf.cmd` on Windows and
`src/cli/script/check-pdf` on Linux and macOS. Call them with files or directories; on Windows you can also drag and drop
PDF files (e.g. mail attachments) onto `check-pdf.cmd` in the Explorer. They find Java in the same way as the
installed command (`CHECK_PDF_JAVA`, `cb --setenv`, `PATH`, `JAVA_HOME`).

```bat
src\cli\script\check-pdf.cmd C:\Users\me\Downloads\invoice.pdf
src\cli\script\check-pdf.cmd -o C:\clean C:\Users\me\Downloads
```

```bash
src/cli/script/check-pdf ~/Downloads/invoice.pdf
src/cli/script/check-pdf -o /tmp/clean ~/Downloads
```

The tool removes active content; it is not a virus scanner and does not detect exploits of PDF reader bugs or phishing links.


### Installing

Add the annoation processor to you project or simple use the common build.



## License

This project is licensed under the MPL-2.0 License, see the [LICENSE](LICENSE) file for details.

| Action | Allowed | Required | Not Allowed |
|---|---|---|---|
| Commercial use | ✓ | | |
| Private use | ✓ | | |
| Modify source | ✓ | | |
| Distribute | ✓ | | |
| Mix with proprietary code | ✓ | | |
| Share modified MPL files | | ✓ | |
| Keep license notices | | ✓ | |
| Remove copyright notices | | | ✓ |
| Hold authors liable | | | ✓ |
| Use authors' trademarks | | | ✓ |
