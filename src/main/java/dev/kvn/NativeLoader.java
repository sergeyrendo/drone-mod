package dev.kvn;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;

/** Extract this mod's private JNI library once, including when loaded by ModLauncher. */
public final class NativeLoader {
    private NativeLoader() {}

    // JVM class initialization also serializes concurrent calls from client and server.
    public static void load() {}

    static {
        String system = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String os = system.startsWith("windows") ? "windows" : system.startsWith("mac") ? "macos" : "linux";
        String arch = System.getProperty("os.arch").replace("amd64", "x86_64").replace("arm64", "aarch64");
        String name = System.mapLibraryName("kvn_native");
        String path = "/natives/" + os + "-" + arch + "/" + name;
        try (var source = NativeLoader.class.getResourceAsStream(path)) {
            if (source == null) {
                throw new UnsatisfiedLinkError("KVN requires " + path + ". Install the KVN jar built for " + os + "-" + arch);
            }
            var directory = Files.createTempDirectory("kvn-");
            directory.toFile().deleteOnExit();
            var binary = directory.resolve(name);
            Files.copy(source, binary);
            binary.toFile().deleteOnExit();
            System.load(binary.toAbsolutePath().toString());
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
