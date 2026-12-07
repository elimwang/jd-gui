/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.classfile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;

import java.util.HashSet;
import java.util.Set;

/**
 * Rewrites the class file of a record so that JD-Core can decompile it.
 * <p>
 * JD-Core was written before Java 16 and ignores the {@code Record} attribute, so it renders
 * {@code public final class Point extends Record} which is not valid Java source, and it is unable
 * to expand the {@code java.lang.runtime.ObjectMethods} {@code invokedynamic} call sites used by
 * {@code toString()}, {@code hashCode()} and {@code equals()}: those three methods end up displayed
 * as a raw byte code listing.
 * <p>
 * The transformation is purely cosmetic and never touches the class file stored in the archive:
 * <ul>
 *   <li>{@code java.lang.Record} super class replaced by {@code java.lang.Object},</li>
 *   <li>{@code Record} attribute and {@code ACC_RECORD} flag removed,</li>
 *   <li>javac generated {@code toString()}, {@code hashCode()} and {@code equals()} removed
 *       (their behaviour is documented in the source header added by the callers).</li>
 * </ul>
 * The transformation can be disabled with {@code -Djd.gui.classfile.normalize=false}.
 */
public final class ClassFileNormalizer {

    /** System property used to disable the normalization ({@code false} to disable it). */
    public static final String ENABLED_PROPERTY = "jd.gui.classfile.normalize";

    private ClassFileNormalizer() {}

    public static boolean isEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty(ENABLED_PROPERTY, "true"));
    }

    /**
     * @param classFile original class file
     * @param metadata  features read from the original class file, or {@code null} if unknown
     * @return the class file to give to JD-Core, or the original bytes when nothing has to be changed
     */
    public static byte[] normalize(byte[] classFile, ClassFileMetadata metadata) {
        if (!isEnabled() || (metadata == null) || !metadata.requiresNormalization()) {
            return classFile;
        }

        try {
            return doNormalize(classFile, metadata);
        } catch (Throwable t) {
            // Normalization is an improvement, never a requirement: fall back on the original bytes
            return classFile;
        }
    }

    protected static byte[] doNormalize(byte[] classFile, ClassFileMetadata metadata) {
        final Set<String> removedMembers = new HashSet<>(metadata.getGeneratedMembers());
        final ClassReader classReader = new ClassReader(classFile);
        final ClassWriter classWriter = new ClassWriter(classReader, 0);

        classReader.accept(new ClassVisitor(Opcodes.ASM9, classWriter) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                if (ClassFileMetadata.RECORD_SUPER_NAME.equals(superName)) {
                    superName = "java/lang/Object";

                    // A generic record also declares java.lang.Record as super class in its signature
                    if (signature != null) {
                        signature = signature.replace("Ljava/lang/Record;", "Ljava/lang/Object;");
                    }
                }
                super.visit(version, access & ~Opcodes.ACC_RECORD, name, signature, superName, interfaces);
            }

            @Override
            public RecordComponentVisitor visitRecordComponent(String name, String descriptor, String signature) {
                // The Record attribute is dropped: JD-Core ignores it and it would be inconsistent
                // with the java.lang.Object super class written above
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                if (removedMembers.contains(name + descriptor)) {
                    return null;
                }

                final MethodVisitor methodVisitor = super.visitMethod(access, name, descriptor, signature, exceptions);

                if (!"<init>".equals(name)) {
                    return methodVisitor;
                }

                // The canonical constructor of a record invokes java.lang.Record.<init>()
                return new MethodVisitor(Opcodes.ASM9, methodVisitor) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
                        if ((opcode == Opcodes.INVOKESPECIAL) && ClassFileMetadata.RECORD_SUPER_NAME.equals(owner) && "<init>".equals(name)) {
                            owner = "java/lang/Object";
                        }
                        super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
                    }
                };
            }
        }, 0);

        return classWriter.toByteArray();
    }
}
