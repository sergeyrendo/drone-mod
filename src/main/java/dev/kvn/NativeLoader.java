package dev.kvn;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;

/** Extract this mod's private JNI library once, including when loaded by ModLauncher. */
public final class NativeLoader {
    // Must match Java_dev_kvn_NativeLoader_apiVersion in native/src/lib.rs.
    private static final int API_VERSION = 4;

    private NativeLoader() {}

    // JVM class initialization also serializes concurrent calls from client and server.
    public static void load() {}

    private static native int apiVersion();

    private static String platform() {
        String system = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String os;
        if (system.startsWith("windows")) os = "windows";
        else if (system.startsWith("mac")) os = "macos";
        else if (system.startsWith("linux")) os = "linux";
        else throw new UnsatisfiedLinkError("Unsupported KVN operating system " + system);
        String arch = switch (System.getProperty("os.arch").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "arm64", "aarch64" -> "aarch64";
            default -> throw new UnsatisfiedLinkError("Unsupported KVN JVM architecture " + System.getProperty("os.arch"));
        };
        return os + "-" + arch;
    }

    static {
        String platform = platform();
        String name = System.mapLibraryName("kvn_native");
        String path = "/natives/" + platform + "/" + name;
        try (var source = NativeLoader.class.getResourceAsStream(path)) {
            if (source == null) {
                throw new UnsatisfiedLinkError("Missing " + path + ". Install the universal KVN JAR or a build for " + platform);
            }
            var directory = Files.createTempDirectory("kvn-");
            directory.toFile().deleteOnExit();
            var binary = directory.resolve(name);
            Files.copy(source, binary);
            binary.toFile().deleteOnExit();
            System.load(binary.toAbsolutePath().toString());
            int loaded = apiVersion();
            if (loaded != API_VERSION) {
                throw new UnsatisfiedLinkError("Expected KVN JNI API " + API_VERSION + ", got " + loaded);
            }
        } catch (IOException | UnsatisfiedLinkError e) {
            var error = new UnsatisfiedLinkError("Cannot load KVN " + path + " via " +
                    System.getProperty("java.io.tmpdir") + ". " + e.getMessage());
            error.initCause(e);
            throw error;
        }
    }
}
