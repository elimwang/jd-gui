/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.classfile;

import org.jd.gui.util.JdkVersion;
import org.jd.core.v1.ClassFileToJavaSourceDecompiler;
import org.jd.core.v1.api.loader.Loader;
import org.jd.core.v1.api.loader.LoaderException;
import org.jd.core.v1.api.printer.Printer;
import org.jd.gui.util.decompiler.NormalizingLoader;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/**
 * Regression tests for the Java 8 to Java 21 syntax supported by JD-GUI through JD-Core:
 * invokedynamic string concatenation (Java 9), module declarations (Java 9), switch expressions
 * (Java 14), nested/anonymous classes, records and sealed types (Java 16/17).
 * <p>
 * The samples are compiled with the JDK running the build; the tests are skipped when it is older
 * than Java 17.
 */
public class JavaSyntaxSupportTest {

    protected Path classes;

    @Before
    public void checkJdk() {
        Assume.assumeTrue("Java 17 or more is required to compile the samples", JdkVersion.feature() >= 17);
    }

    @Test
    public void testSwitchExpressionIsRebuilt() throws Exception {
        classes = compile(singleton("sample/Switches.java",
                "package sample;\n" +
                "import java.util.List;\n" +
                "public class Switches {\n" +
                "    public int returned(int x) { return switch (x) { case 1 -> 10; case 2 -> 20; default -> 30; }; }\n" +
                "    public int assigned(int x) { int y = switch (x) { case 1 -> 10; default -> 30; }; return y + 1; }\n" +
                "    public String yielded(int x) { int r = switch (x) { case 1 -> { int a = x * 3; yield a + 1; } default -> 0; }; return \"r\" + r; }\n" +
                "    public int nested(int x) { return 1 + switch (x) { case 1 -> 2; default -> 3; }; }\n" +
                "    public boolean flag(int x) { return switch (x) { case 1 -> true; default -> false; }; }\n" +
                "    public String name(int x) { String r = switch (x) { case 1 -> \"a\"; default -> \"b\"; }; return r + \"!\"; }\n" +
                "    public long wide(int x) { return switch (x) { case 1 -> 100000L; default -> -100000L; }; }\n" +
                "    public List<String> list(int x) { return switch (x) { case 1 -> List.of(\"a\"); default -> List.of(); }; }\n" +
                "}\n"));

        String returned = decompile("sample/Switches");

        // The value of every branch must be kept: JD-Core used to emit empty cases followed by the
        // value of the last branch only
        assertFalse(returned, returned.contains("// Byte code:"));
        assertTrue(returned, returned.contains("case 1:"));
        assertTrue(returned, count(returned, "i = ") >= 4);
        assertTrue(returned, returned.contains("return i;"));

        // The synthetic variable must be declared, with a usable type
        assertTrue(returned, returned.contains("int i;"));
        assertTrue(returned, returned.contains("boolean bool"));
        assertTrue(returned, returned.contains("String str"));
        assertTrue(returned, returned.contains("long l"));
        assertTrue(returned, returned.contains("List<String>"));
        assertTrue(returned, returned.contains("list = List.of(\"a\")"));
        // Generic arguments of the value must be bound to the variable type ('List.of((E) "a")' is
        // not compilable)
        assertFalse(returned, returned.contains("(E)"));

        String source = returned;

        // 'int y = switch (...)' -> the branch values are assigned to a synthetic variable
        assertTrue(source, source.contains("int y = i;"));
        // Values used by an enclosing expression must be kept too
        assertTrue(source, source.contains("return 1 + i;"));
    }

    @Test
    public void testPatternMatchingInstanceofKeepsReturnedValues() throws Exception {
        classes = compile(singleton("sample/Patterns.java",
                "package sample;\n" +
                "public class Patterns {\n" +
                "    public boolean positive(Object o) { return o instanceof Integer i && i > 0; }\n" +
                "    public boolean text(Object o) { return o instanceof String s && !s.isEmpty(); }\n" +
                "    public boolean negated(Object o) { return !(o instanceof String s) || s.isEmpty(); }\n" +
                "    public int length(Object o) { if (o instanceof String s && s.length() > 2) { return s.length(); } return 0; }\n" +
                "}\n"));

        String source = decompile("sample/Patterns");

        // javac stores the pattern variable (astore) inside the condition and jumps to a shared
        // 'return' block. The value of the branch used to be dropped, producing 'if (i > 0);'
        // followed by 'return false;' and a method without the 'return' of its 'else' path.
        assertFalse(source, source.contains("// Byte code:"));
        assertFalse(source, source.contains("INTERNAL ERROR"));
        assertEquals(source, 4, count(source, "return true;"));
        assertTrue(source, source.contains("return s.length();"));
        assertTrue(source, source.contains("return 0;"));
    }

    @Test
    public void testIndyStringConcatenationKeepsAllOperands() throws Exception {
        classes = compile(singleton("sample/Concatenation.java",
                "package sample;\n" +
                "public class Concatenation {\n" +
                "    public String path(String x, String y) { return x + \"/\" + y; }\n" +
                "    public String all(String a, int b, long c, double d, char e) { return \"a=\" + a + \",b=\" + b + \",c=\" + c + \",d=\" + d + \",e=\" + e; }\n" +
                "}\n"));

        String source = decompile("sample/Concatenation");

        // Java 9+ compiles string concatenation with a StringConcatFactory invokedynamic call whose
        // recipe is '\u0001/\u0001': every placeholder must consume its own operand
        assertTrue(source, source.contains("\"/\" + y"));
        assertTrue(source, source.contains("\",b=\" + b"));
        assertTrue(source, source.contains("\",c=\" + c"));
        assertTrue(source, source.contains("\",d=\" + d"));
        assertTrue(source, source.contains("\",e=\" + e"));
    }

    @Test
    public void testModuleInfoIsDecompiled() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("module-info.java",
                "module sample.nine {\n" +
                "    requires java.logging;\n" +
                "    exports sample.nine;\n" +
                "}\n");
        sources.put("sample/nine/Tools.java",
                "package sample.nine;\n" +
                "public class Tools { public String name() { return \"tools\"; } }\n");
        classes = compile(sources);

        String source = decompile("module-info");

        // The 'Module' attribute has no version (version_index = 0): JD-Core must not fail on it
        assertTrue(source, source.contains("module sample.nine"));
        assertTrue(source, source.contains("requires java.logging"));
        assertTrue(source, source.contains("exports sample.nine"));
    }

    @Test
    public void testNestedTypesAreNotDuplicated() throws Exception {
        classes = compile(singleton("sample/Outer.java",
                "package sample;\n" +
                "public class Outer {\n" +
                "    public interface Shape {\n" +
                "        class Circle implements Shape {}\n" +
                "        class Rect implements Shape {}\n" +
                "    }\n" +
                "    public static class Builder {}\n" +
                "}\n"));

        String source = decompile("sample/Outer");

        // A nested type belongs to its direct enclosing type only: it used to be expanded both in
        // 'Outer' and in 'Outer$Shape'
        assertEquals(source, 1, count(source, "class Circle"));
        assertEquals(source, 1, count(source, "class Rect"));
        assertEquals(source, 1, count(source, "class Builder"));
    }

    @Test
    public void testAnonymousInnerClassIsDecompiled() throws Exception {
        classes = compile(singleton("sample/Anonymous.java",
                "package sample;\n" +
                "public class Anonymous {\n" +
                "    private int secret = 42;\n" +
                "    public Runnable runnable() {\n" +
                "        return new Runnable() { public void run() { System.out.println(secret); } };\n" +
                "    }\n" +
                "}\n"));

        String source = decompile("sample/Anonymous$1");

        // An inner class decompiled without its enclosing class must not fail
        assertFalse(source, source.contains("INTERNAL ERROR"));
        assertFalse(source, source.contains("// Byte code:"));
        assertTrue(source, source.contains("class Anonymous$1") || source.contains("Runnable"));
    }

    @Test
    public void testRecordAndSealedAreDecompiledWithoutByteCode() throws Exception {
        classes = compile(singleton("sample/Shapes.java",
                "package sample;\n" +
                "public sealed interface Shapes permits Shapes.Point, Shapes.Circle {\n" +
                "    record Point(int x, int y) implements Shapes {}\n" +
                "    record Circle(double radius) implements Shapes {}\n" +
                "}\n"));

        String source = decompile("sample/Shapes");

        assertFalse(source, source.contains("extends Record"));
        assertFalse(source, source.contains("<illegal opcode>"));
        assertFalse(source, source.contains("// Byte code:"));
        assertTrue(source, source.contains("interface Shapes"));
        assertTrue(source, source.contains("int x"));
        assertTrue(source, source.contains("double radius"));
    }

    @Test
    public void testPatternMatchingSwitchIsRebuiltAsInstanceofChain() throws Exception {
        Assume.assumeTrue("Java 21 or more is required to compile the samples", JdkVersion.feature() >= 21);

        classes = compile(singleton("sample/PatternSwitch.java",
                "package sample;\n" +
                "public class PatternSwitch {\n" +
                "    public sealed interface Shape permits Circle, Square {}\n" +
                "    public record Circle(double radius) implements Shape {}\n" +
                "    public record Square(double side) implements Shape {}\n" +
                "    public static String describe(Object o) { return switch (o) {\n" +
                "        case null -> \"null\";\n" +
                "        case String s -> \"string \" + s;\n" +
                "        default -> \"other\"; }; }\n" +
                "    public static double area(Shape s) { return switch (s) {\n" +
                "        case Circle c -> 3.0 * c.radius();\n" +
                "        case Square q -> q.side() * q.side(); }; }\n" +
                "    public static int point(Object o) { return switch (o) {\n" +
                "        case Circle(double r) -> (int)r;\n" +
                "        default -> 0; }; }\n" +
                "    public static void print(Object o) { switch (o) {\n" +
                "        case String s -> System.out.println(\"string \" + s);\n" +
                "        case Integer i -> System.out.println(\"int \" + i);\n" +
                "        default -> System.out.println(\"other\"); } }\n" +
                "}\n"));

        String source = decompile("sample/PatternSwitch");

        // javac compiles a pattern matching switch as a 'SwitchBootstraps.typeSwitch' invokedynamic
        // call followed by a 'lookupswitch' on the returned index: it must be rebuilt as a chain of
        // 'instanceof' tests, not dumped as byte code
        assertFalse(source, source.contains("// Byte code:"));
        assertFalse(source, source.contains("typeSwitch"));
        assertTrue(source, source.contains("instanceof String"));
        assertTrue(source, source.contains("instanceof Circle"));
        assertTrue(source, source.contains("instanceof Square"));
        // 'case null'
        assertTrue(source, source.contains("== null"));
        // The accessors of the record deconstruction must be called
        assertTrue(source, source.contains("radius()"));
        assertTrue(source, source.contains("side()"));
        // An exhaustive switch on a sealed type has no 'default' branch: javac adds one which throws
        assertTrue(source, source.contains("MatchException"));
    }

    @Test
    public void testNestedSwitchExpressionKeepsDefaultBranch() throws Exception {
        Assume.assumeTrue("Java 21 or more is required to compile the samples", JdkVersion.feature() >= 21);

        classes = compile(singleton("sample/NestedSwitch.java",
                "package sample;\n" +
                "public class NestedSwitch {\n" +
                "    public static int nested(int a, int b) { return switch (a) {\n" +
                "        case 1 -> switch (b) { case 2 -> 20; default -> 21; };\n" +
                "        default -> a + b; }; }\n" +
                "    public static String mixed(int a, int b) { return \"v=\" + switch (a) {\n" +
                "        case 1 -> \"one\";\n" +
                "        case 2 -> switch (b) { case 3 -> \"two-three\"; default -> \"two\"; };\n" +
                "        default -> \"other\"; }; }\n" +
                "    public static int nestedStatement(int a, int b) { int r = 0;\n" +
                "        switch (a) { case 1: switch (b) { case 2: r = 20; break; default: r = 21; } break;\n" +
                "            default: r = a + b; } return r; }\n" +
                "}\n"));

        String source = decompile("sample/NestedSwitch");

        assertFalse(source, source.contains("// Byte code:"));
        // The 'default' branch of the inner switch used to be moved after the switch, where it was
        // executed by every branch: it must stay inside the inner switch
        assertEquals(source, 6, count(source, "default:"));
        assertTrue(source, source.contains("a + b"));
        // The values of both switches must be kept
        assertTrue(source, source.contains("20"));
        assertTrue(source, source.contains("21"));
        assertTrue(source, source.contains("two-three"));
        assertTrue(source, source.contains("\"v=\""));
    }

    @Test
    public void testEnumSwitchWithNullCaseUsesEnumSwitchBootstrap() throws Exception {
        Assume.assumeTrue("Java 21 or more is required to compile the samples", JdkVersion.feature() >= 21);

        classes = compile(singleton("sample/EnumSwitch.java",
                "package sample;\n" +
                "public class EnumSwitch {\n" +
                "    public enum Color { RED, GREEN, BLUE }\n" +
                "    public static String name(Color c) { return switch (c) {\n" +
                "        case null -> \"null\";\n" +
                "        case RED -> \"red\";\n" +
                "        case GREEN -> \"green\";\n" +
                "        default -> \"other\"; }; }\n" +
                "    public static void print(Color c) { switch (c) {\n" +
                "        case null -> System.out.println(\"null\");\n" +
                "        case RED -> System.out.println(\"red\");\n" +
                "        default -> System.out.println(\"other\"); } }\n" +
                "}\n"));

        String source = decompile("sample/EnumSwitch");

        // 'enumSwitch' has no 'Class' static argument (the enumeration type is the selector type)
        // and its static arguments are the names of the matched constants
        assertFalse(source, source.contains("// Byte code:"));
        assertFalse(source, source.contains("enumSwitch"));
        assertTrue(source, source.contains("== null"));
        assertTrue(source, source.contains("RED"));
        assertTrue(source, source.contains("GREEN"));
        assertTrue(source, source.contains("other"));
    }

    // --- Helpers --- //

    protected static Map<String, String> singleton(String path, String source) {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put(path, source);
        return sources;
    }

    protected Path compile(Map<String, String> sources) throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

        assertNotNull("A JDK is required to run this test", compiler);

        Path sourceDirectory = Files.createTempDirectory("jd-gui-syntax-src");
        Path classDirectory = Files.createTempDirectory("jd-gui-syntax-classes");
        List<File> files = new ArrayList<>();

        for (Map.Entry<String, String> entry : sources.entrySet()) {
            Path sourceFile = sourceDirectory.resolve(entry.getKey());
            Files.createDirectories(sourceFile.getParent());
            Files.write(sourceFile, entry.getValue().getBytes(StandardCharsets.UTF_8));
            files.add(sourceFile.toFile());
        }

        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            Iterable<? extends javax.tools.JavaFileObject> units = fileManager.getJavaFileObjectsFromFiles(files);
            JavaCompiler.CompilationTask task = compiler.getTask(null, fileManager, null,
                    Arrays.asList("-d", classDirectory.toString(), "-g"), null, units);

            assertTrue("The sample sources must compile", task.call());
        }

        return classDirectory;
    }

    protected String decompile(String internalName) throws Exception {
        final Map<String, byte[]> classFiles = new HashMap<>();
        Path root = classes;

        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(path -> path.toString().endsWith(".class")).forEach(path -> {
                try {
                    classFiles.put(root.relativize(path).toString().replace(File.separatorChar, '/').replace(".class", ""),
                            Files.readAllBytes(path));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }

        Loader loader = new Loader() {
            public boolean canLoad(String name) { return classFiles.containsKey(name); }
            public byte[] load(String name) throws LoaderException { return classFiles.get(name); }
        };

        // Same pipeline as the source viewers: records are normalized before decompilation
        NormalizingLoader normalizingLoader = new NormalizingLoader(loader, internalName, ClassFileMetadata.read(classFiles.get(internalName)));

        StringBuilder source = new StringBuilder();
        Map<String, Object> configuration = new HashMap<>();
        configuration.put("realignLineNumbers", false);

        new ClassFileToJavaSourceDecompiler().decompile(normalizingLoader, new TextPrinter(source), internalName, configuration);

        return source.toString();
    }

    protected static int count(String source, String token) {
        int count = 0;
        int index = source.indexOf(token);

        while (index >= 0) {
            count++;
            index = source.indexOf(token, index + token.length());
        }

        return count;
    }

    /** Minimal {@link Printer} that rebuilds a source close enough to what JD-GUI displays */
    protected static class TextPrinter implements Printer {
        protected final StringBuilder source;
        protected int indentationCount;

        TextPrinter(StringBuilder source) { this.source = source; }

        public void start(int maxLineNumber, int majorVersion, int minorVersion) {}
        public void end() {}
        public void printText(String text) { source.append(text); }
        public void printNumericConstant(String constant) { source.append(constant); }
        public void printStringConstant(String constant, String ownerInternalName) { source.append(constant); }
        public void printKeyword(String keyword) { source.append(keyword); }
        public void printDeclaration(int type, String internalTypeName, String name, String descriptor) { source.append(name); }
        public void printReference(int type, String internalTypeName, String name, String descriptor, String ownerInternalName) { source.append(name); }
        public void indent() { indentationCount++; }
        public void unindent() { if (indentationCount > 0) indentationCount--; }
        public void startLine(int lineNumber) { for (int i = 0; i < indentationCount; i++) source.append("  "); }
        public void endLine() { source.append('\n'); }
        public void extraLine(int count) {}
        public void startMarker(int type) { source.append("{\n"); }
        public void endMarker(int type) { source.append("\n}\n"); }
    }
}
