#!/usr/bin/env bash

#########################################################################
#
# install.sh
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


# Installs the toolarium-sanitize-content command line tool on Linux and
# macOS: downloads the cli JAR from Maven Central and creates the command
# check-pdf in ~/.local/bin.
#
# Usage: install.sh [version]
#        curl -fsSL https://raw.githubusercontent.com/toolarium/toolarium-sanitize-content/master/src/cli/script/install.sh | bash
#        curl -fsSL .../install.sh | bash -s -- 1.1.0
#
# Environment:
#   TOOLARIUM_SANITIZE_CONTENT_VERSION  version to install (default: 1.1.0)
#   TOOLARIUM_HOME                      installation directory (default: ~/.local/share/toolarium)
#   TOOLARIUM_BIN                       directory of the command (default: ~/.local/bin)
#   TOOLARIUM_MAVEN_REPOSITORY          Maven repository (default: https://repo1.maven.org/maven2)
#
# All commands run in main(), which is called on the last line: if "curl ... | bash" is interrupted, the
# script is incomplete and the shell stops with a syntax error before anything is executed.

set -e

# quotes a value for the generated shell script
quote() {
	printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"
}

# removes the incomplete download and the empty version directory, then stops with the given message
install_failed() {
	rm -f "$PART" "$PART.checksum"
	rmdir "$INSTALL_HOME/$VERSION" 2>/dev/null || true
	echo "ERROR: $1" >&2
	exit 2
}

# downloads $1 into the file $2
download() {
	if command -v curl >/dev/null 2>&1; then
		curl -fsSL --retry 3 -o "$2" "$1"
	elif command -v wget >/dev/null 2>&1; then
		wget -q --tries=3 -O "$2" "$1"
	else
		install_failed "curl or wget is required to download $1"
	fi
}

# prints the SHA checksum of the file $2, $1 is the algorithm: 512, 256 or 1
hash_file() {
	if command -v "sha${1}sum" >/dev/null 2>&1; then
		"sha${1}sum" "$2" | awk '{print tolower($1)}'
	elif command -v shasum >/dev/null 2>&1; then
		shasum -a "$1" "$2" | awk '{print tolower($1)}'
	else
		return 1
	fi
}

# verifies the downloaded jar with the strongest checksum the repository provides: SHA-512, SHA-256 or SHA-1.
# A jar which can't be verified is not installed.
verify_checksum() {
	for ALGORITHM in 512 256 1; do
		download "$URL.sha$ALGORITHM" "$PART.checksum" 2>/dev/null || continue
		EXPECTED=$(tr -d '\r' < "$PART.checksum" | awk 'NR == 1 {print tolower($1)}')
		rm -f "$PART.checksum"
		ACTUAL=$(hash_file "$ALGORITHM" "$PART") || continue
		if [ -n "$EXPECTED" ] && [ "$EXPECTED" = "$ACTUAL" ]; then
			echo "  Checksum SHA-$ALGORITHM verified"
			return 0
		fi
		install_failed "the SHA-$ALGORITHM checksum of $URL does not match, the JAR is not installed"
	done
	install_failed "no checksum of $URL found (or no tool to verify it), the JAR is not installed"
}

main() {
	NAME="toolarium-sanitize-content"
	VERSION="${1:-${TOOLARIUM_SANITIZE_CONTENT_VERSION:-1.1.0}}"
	REPOSITORY="${TOOLARIUM_MAVEN_REPOSITORY:-https://repo1.maven.org/maven2}"
	INSTALL_HOME="${TOOLARIUM_HOME:-${XDG_DATA_HOME:-$HOME/.local/share}/toolarium}/$NAME"
	BIN_DIR="${TOOLARIUM_BIN:-$HOME/.local/bin}"

	# the version becomes part of paths and of the generated command: digits, letters, dots and dashes only
	case "$VERSION" in
		*[!0-9A-Za-z.-]*|"") echo "ERROR: invalid version: $VERSION" >&2; exit 2 ;;
	esac

	JAR_NAME="$NAME-$VERSION-cli.jar"
	JAR="$INSTALL_HOME/$VERSION/$JAR_NAME"
	# the temporary download file is unique per run: installers running at the same time do not write into the same file
	PART="$JAR.$$.part"
	URL="$REPOSITORY/com/github/toolarium/$NAME/$VERSION/$JAR_NAME"
	COMMAND="$BIN_DIR/check-pdf"

	echo "Install $NAME $VERSION"

	# download the jar: into a temporary file, renamed only after a complete download with a verified checksum
	if [ -s "$JAR" ]; then
		echo "  JAR already installed: $JAR"
	else
		mkdir -p "$INSTALL_HOME/$VERSION"
		echo "  Download $URL"
		download "$URL" "$PART" || install_failed "could not download $URL"
		verify_checksum
		# another installer may have completed in the meantime: the same version, its JAR is kept
		if [ -s "$JAR" ]; then rm -f "$PART"; else mv "$PART" "$JAR"; fi
		echo "  JAR: $JAR"
	fi

	# create the command: written to a temporary file first, so a running check-pdf is not changed while it runs
	mkdir -p "$BIN_DIR"
	{
		cat <<'EOF'
#!/usr/bin/env bash

#########################################################################
#
# check-pdf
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


EOF
		echo "# Checks files for executable content, created by the $NAME installer ($VERSION)."
		echo '# Java: uses $CHECK_PDF_JAVA (path to java) if set, otherwise the environment of the common build (source cb --setenv)'
		echo '# if cb is available, then java from the PATH and at last $JAVA_HOME.'
		echo
		echo "JAR=$(quote "$JAR")"
		echo "LOG=$(quote "$INSTALL_HOME/logs/$NAME.log")"
		cat <<'EOF'
if [ -n "$CHECK_PDF_JAVA" ]; then
	JAVA_EXE="$CHECK_PDF_JAVA"
else
	# cb is sourced in a subshell: an error in cb can't end this script, only the java it found is taken over
	JAVA_EXE=""
	CB=$(command -v cb 2>/dev/null)
	[ -n "$CB" ] && JAVA_EXE=$(. "$CB" --setenv --silent >/dev/null 2>&1; command -v java 2>/dev/null)
	[ -z "$JAVA_EXE" ] && JAVA_EXE=$(command -v java 2>/dev/null)
	[ -z "$JAVA_EXE" ] && [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ] && JAVA_EXE="$JAVA_HOME/bin/java"
	[ -z "$JAVA_EXE" ] && JAVA_EXE="java"
fi
exec "$JAVA_EXE" "-Dtoolarium.sanitize.content.log=$LOG" -jar "$JAR" "$@"


#########################################################################
# EOF
#########################################################################
EOF
	} > "$COMMAND.$$.tmp"
	chmod +x "$COMMAND.$$.tmp"
	mv "$COMMAND.$$.tmp" "$COMMAND"
	echo "  Command: $COMMAND"

	# check java: the command is started, so it finds java in the same way as later
	if ! "$COMMAND" --version >/dev/null 2>&1; then
		echo "  WARNING: check-pdf does not start, Java 21 or later is required (install it with cb, or set JAVA_HOME or CHECK_PDF_JAVA)."
	fi

	# check the PATH
	case ":$PATH:" in
		*":$BIN_DIR:"*) ;;
		*) echo "  NOTE: $BIN_DIR is not in the PATH, add it to your shell profile: export PATH=\"$BIN_DIR:\$PATH\"" ;;
	esac

	echo ""
	echo "Done, usage: check-pdf [-o <directory>] <file|directory> [...]"
}

main "$@"


#########################################################################
# EOF
#########################################################################
