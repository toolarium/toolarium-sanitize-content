/*
 * ToolariumSanitizeContent.java
 *
 * Copyright by toolarium, all rights reserved.
 */
package com.github.toolarium.sanitize.content;

import com.github.toolarium.sanitize.content.dto.SanitizeContentResult;
import com.github.toolarium.sanitize.content.dto.SanitizeContentThreatInformation;
import com.github.toolarium.sanitize.content.exception.SanitizeContentException;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;
import org.fusesource.jansi.AnsiConsole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Help.Ansi;
import picocli.CommandLine.Help.Ansi.Style;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;


/**
 * Command-line entry point for toolarium-sanitize-content. Checks files for executable content (JavaScript, actions,
 * embedded files) and writes a sanitized copy if such content was found.
 *
 * <p>Usage examples:
 * <pre>
 *   toolarium-sanitize-content invoice.pdf
 *   toolarium-sanitize-content -o C:\clean invoice.pdf offer.pdf
 *   toolarium-sanitize-content Downloads
 * </pre>
 *
 * <p>Exit codes: 0 = all files clean, 1 = executable content found in at least one file, 2 = at least one file could not be checked.
 *
 * @author patrick
 */
@Command(
    name = "toolarium-sanitize-content",
    mixinStandardHelpOptions = true,
    versionProvider = ToolariumSanitizeContent.VersionProvider.class,
    description = "Check files (PDF) for executable content and write a sanitized copy <name>-clean.pdf if something was found.",
    footer = {"", "Exit codes: 0 = clean, 1 = executable content found, 2 = error or unsupported file."}
)
public class ToolariumSanitizeContent implements Callable<Integer> {
    /** All files clean */
    public static final int EXIT_CLEAN = 0;

    /** Executable content found in at least one file */
    public static final int EXIT_THREATS_FOUND = 1;

    /** At least one file could not be checked */
    public static final int EXIT_ERROR = 2;

    private static final Logger LOG = LoggerFactory.getLogger(ToolariumSanitizeContent.class);
    private static final String CLEAN_SUFFIX = "-clean";
    private static final String PDF_EXTENSION = ".pdf";
    private static final Pattern CLEAN_COPY_PATTERN = Pattern.compile(".*" + CLEAN_SUFFIX + "(-[0-9]+)?\\" + PDF_EXTENSION);
    private static final String INDENT = "  ";
    private static final String SEPARATOR = ": ";
    private static final String TEMP_FILE_PREFIX = ".check-pdf-";
    private static final String TEMP_FILE_SUFFIX = ".tmp";
    private static final String TRUNCATED = "... (shortened)";
    private static final int MAX_CONSOLE_DESCRIPTION_LENGTH = 200;
    private static final Style[] OK_STYLE = {Style.bold, Style.fg_green};
    private static final Style[] WARNING_STYLE = {Style.bold, Style.fg_white, Style.bg_red};
    private static final Style[] ERROR_STYLE = {Style.bold, Style.fg_yellow};

    @Parameters(arity = "1..*", paramLabel = "FILE|DIR",
            description = "Files to check. A directory is searched recursively for PDF files (sanitized copies *" + CLEAN_SUFFIX + PDF_EXTENSION + " and *" + CLEAN_SUFFIX + "-<n>" + PDF_EXTENSION + " are skipped).")
    private List<Path> inputs;

    @Option(names = {"-o", "--output"}, paramLabel = "DIR",
            description = "Output directory for the sanitized copies. Defaults to the directory of the checked file. The folders below an input directory are kept.")
    private Path outputDir;

    @Option(names = {"--pause-if-explorer"}, hidden = true,
            description = "Wait for Enter at the end if the tool was started from the Explorer (drag and drop), used by check-pdf.cmd.")
    private boolean pauseIfExplorer;

    private final Set<Path> writtenTargets = new HashSet<>();


    /**
     * Main entry point.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        installColorConsole();
        ToolariumSanitizeContent command = new ToolariumSanitizeContent();
        CommandLine commandLine = new CommandLine(command);

        // an unexpected error must not end with exit code 1, which means executable content found
        commandLine.setExecutionExceptionHandler((e, cl, parseResult) -> {
            String message = "Unexpected error: " + getMessage(e);
            if (LOG.isDebugEnabled()) {
                LOG.debug(message, e);
            }
            LOG.warn(message);
            print(true, colorize("ERROR", ERROR_STYLE) + SEPARATOR + message);
            return EXIT_ERROR;
        });

        int exitCode = commandLine.execute(args);
        if (command.pauseIfExplorer && isStartedFromExplorer()) {
            pause();
        }
        System.exit(exitCode); //CHECKSTYLE IGNORE THIS LINE
    }


    /**
     * Checks whether the tool was started by a script from the Explorer (e.g. drag and drop): java is started by cmd.exe which is started by explorer.exe.
     *
     * @return true if the parent of the parent process is the Explorer
     */
    private static boolean isStartedFromExplorer() {
        try {
            String command = ProcessHandle.current().parent()
                    .flatMap(ProcessHandle::parent)
                    .flatMap(p -> p.info().command())
                    .orElse("");
            return command.toLowerCase(Locale.ROOT).endsWith("\\explorer.exe");
        } catch (RuntimeException e) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Could not check the parent process: {}", e.getMessage(), e);
            }
            return false;
        }
    }


    /**
     * Waits until Enter is pressed, the console window stays open to read the results.
     */
    private static void pause() {
        print(false, "");
        print(false, "Press Enter to close...");
        try {
            System.in.read();
        } catch (IOException e) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("Could not read from the console: {}", e.getMessage(), e);
            }
        }
    }


    /**
     * Checks all given files.
     *
     * @return the exit code
     * @throws Exception on unexpected errors
     */
    @Override
    public Integer call() throws Exception {
        List<InputFile> files = new ArrayList<>();
        int exitCode = EXIT_CLEAN;
        int errors = 0;
        for (Path input : inputs) {
            if (Files.isDirectory(input)) {
                List<String> scanErrors = new ArrayList<>();
                List<InputFile> found = findPdfFiles(input, scanErrors);
                LOG.info("Input directory: {} ({} PDF files)", safe(input.toAbsolutePath()), found.size());
                if (found.isEmpty() || !scanErrors.isEmpty()) {
                    print(false, "");
                    print(false, "Directory: " + colorize(safe(input.toAbsolutePath()), Style.fg_cyan));
                    if (found.isEmpty()) {
                        print(false, INDENT + "No PDF files found.");
                    }
                    for (String scanError : scanErrors) {
                        print(false, INDENT + colorize("ERROR", ERROR_STYLE) + SEPARATOR + safe(scanError));
                        LOG.warn("Could not search {}: {}", safe(input.toAbsolutePath()), safe(scanError));
                    }
                }
                errors += scanErrors.size();
                if (!scanErrors.isEmpty()) {
                    exitCode = EXIT_ERROR;
                }
                files.addAll(found);
            } else {
                files.add(new InputFile(input, null));
            }
        }

        int clean = 0;
        int threats = 0;
        for (InputFile file : files) {
            int result;
            try {
                result = check(file);
            } catch (RuntimeException e) {
                // one file must not stop the check of the other files
                result = error(file.getPath(), "unexpected error: " + getMessage(e), e);
            }
            if (result == EXIT_CLEAN) {
                clean++;
            } else if (result == EXIT_THREATS_FOUND) {
                threats++;
            } else {
                errors++;
            }
            exitCode = Math.max(exitCode, result);
        }

        if (files.size() > 1) {
            String threatText = threats + " with executable content";
            if (threats > 0) {
                threatText = colorize(threatText, WARNING_STYLE);
            }

            print(false, "");
            print(false, "Checked " + colorize(String.valueOf(files.size()), Style.bold) + " files: " + clean + " clean, " + threatText + ", " + errors + " not checked.");
        }

        LOG.info("Checked {} files: {} clean, {} with executable content, {} not checked.", files.size(), clean, threats, errors);
        return exitCode;
    }


    /**
     * Check a file and write the sanitized copy if executable content was found.
     *
     * @param inputFile the file
     * @return the exit code of this file
     */
    private int check(InputFile inputFile) {
        Path file = inputFile.getPath();
        print(false, "");
        print(false, "File: " + colorize(safe(file.toAbsolutePath()), Style.fg_cyan));

        if (!Files.isRegularFile(file)) {
            return error(file, "file not found.");
        }

        // the sanitized content is written to a temporary file, not into the memory: it is moved to the target only if executable content was found
        Path tempFile;
        try {
            tempFile = createTempFile(inputFile);
        } catch (IOException e) {
            return error(file, "could not create a temporary file: " + getMessage(e), e);
        }

        try {
            return check(inputFile, tempFile);
        } finally {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException e) {
                String message = "Could not delete the temporary file " + safe(tempFile) + SEPARATOR + getMessage(e);
                if (LOG.isDebugEnabled()) {
                    LOG.debug(message, e);
                }
                LOG.warn(message);
            }
        }
    }


    /**
     * Check a file and write the sanitized copy if executable content was found.
     *
     * @param inputFile the file
     * @param tempFile the temporary file for the sanitized content
     * @return the exit code of this file
     */
    private int check(InputFile inputFile, Path tempFile) {
        Path file = inputFile.getPath();
        String name = file.getFileName().toString();
        SanitizeContentResult result;
        try {
            result = sanitize(file, name, tempFile, null);
        } catch (SanitizeContentException e) {
            if (!isInvalidCredentials(e)) {
                return error(file, "could not check the file: " + getMessage(e), e);
            }

            // password protected document
            char[] password = readPassword(name);
            if (password == null) {
                return error(file, "the file is password protected (no console available to ask for the password).");
            }

            try {
                // the library and PDFBox take the password as String, which can't be wiped: at least the read password is wiped
                result = sanitize(file, name, tempFile, new CredentialAccess(new String(password)));
            } catch (IOException ex) { // includes SanitizeContentException
                return error(file, "could not check the file: " + getMessage(ex), ex);
            } finally {
                Arrays.fill(password, '\0');
            }
        } catch (IOException e) {
            return error(file, "could not read the file: " + getMessage(e), e);
        }

        if (result.getContentType() == null || result.getContentType().isBlank()) {
            return error(file, "unsupported file type, only PDF files are supported.");
        }

        if (!result.isModifiedContent()) {
            print(false, INDENT + colorize("OK", OK_STYLE) + ": no executable content found.");
            LOG.info("Clean: {}", safe(file.toAbsolutePath()));
            return EXIT_CLEAN;
        }

        print(false, INDENT + colorize("WARNING", WARNING_STYLE) + ": executable content found and removed:");
        // the descriptions come from the file (e.g. the JavaScript of an action): only safe text, on the console shortened
        List<SanitizeContentThreatInformation> threatList = result.getThreadInformationList();
        List<String> threatLogList = new ArrayList<>();
        if (threatList != null) {
            for (SanitizeContentThreatInformation threat : threatList) {
                String line = safe(threat.getSection());
                String logLine = line;
                if (threat.getDescription() != null && !threat.getDescription().isBlank()) {
                    line += SEPARATOR + safe(threat.getDescription(), MAX_CONSOLE_DESCRIPTION_LENGTH);
                    logLine += SEPARATOR + safe(threat.getDescription());
                }
                print(false, INDENT + INDENT + "- " + line);
                threatLogList.add(logLine);
            }
        }

        Path target = getTargetFile(inputFile);
        writtenTargets.add(target.toAbsolutePath().normalize());
        try {
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }

            try {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // e.g. the temporary file is on another drive
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            return error(file, "could not write the sanitized copy " + target.toAbsolutePath() + SEPARATOR + getMessage(e), e);
        }

        print(false, INDENT + "Sanitized copy: " + colorize(safe(target.toAbsolutePath()), Style.fg_cyan));
        print(false, INDENT + "Do not open the original file, use the sanitized copy instead.");
        LOG.warn("Executable content found in {}: {}, sanitized copy: {}", safe(file.toAbsolutePath()), threatLogList, safe(target.toAbsolutePath()));
        return EXIT_THREATS_FOUND;
    }


    /**
     * Sanitize a file
     *
     * @param file the file
     * @param name the name
     * @param outputFile the file for the sanitized content, it is overwritten
     * @param credentialAccess the credential access or null
     * @return the result
     * @throws IOException In case of an I/O error
     * @throws SanitizeContentException In case the content can't be sanitized
     */
    private SanitizeContentResult sanitize(Path file, String name, Path outputFile, ISanitizeContentCredentialAccess credentialAccess)
            throws IOException, SanitizeContentException {
        try (InputStream is = Files.newInputStream(file); OutputStream os = Files.newOutputStream(outputFile)) {
            return SanitizeContentFactory.getInstance().getSanitizeContentProcessor().sanitize(name, is, os, credentialAccess);
        }
    }


    /**
     * Find the PDF files of a directory (recursive), without the sanitized copies. A folder or file which can't be read
     * is reported and skipped, the search continues with the other files.
     *
     * @param directory the directory
     * @param scanErrors the list to add the errors of the search to
     * @return the sorted files, with their folder relative to the directory
     */
    private static List<InputFile> findPdfFiles(Path directory, List<String> scanErrors) {
        List<InputFile> result = new ArrayList<>();
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String fileName = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (attrs.isRegularFile() && fileName.endsWith(PDF_EXTENSION) && !CLEAN_COPY_PATTERN.matcher(fileName).matches()) {
                        result.add(new InputFile(file, directory.relativize(file.getParent())));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    // the message of a FileSystemException is the path itself: use the reason instead
                    String reason = getMessage(e);
                    if (e instanceof AccessDeniedException) {
                        reason = "access denied";
                    } else if (e instanceof FileSystemException && ((FileSystemException) e).getReason() != null) {
                        reason = ((FileSystemException) e).getReason();
                    }
                    scanErrors.add("could not read " + file.toAbsolutePath() + SEPARATOR + reason);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            scanErrors.add("could not search the directory: " + getMessage(e));
        }

        result.sort(Comparator.comparing(InputFile::getPath));
        return result;
    }


    /**
     * Get the directory of the sanitized copy: the output directory (with the folder of a file found in an input directory)
     * or the directory of the file.
     *
     * @param inputFile the file
     * @return the target directory
     */
    private Path getTargetDir(InputFile inputFile) {
        if (outputDir == null) {
            return inputFile.getPath().toAbsolutePath().getParent();
        }

        Path targetDir = outputDir.toAbsolutePath();
        if (inputFile.getRelativeDir() != null) {
            targetDir = targetDir.resolve(inputFile.getRelativeDir());
        }
        return targetDir;
    }


    /**
     * Create the temporary file for the sanitized content: in the target directory if it exists, so the sanitized copy can be
     * moved without copying, otherwise in the temporary directory of the system.
     *
     * @param inputFile the file
     * @return the temporary file
     * @throws IOException In case the temporary file can't be created
     */
    private Path createTempFile(InputFile inputFile) throws IOException {
        Path targetDir = getTargetDir(inputFile);
        if (targetDir != null && Files.isDirectory(targetDir)) {
            try {
                return Files.createTempFile(targetDir, TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX);
            } catch (IOException e) {
                // e.g. no write access to the directory of the file: the temporary directory of the system is used
                if (LOG.isDebugEnabled()) {
                    LOG.debug("Could not create a temporary file in " + safe(targetDir) + SEPARATOR + getMessage(e), e);
                }
            }
        }
        return Files.createTempFile(TEMP_FILE_PREFIX, TEMP_FILE_SUFFIX);
    }


    /**
     * Get the target file of the sanitized copy. With an output directory the folder of a file found in an input directory is kept,
     * a name which was already written in this run gets a number, e.g. invoice-clean-2.pdf.
     *
     * @param inputFile the file
     * @return the target file
     */
    private Path getTargetFile(InputFile inputFile) {
        Path file = inputFile.getPath();
        String name = file.getFileName().toString();
        String baseName = name;
        String extension = "";
        int idx = name.lastIndexOf('.');
        if (idx > 0) {
            baseName = name.substring(0, idx);
            extension = name.substring(idx);
        }

        Path targetDir = getTargetDir(inputFile);
        Path target = targetDir.resolve(baseName + CLEAN_SUFFIX + extension).normalize();
        int number = 2;
        while (writtenTargets.contains(target)) {
            target = targetDir.resolve(baseName + CLEAN_SUFFIX + "-" + number + extension).normalize();
            number++;
        }
        return target;
    }


    /**
     * Prints an error of a file
     *
     * @param file the file
     * @param message the message
     * @return the exit code
     */
    private static int error(Path file, String message) {
        return error(file, message, null);
    }


    /**
     * Prints an error of a file
     *
     * @param file the file
     * @param message the message
     * @param e the exception or null
     * @return the exit code
     */
    private static int error(Path file, String message, Exception e) {
        // the message can contain a file name or text of the file
        String safeMessage = safe(message);
        print(false, INDENT + colorize("ERROR", ERROR_STYLE) + SEPARATOR + safeMessage);
        String logMessage = "Could not check " + safe(file.toAbsolutePath()) + SEPARATOR + safeMessage;
        if (e != null && LOG.isDebugEnabled()) {
            LOG.debug(logMessage, e);
        }
        LOG.warn(logMessage);
        return EXIT_ERROR;
    }


    /**
     * Check if the exception is caused by invalid credentials
     *
     * @param e the exception
     * @return true if it is caused by invalid credentials
     */
    private static boolean isInvalidCredentials(SanitizeContentException e) {
        return e.getMessage() != null && e.getMessage().contains("Invalid credentials");
    }


    /**
     * Get the message of an exception
     *
     * @param e the exception
     * @return the message
     */
    private static String getMessage(Exception e) {
        Throwable t = e;
        while (t.getCause() != null && (t.getMessage() == null || t.getMessage().isBlank() || t.getMessage().equals(t.getCause().toString()))) {
            t = t.getCause();
        }
        if (t.getMessage() == null) {
            return t.getClass().getSimpleName();
        }

        // the message of an exception can contain a file name or text of the file
        return safe(t.getMessage());
    }


    /**
     * Read the password from the console
     *
     * @param name the name of the file
     * @return the password or null if no console is available
     */
    private static char[] readPassword(String name) {
        Console console = System.console();
        if (console == null) {
            return null;
        }

        return console.readPassword(INDENT + "The file %s is password protected, password: ", safe(name));
    }


    /**
     * Enables colors in the Windows consoles. The colors are removed if the output is redirected to a file.
     * Without the native console support the tool continues with the console as it is.
     */
    private static void installColorConsole() {
        try {
            AnsiConsole.systemInstall();
        } catch (LinkageError | RuntimeException e) {
            if (LOG.isDebugEnabled()) {
                LOG.debug("No native console support: {}", e.getMessage(), e);
            }
        }
    }


    /**
     * Makes a text safe for the console and the log: the text can come from the checked file (e.g. the JavaScript of an
     * action, a link or the name of an embedded file) or from a file name. Control characters (e.g. ANSI escape sequences,
     * which could hide or fake lines in the console, or line breaks, which could fake lines in the log) and the Unicode
     * characters which change the text direction (which could disguise a file name) are replaced by '?'.
     *
     * @param value the text or null
     * @return the safe text
     */
    static String safe(Object value) {
        return safe(value, Integer.MAX_VALUE);
    }


    /**
     * Makes a text safe for the console and the log, see {@link #safe(Object)}, and shortens it to the given length.
     *
     * @param value the text or null
     * @param maxLength the maximum length
     * @return the safe text
     */
    static String safe(Object value, int maxLength) {
        if (value == null) {
            return "";
        }

        String text = value.toString();
        boolean truncated = text.length() > maxLength;
        if (truncated) {
            text = text.substring(0, maxLength);
        }

        StringBuilder result = new StringBuilder(text.length() + TRUNCATED.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) || isDirectionControl(c)) {
                result.append('?');
            } else {
                result.append(c);
            }
        }

        if (truncated) {
            result.append(TRUNCATED);
        }
        return result.toString();
    }


    /**
     * Checks if the character changes the text direction (e.g. U+202E right-to-left override)
     *
     * @param c the character
     * @return true if it changes the text direction
     */
    private static boolean isDirectionControl(char c) {
        return c == '\u200E' || c == '\u200F' || c == '\u061C' || (c >= '\u202A' && c <= '\u202E') || (c >= '\u2066' && c <= '\u2069');
    }


    /**
     * Prints a message to the console.
     *
     * @param error true to print to the standard error
     * @param message the message
     */
    private static void print(boolean error, String message) {
        if (error) {
            System.err.println(message); //CHECKSTYLE IGNORE THIS LINE
        } else {
            System.out.println(message); //CHECKSTYLE IGNORE THIS LINE
        }
    }


    /**
     * Adds the given styles to a text if the console supports colors.
     *
     * @param text the text
     * @param styles the styles
     * @return the styled text, or the unchanged text if the console does not support colors
     */
    private static String colorize(String text, Style... styles) {
        if (text.isEmpty() || !Ansi.AUTO.enabled()) {
            return text;
        }
        return Style.on(styles) + text + Style.reset.on();
    }


    /**
     * A file to check
     */
    private static final class InputFile {
        private final Path path;
        private final Path relativeDir;


        /**
         * Constructor for InputFile
         *
         * @param path the path
         * @param relativeDir the folder relative to the input directory, or null for a file given directly
         */
        InputFile(Path path, Path relativeDir) {
            this.path = path;
            this.relativeDir = relativeDir;
        }


        /**
         * Gets the path
         *
         * @return the path
         */
        Path getPath() {
            return path;
        }


        /**
         * Gets the folder relative to the input directory
         *
         * @return the folder or null for a file given directly
         */
        Path getRelativeDir() {
            return relativeDir;
        }
    }


    /**
     * Simple credential access
     */
    private static final class CredentialAccess implements ISanitizeContentCredentialAccess {
        private final String credentials;


        /**
         * Constructor for CredentialAccess
         *
         * @param credentials the credentials
         */
        CredentialAccess(String credentials) {
            this.credentials = credentials;
        }


        /**
         * @see com.github.toolarium.sanitize.content.ISanitizeContentCredentialAccess#getUsername()
         */
        @Override
        public String getUsername() {
            return null;
        }


        /**
         * @see com.github.toolarium.sanitize.content.ISanitizeContentCredentialAccess#getCredentials()
         */
        @Override
        public String getCredentials() {
            return credentials;
        }
    }


    /**
     * Provides the version from the jar manifest.
     */
    static final class VersionProvider implements CommandLine.IVersionProvider {

        /**
         * Returns the version string array for picocli.
         *
         * @return an array containing the version line
         * @throws Exception never thrown
         */
        @Override
        public String[] getVersion() throws Exception {
            String version = ToolariumSanitizeContent.class.getPackage().getImplementationVersion();
            if (version == null) {
                version = "unknown";
            }
            return new String[]{"toolarium-sanitize-content " + version};
        }
    }
}
