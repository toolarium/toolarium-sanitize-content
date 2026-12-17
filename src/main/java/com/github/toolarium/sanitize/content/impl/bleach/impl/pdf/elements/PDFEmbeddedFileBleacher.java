/*
 * EmbeddedFileContentBleacher.java
 *
 * Copyright by toolarium, all rights reserved.
 */
package com.github.toolarium.sanitize.content.impl.bleach.impl.pdf.elements;

import com.github.toolarium.sanitize.content.dto.SanitizeContentResult;
import com.github.toolarium.sanitize.content.exception.SanitizeContentException;
import com.github.toolarium.sanitize.content.impl.bleach.impl.pdf.PDFSanitizeContentBleacher;
import com.github.toolarium.sanitize.content.impl.bleach.impl.pdf.PDFSanitizeSections;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.COSObjectable;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * The PDF embedded file bleacher
 *
 * @author Patrick Meier
 */
public class PDFEmbeddedFileBleacher {
    /** The system property to define the maximum size of an embedded file in bytes (decoded) */
    public static final String MAX_EMBEDDED_FILE_SIZE_PROPERTY = "toolarium.sanitize.content.maxEmbeddedFileSize";
    private static final Logger LOG = LoggerFactory.getLogger(PDFEmbeddedFileBleacher.class);
    private static final long DEFAULT_MAX_EMBEDDED_FILE_SIZE = 64L * 1024L * 1024L;
    private static final long MAX_EMBEDDED_FILE_SIZE = getMaxEmbeddedFileSize();
    private static final int BUFFER_SIZE = 8192;
    private static final int MAX_RECURSION_DEPTH = 10;
    private PDFSanitizeContentBleacher contentBleacher;
    private final PDDocument doc;
    private final int depth;


    /**
     * Constructor for EmbeddedFileContentBleacher
     *
     * @param contentBleacher the content bleacher
     * @param doc the document the document
     */
    public PDFEmbeddedFileBleacher(PDFSanitizeContentBleacher contentBleacher, PDDocument doc) {
        this(contentBleacher, doc, 0);
    }


    /**
     * Constructor for EmbeddedFileContentBleacher
     *
     * @param contentBleacher the content bleacher
     * @param doc the document the document
     * @param depth the current recursion depth
     */
    public PDFEmbeddedFileBleacher(PDFSanitizeContentBleacher contentBleacher, PDDocument doc, int depth) {
        this.contentBleacher = contentBleacher;
        this.doc = doc;
        this.depth = depth;
    }


    /**
     * Sanitize embedded files
     *
     * @param embeddedFiles the files
     */
    public void sanitize(PDEmbeddedFilesNameTreeNode embeddedFiles) {
        sanitizeRecursiveNameTree(embeddedFiles, this::sanitizeEmbeddedFile);
    }


    /**
     * Sanitize recursive name tree
     *
     * @param <T> the generic type
     * @param efTree the tree
     * @param callback the callback
     */
    protected <T extends COSObjectable> void sanitizeRecursiveNameTree(PDNameTreeNode<T> efTree, Consumer<T> callback) {
        if (efTree == null) {
            return;
        }

        Map<String, T> nameMap;
        try {
            nameMap = efTree.getNames();
        } catch (IOException e) {
            return;
        }

        if (nameMap != null) {
            nameMap.values().forEach(callback);
        }

        if (efTree.getKids() == null) {
            return;
        }

        for (PDNameTreeNode<T> node : efTree.getKids()) {
            sanitizeRecursiveNameTree(node, callback);
        }
    }


    /**
     * Sanitize file specification
     *
     * @param fileSpec he file specification
     */
    @SuppressWarnings("deprecation")
    public void sanitizeEmbeddedFile(PDComplexFileSpecification fileSpec) {
        if (fileSpec == null) {
            return;
        }

        String filename = fileSpec.getFilename();
        LOG.debug("Embedded file found: " + filename);
        fileSpec.setEmbeddedFile(sanitizeEmbeddedFile(filename, fileSpec.getEmbeddedFile()));
        fileSpec.setEmbeddedFileDos(sanitizeEmbeddedFile(filename, fileSpec.getEmbeddedFileDos()));
        fileSpec.setEmbeddedFileMac(sanitizeEmbeddedFile(filename, fileSpec.getEmbeddedFileMac()));
        fileSpec.setEmbeddedFileUnicode(sanitizeEmbeddedFile(filename, fileSpec.getEmbeddedFileUnicode()));
        fileSpec.setEmbeddedFileUnix(sanitizeEmbeddedFile(filename, fileSpec.getEmbeddedFileUnix()));
    }


    /**
     * Sanitize the embedded file. Each embedded file is sanitized by its own bleacher, its threats are added to the threats
     * of the document. An embedded file which can't be sanitized is removed and registered as threat.
     *
     * @param filename the filename
     * @param file the file
     * @return the sanitized embedded file or null if it was removed
     */
    protected PDEmbeddedFile sanitizeEmbeddedFile(String filename, PDEmbeddedFile file) {
        if (file == null) {
            return null;
        }

        if (depth >= MAX_RECURSION_DEPTH) {
            return removeEmbeddedFile(filename, "maximum nesting depth of " + MAX_RECURSION_DEPTH + " reached", null);
        }

        String fileInformation = "Found file " + filename + " (size: " +  file.getSize() + ", mime-type " + file.getSubtype() + ")";
        LOG.debug(fileInformation);

        try {
            // read the decoded content with a size limit: a small compressed stream can decode to gigabytes
            byte[] content = readContent(file);
            if (content == null) {
                return removeEmbeddedFile(filename, "larger than the maximum size of " + MAX_EMBEDDED_FILE_SIZE + " bytes", null);
            }

            // each embedded file gets its own bleacher: the threats of the document are not reset by the embedded file
            PDFSanitizeContentBleacher embeddedContentBleacher = new PDFSanitizeContentBleacher();
            embeddedContentBleacher.setEmbeddedDepth(depth);
            if (!embeddedContentBleacher.supportContent(filename, new ByteArrayInputStream(content))) {
                return removeEmbeddedFile(filename, "unsupported content (only embedded PDF files can be sanitized)", null);
            }

            ByteArrayOutputStream os = new ByteArrayOutputStream();
            SanitizeContentResult embeddedResult = embeddedContentBleacher.bleachContent(filename, new ByteArrayInputStream(content), os, null);
            contentBleacher.registerThreats(embeddedResult.getThreadInformationList());

            // create new embedded file
            PDEmbeddedFile ef = new PDEmbeddedFile(doc, new ByteArrayInputStream(os.toByteArray()), COSName.FLATE_DECODE);
            ef.setCreationDate(file.getCreationDate());
            ef.setModDate(file.getModDate());

            // copy the properties of the original embedded file
            ef.setSubtype(file.getSubtype());
            ef.setSize(os.size());
            ef.setMacCreator(file.getMacCreator());
            ef.setMacResFork(file.getMacResFork());
            ef.setMacSubtype(file.getMacSubtype());

            // remove the real file
            file.setSize(0);
            file.setFile(null);

            try {
                file.createOutputStream().close();
            } catch (IOException e) {
                LOG.warn("Could not remove embedded file " + filename + ": " + e.getMessage());
            }

            return ef;
        } catch (SanitizeContentException e) {
            return removeEmbeddedFile(filename, "could not be sanitized: " + getRootMessage(e), e);
        } catch (IOException e) {
            return removeEmbeddedFile(filename, "could not be read: " + getRootMessage(e), e);
        } catch (RuntimeException e) {
            return removeEmbeddedFile(filename, "could not be processed: " + getRootMessage(e), e);
        }
    }


    /**
     * Get the message of the root cause
     *
     * @param e the exception
     * @return the message
     */
    private static String getRootMessage(Exception e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }

        if (t.getMessage() == null) {
            return t.getClass().getSimpleName();
        }
        return t.getMessage();
    }


    /**
     * Read the decoded content of an embedded file, at most {@link #MAX_EMBEDDED_FILE_SIZE} bytes.
     *
     * @param file the embedded file
     * @return the content or null if the content is larger than the maximum size
     * @throws IOException In case of an I/O error
     */
    protected byte[] readContent(PDEmbeddedFile file) throws IOException {
        ByteArrayOutputStream os = new ByteArrayOutputStream();
        try (InputStream is = file.createInputStream()) {
            byte[] buffer = new byte[BUFFER_SIZE];
            long total = 0;
            int len;
            while ((len = is.read(buffer)) != -1) {
                total += len;
                if (total > MAX_EMBEDDED_FILE_SIZE) {
                    return null;
                }
                os.write(buffer, 0, len);
            }
        }
        return os.toByteArray();
    }


    /**
     * Get the maximum size of an embedded file: system property {@value #MAX_EMBEDDED_FILE_SIZE_PROPERTY}, default 64 MB.
     *
     * @return the maximum size in bytes
     */
    private static long getMaxEmbeddedFileSize() {
        String value = System.getProperty(MAX_EMBEDDED_FILE_SIZE_PROPERTY);
        if (value != null && !value.isBlank()) {
            try {
                long size = Long.parseLong(value.trim());
                if (size > 0) {
                    return size;
                }
            } catch (NumberFormatException e) {
                // the warning below
            }
            LOG.warn("Invalid value of " + MAX_EMBEDDED_FILE_SIZE_PROPERTY + ": " + value + ", the default is used.");
        }
        return DEFAULT_MAX_EMBEDDED_FILE_SIZE;
    }


    /**
     * Removes an embedded file which can't be sanitized: it is registered as threat, so the result shows that the content was modified.
     *
     * @param filename the filename
     * @param reason the reason
     * @param e the exception or null
     * @return null, the removed embedded file
     */
    protected PDEmbeddedFile removeEmbeddedFile(String filename, String reason, Exception e) {
        String message = "Embedded file " + filename + " removed, " + reason;
        if (e != null && LOG.isDebugEnabled()) {
            LOG.debug(message, e);
        }
        LOG.warn(message);
        contentBleacher.registerThreat(PDFSanitizeSections.EMBEDDED_FILE, message, null);
        return null;
    }
}
