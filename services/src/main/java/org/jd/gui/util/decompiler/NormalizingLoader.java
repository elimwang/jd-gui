/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.decompiler;

import org.jd.core.v1.api.loader.Loader;
import org.jd.core.v1.api.loader.LoaderException;
import org.jd.gui.util.classfile.ClassFileMetadata;
import org.jd.gui.util.classfile.ClassFileNormalizer;
import org.jd.gui.util.classfile.ClassFileVersions;

import java.util.HashMap;
import java.util.Map;

/**
 * {@link Loader} decorator that normalizes the class files given to JD-Core to work around its
 * limitations with recent Java features (see {@link ClassFileNormalizer}).
 * <p>
 * All the records are normalized, not only the entry being decompiled: JD-Core expands the inner
 * types of a class, so the records nested in the decompiled class must be normalized too.
 */
public class NormalizingLoader implements Loader {

    protected final Loader delegate;
    protected final String internalName;
    protected final ClassFileMetadata metadata;
    protected final Map<String, byte[]> cache = new HashMap<>();

    public NormalizingLoader(Loader delegate, String internalName, ClassFileMetadata metadata) {
        this.delegate = delegate;
        this.internalName = internalName;
        this.metadata = metadata;
    }

    @Override
    public boolean canLoad(String internalName) {
        return delegate.canLoad(internalName);
    }

    @Override
    public byte[] load(String internalName) throws LoaderException {
        byte[] classFile = delegate.load(internalName);

        if (classFile == null) {
            return null;
        }

        // JD-Core loads the same class several times while resolving the references
        byte[] normalizedClassFile = cache.get(internalName);

        if (normalizedClassFile == null) {
            normalizedClassFile = normalize(internalName, classFile);
            cache.put(internalName, normalizedClassFile);
        }

        return normalizedClassFile;
    }

    protected byte[] normalize(String internalName, byte[] classFile) {
        if (!ClassFileNormalizer.isEnabled()) {
            return classFile;
        }

        try {
            // Records only exist since class file major version 60 (Java 16)
            if (ClassFileVersions.readMajorVersion(classFile) < ClassFileVersions.RECORD_MAJOR_VERSION) {
                return classFile;
            }
        } catch (Exception e) {
            return classFile;
        }

        ClassFileMetadata classFileMetadata = (this.metadata != null) && this.internalName.equals(internalName) ?
                this.metadata : null;

        if (classFileMetadata == null) {
            try {
                classFileMetadata = ClassFileMetadata.read(classFile);
            } catch (Exception e) {
                return classFile;
            }
        }

        return ClassFileNormalizer.normalize(classFile, classFileMetadata);
    }
}
