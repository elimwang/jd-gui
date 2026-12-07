/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util;

/**
 * {@code Runtime.version()} was added in Java 9, the test sources are compiled for Java 8.
 */
public class JdkVersion {

    private JdkVersion() {}

    /**
     * @return the feature version of the running JDK (8, 11, 17, 21, ...)
     */
    public static int feature() {
        String version = System.getProperty("java.specification.version", "1.8");

        if (version.startsWith("1.")) {
            version = version.substring(2);
        }

        int index = version.indexOf('.');

        return Integer.parseInt((index == -1) ? version : version.substring(0, index));
    }
}
