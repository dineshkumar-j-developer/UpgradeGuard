package com.upgradeguard.impact.analyzer;

import com.upgradeguard.impact.analyzer.dto.ArtifactApiMetadata;
import com.upgradeguard.impact.analyzer.dto.ClassApiMetadata;
import com.upgradeguard.impact.analyzer.dto.FieldApiMetadata;
import com.upgradeguard.impact.analyzer.dto.MethodApiMetadata;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Extracts structural class, constructor, method, and field metadata from Maven artifact JARs
 * using a pure-JDK JVM classfile (JVMS §4) binary reader.
 *
 * <p>Never loads or initializes untrusted classes from analyzed JARs.
 */
@Component
public class JarApiMetadataExtractor {

    private static final int CLASSFILE_MAGIC = 0xCAFEBABE;

    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_PROTECTED = 0x0004;
    private static final int ACC_STATIC = 0x0008;
    private static final int ACC_INTERFACE = 0x0200;
    private static final int ACC_ABSTRACT = 0x0400;

    private static final int CONSTANT_UTF8 = 1;
    private static final int CONSTANT_INTEGER = 3;
    private static final int CONSTANT_FLOAT = 4;
    private static final int CONSTANT_LONG = 5;
    private static final int CONSTANT_DOUBLE = 6;
    private static final int CONSTANT_CLASS = 7;
    private static final int CONSTANT_STRING = 8;
    private static final int CONSTANT_FIELDREF = 9;
    private static final int CONSTANT_METHODREF = 10;
    private static final int CONSTANT_INTERFACE_METHODREF = 11;
    private static final int CONSTANT_NAME_AND_TYPE = 12;
    private static final int CONSTANT_METHOD_HANDLE = 15;
    private static final int CONSTANT_METHOD_TYPE = 16;
    private static final int CONSTANT_DYNAMIC = 17;
    private static final int CONSTANT_INVOKE_DYNAMIC = 18;
    private static final int CONSTANT_MODULE = 19;
    private static final int CONSTANT_PACKAGE = 20;

    // Predictable metadata cache keyed by absolute path, file size, last-modified timestamp, and coordinates.
    private final Map<String, ArtifactApiMetadata> metadataCache = new ConcurrentHashMap<>();

    public void clearCache() {
        metadataCache.clear();
    }

    public int cacheSize() {
        return metadataCache.size();
    }

    public ArtifactApiMetadata extractFromLocalRepository(
            Path localRepositoryPath,
            String groupId,
            String artifactId,
            String version
    ) {
        if (localRepositoryPath == null || groupId == null || artifactId == null || version == null
                || groupId.isBlank() || artifactId.isBlank() || version.isBlank()) {
            return ArtifactApiMetadata.unavailable(groupId, artifactId, version,
                    "Local repository path or artifact coordinates are missing.");
        }
        Path jarPath = localRepositoryPath
                .resolve(groupId.replace('.', '/'))
                .resolve(artifactId)
                .resolve(version)
                .resolve(artifactId + "-" + version + ".jar");
        return extractFromJar(jarPath, groupId, artifactId, version);
    }

    public ArtifactApiMetadata extractFromJar(
            Path jarPath,
            String groupId,
            String artifactId,
            String version
    ) {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            return ArtifactApiMetadata.unavailable(groupId, artifactId, version,
                    "Artifact JAR not found: " + (jarPath == null ? "null" : jarPath.toString()));
        }

        Path normalizedJar = jarPath.toAbsolutePath().normalize();
        String cacheKey = buildCacheKey(normalizedJar, groupId, artifactId, version);
        if (cacheKey != null) {
            ArtifactApiMetadata cached = metadataCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }

        Map<String, ClassApiMetadata> classes = new LinkedHashMap<>();
        Set<String> packages = new LinkedHashSet<>();

        try (JarFile jar = new JarFile(normalizedJar.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.equals("module-info.class") || name.endsWith("/package-info.class")) {
                    continue;
                }
                // Skip multi-release duplicate classes outside default root for deterministic structural baseline.
                if (name.startsWith("META-INF/versions/")) {
                    continue;
                }
                try (InputStream in = new BufferedInputStream(jar.getInputStream(entry))) {
                    ClassApiMetadata meta = parseClassFile(in);
                    if (meta != null) {
                        classes.put(meta.className(), meta);
                        if (!meta.packageName().isEmpty()) {
                            packages.add(meta.packageName());
                        }
                    }
                } catch (IOException ignored) {
                    // Skip individual unreadable class entries without discarding valid metadata.
                }
            }
        } catch (IOException e) {
            return ArtifactApiMetadata.unavailable(groupId, artifactId, version,
                    "Failed to read artifact JAR: " + e.getMessage());
        }

        ArtifactApiMetadata extracted = new ArtifactApiMetadata(
                groupId,
                artifactId,
                version,
                normalizedJar.toString(),
                true,
                classes,
                packages,
                null
        );
        if (cacheKey != null) {
            metadataCache.put(cacheKey, extracted);
        }
        return extracted;
    }

    private String buildCacheKey(Path normalizedJar, String groupId, String artifactId, String version) {
        try {
            long size = Files.size(normalizedJar);
            long modified = Files.getLastModifiedTime(normalizedJar).toMillis();
            return normalizedJar + "|" + size + "|" + modified + "|" + groupId + "|" + artifactId + "|" + version;
        } catch (IOException e) {
            return null;
        }
    }

    ClassApiMetadata parseClassFile(InputStream input) throws IOException {
        DataInputStream in = new DataInputStream(input);
        int magic = in.readInt();
        if (magic != CLASSFILE_MAGIC) {
            return null;
        }
        in.readUnsignedShort(); // minor version
        in.readUnsignedShort(); // major version

        int cpCount = in.readUnsignedShort();
        String[] utf8 = new String[cpCount];
        int[] classNameIndex = new int[cpCount];

        for (int i = 1; i < cpCount; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case CONSTANT_UTF8 -> utf8[i] = in.readUTF();
                case CONSTANT_INTEGER, CONSTANT_FLOAT -> in.readInt();
                case CONSTANT_LONG, CONSTANT_DOUBLE -> {
                    in.readLong();
                    i++; // takes two constant pool slots
                }
                case CONSTANT_CLASS -> classNameIndex[i] = in.readUnsignedShort();
                case CONSTANT_STRING, CONSTANT_METHOD_TYPE, CONSTANT_MODULE, CONSTANT_PACKAGE -> in.readUnsignedShort();
                case CONSTANT_FIELDREF, CONSTANT_METHODREF, CONSTANT_INTERFACE_METHODREF,
                     CONSTANT_NAME_AND_TYPE, CONSTANT_DYNAMIC, CONSTANT_INVOKE_DYNAMIC -> {
                    in.readUnsignedShort();
                    in.readUnsignedShort();
                }
                case CONSTANT_METHOD_HANDLE -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new IOException("Unsupported constant pool tag: " + tag);
            }
        }

        int accessFlags = in.readUnsignedShort();
        int thisClassIdx = in.readUnsignedShort();
        int superClassIdx = in.readUnsignedShort();

        String thisClass = internalToFqcn(resolveClassName(thisClassIdx, utf8, classNameIndex));
        if (thisClass == null || thisClass.isBlank()) {
            return null;
        }
        String superClass = superClassIdx == 0 ? null : internalToFqcn(resolveClassName(superClassIdx, utf8, classNameIndex));

        int interfacesCount = in.readUnsignedShort();
        List<String> interfaces = new ArrayList<>(interfacesCount);
        for (int i = 0; i < interfacesCount; i++) {
            int ifaceIdx = in.readUnsignedShort();
            String iface = internalToFqcn(resolveClassName(ifaceIdx, utf8, classNameIndex));
            if (iface != null) {
                interfaces.add(iface);
            }
        }

        int fieldsCount = in.readUnsignedShort();
        List<FieldApiMetadata> fields = new ArrayList<>(fieldsCount);
        for (int i = 0; i < fieldsCount; i++) {
            int fAccess = in.readUnsignedShort();
            String fName = safeUtf8(in.readUnsignedShort(), utf8);
            String fDesc = safeUtf8(in.readUnsignedShort(), utf8);
            boolean fDeprecated = skipAttributesAndCheckDeprecated(in, utf8);
            fields.add(new FieldApiMetadata(
                    fName,
                    fDesc,
                    fAccess,
                    (fAccess & ACC_PUBLIC) != 0,
                    (fAccess & ACC_PROTECTED) != 0,
                    (fAccess & ACC_STATIC) != 0,
                    fDeprecated
            ));
        }

        int methodsCount = in.readUnsignedShort();
        List<MethodApiMetadata> methods = new ArrayList<>();
        List<MethodApiMetadata> constructors = new ArrayList<>();
        for (int i = 0; i < methodsCount; i++) {
            int mAccess = in.readUnsignedShort();
            String mName = safeUtf8(in.readUnsignedShort(), utf8);
            String mDesc = safeUtf8(in.readUnsignedShort(), utf8);
            boolean mDeprecated = skipAttributesAndCheckDeprecated(in, utf8);
            MethodApiMetadata meta = new MethodApiMetadata(
                    mName,
                    mDesc,
                    countParameters(mDesc),
                    mAccess,
                    (mAccess & ACC_PUBLIC) != 0,
                    (mAccess & ACC_PROTECTED) != 0,
                    (mAccess & ACC_STATIC) != 0,
                    mDeprecated
            );
            if (meta.isConstructor()) {
                constructors.add(meta);
            } else if (!"<clinit>".equals(mName)) {
                methods.add(meta);
            }
        }

        boolean deprecated = skipAttributesAndCheckDeprecated(in, utf8);
        int lastDot = thisClass.lastIndexOf('.');
        String pkg = lastDot > 0 ? thisClass.substring(0, lastDot) : "";
        String simple = lastDot >= 0 ? thisClass.substring(lastDot + 1) : thisClass;

        return new ClassApiMetadata(
                thisClass,
                pkg,
                simple,
                accessFlags,
                superClass,
                interfaces,
                methods,
                constructors,
                fields,
                (accessFlags & ACC_PUBLIC) != 0,
                (accessFlags & ACC_PROTECTED) != 0,
                (accessFlags & ACC_INTERFACE) != 0,
                (accessFlags & ACC_ABSTRACT) != 0,
                deprecated
        );
    }

    private static boolean skipAttributesAndCheckDeprecated(DataInputStream in, String[] utf8) throws IOException {
        int attrCount = in.readUnsignedShort();
        boolean deprecated = false;
        for (int i = 0; i < attrCount; i++) {
            String attrName = safeUtf8(in.readUnsignedShort(), utf8);
            int attrLen = in.readInt();
            if ("Deprecated".equals(attrName)) {
                deprecated = true;
            }
            skipFully(in, attrLen);
        }
        return deprecated;
    }

    private static void skipFully(DataInputStream in, int bytesToSkip) throws IOException {
        int remaining = bytesToSkip;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() == -1) {
                    throw new IOException("Unexpected EOF while skipping classfile attribute bytes.");
                }
                remaining--;
            } else {
                remaining -= (int) skipped;
            }
        }
    }

    private static String resolveClassName(int classIdx, String[] utf8, int[] classNameIndex) {
        if (classIdx <= 0 || classIdx >= classNameIndex.length) {
            return null;
        }
        return safeUtf8(classNameIndex[classIdx], utf8);
    }

    private static String safeUtf8(int idx, String[] utf8) {
        if (idx <= 0 || idx >= utf8.length) {
            return "";
        }
        return utf8[idx] == null ? "" : utf8[idx];
    }

    private static String internalToFqcn(String internal) {
        if (internal == null || internal.isBlank()) {
            return null;
        }
        return internal.replace('/', '.');
    }

    static int countParameters(String descriptor) {
        if (descriptor == null || !descriptor.startsWith("(")) {
            return 0;
        }
        int end = descriptor.indexOf(')');
        if (end < 0) {
            return 0;
        }
        int count = 0;
        int i = 1;
        while (i < end) {
            char ch = descriptor.charAt(i);
            if (ch == '[') {
                while (i < end && descriptor.charAt(i) == '[') {
                    i++;
                }
                if (i >= end) {
                    break;
                }
                ch = descriptor.charAt(i);
            }
            if (ch == 'L') {
                int semi = descriptor.indexOf(';', i);
                if (semi < 0 || semi > end) {
                    break;
                }
                i = semi + 1;
                count++;
            } else {
                i++;
                count++;
            }
        }
        return count;
    }
}
