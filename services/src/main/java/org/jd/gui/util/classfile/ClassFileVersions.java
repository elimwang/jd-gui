/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.classfile;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Helpers around the class file format version (JVMS &sect;4.1).
 *
 * <pre>
 * major 45..48 -> Java 1.1 .. 1.4
 * major 49..69 -> Java 5 .. 25   (52 = 8, 55 = 11, 61 = 17, 65 = 21)
 * </pre>
 */
public final class ClassFileVersions {

    /** Major version of the oldest class file format (Java 1.1). */
    public static final int MIN_MAJOR_VERSION = 45;
    /** Major version of the first class files with records (Java 16). */
    public static final int RECORD_MAJOR_VERSION = 60;
    /** Major version of Java 17 class files. */
    public static final int JAVA_17_MAJOR_VERSION = 61;
    /** Major version of Java 21 class files (records patterns, virtual threads, ...). */
    public static final int JAVA_21_MAJOR_VERSION = 65;
    /** Highest major version known by this build of JD-GUI (Java 25). */
    public static final int MAX_KNOWN_MAJOR_VERSION = 69;

    private static final int JAVA_5_MAJOR_VERSION = 49;

    private ClassFileVersions() {}

    /**
     * @return {@code true} if the major version is a class file version known by JD-GUI
     */
    public static boolean isKnown(int majorVersion) {
        return (majorVersion >= MIN_MAJOR_VERSION) && (majorVersion <= MAX_KNOWN_MAJOR_VERSION);
    }

    /**
     * @return the Java version matching a class file major version, for example "8", "17" or "21".
     *         Returns the raw number for versions older than Java 1.1 (unknown format).
     */
    public static String toJavaVersion(int majorVersion) {
        if (majorVersion < MIN_MAJOR_VERSION) {
            return String.valueOf(majorVersion);
        }
        if (majorVersion < JAVA_5_MAJOR_VERSION) {
            // 45 -> 1.1, 46 -> 1.2, 47 -> 1.3, 48 -> 1.4
            return "1." + (majorVersion - MIN_MAJOR_VERSION + 1);
        }
        // 49 -> 5, 61 -> 17, 65 -> 21
        return String.valueOf(majorVersion - (JAVA_5_MAJOR_VERSION - 5));
    }

    /**
     * @return a human readable version, for example "21 (65.0)"
     */
    public static String toDisplayVersion(int majorVersion, int minorVersion) {
        return toJavaVersion(majorVersion) + " (" + majorVersion + '.' + minorVersion + ')';
    }

    /**
     * Reads the class file major version without loading the whole file.
     *
     * @param inputStream stream positioned on the first byte of the class file (magic number)
     * @throws IOException if the stream is too short or doesn't contain a class file
     */
    public static int readMajorVersion(InputStream inputStream) throws IOException {
        byte[] header = new byte[8];
        int offset = 0;

        while (offset < header.length) {
            int count = inputStream.read(header, offset, header.length - offset);

            if (count < 0) {
                throw new EOFException();
            }
            offset += count;
        }

        return readMajorVersion(header);
    }

    /**
     * Reads the class file major version from an in-memory class file.
     *
     * @param header at least the 8 first bytes of the class file
     * @throws IOException if the buffer doesn't start with a class file magic number
     */
    public static int readMajorVersion(byte[] header) throws IOException {
        if (header.length < 8) {
            throw new EOFException();
        }

        int magic = ((header[0] & 0xFF) << 24) | ((header[1] & 0xFF) << 16) | ((header[2] & 0xFF) << 8) | (header[3] & 0xFF);

        if (magic != 0xCAFEBABE) {
            throw new IOException("Invalid class file: bad magic number");
        }

        return ((header[6] & 0xFF) << 8) | (header[7] & 0xFF);
    }
}
