import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Build helper behind the Makefile. Plain Java so it behaves the same on every OS. */
public class Build {
    static final String PLATFORM = "36", BUILD_TOOLS = "36.0.0", CMDLINE_TOOLS = "13114758";

    static final String OS = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    static final boolean WINDOWS = OS.contains("win") && !OS.contains("darwin");
    static final boolean MAC = OS.contains("mac") || OS.contains("darwin");
    static final Path ROOT = Path.of("").toAbsolutePath();

    public static void main(String[] args) throws Exception {
        if (!Files.exists(ROOT.resolve("settings.gradle.kts"))) fail("Run make from the project folder.");
        if (Runtime.version().feature() < 17) {
            fail("Java 17 or newer is needed, but this is " + Runtime.version() + ". Install JDK 21 and try again.");
        }
        switch (args.length == 0 ? "release" : args[0]) {
            case "release" -> apk(false);
            case "debug" -> apk(true);
            case "install" -> install(apk(false));
            case "install-debug" -> install(apk(true));
            case "test" -> gradle(sdk(), ":app:testReleaseUnitTest");
            case "clean" -> { delete(ROOT.resolve("app/build")); delete(ROOT.resolve("build")); delete(ROOT.resolve("dist")); }
            default -> System.out.println("""
                make                same as make release
                make release        optimized, signed APK (dist/doorstop.apk)
                make debug          unoptimized, debuggable APK (dist/doorstop-debug.apk)
                make install        build release, then install on a phone connected over USB
                make install-debug  build debug, then install it next to the release app
                make test           run the rule tests
                make clean          delete build output (keeps your signing key)""");
        }
    }

    static Path apk(boolean debug) throws Exception {
        Path sdk = sdk();
        signingKey();
        gradle(sdk, debug ? ":app:assembleDebug" : ":app:assembleRelease");
        Path built = ROOT.resolve("app/build/outputs/apk/" + (debug ? "debug/app-debug.apk" : "release/app-release.apk"));
        Path apk = ROOT.resolve(debug ? "dist/doorstop-debug.apk" : "dist/doorstop.apk");
        // Refuse to hand over an APK that a phone would reject.
        List<String> verify = new ArrayList<>(List.of(java()));
        if (Runtime.version().feature() >= 22) verify.add("--enable-native-access=ALL-UNNAMED"); // silences a JDK warning
        verify.addAll(List.of("-jar", sdk.resolve("build-tools/" + BUILD_TOOLS + "/lib/apksigner.jar").toString(),
            "verify", "--min-sdk-version", "26", built.toString()));
        run(Map.of(), verify.toArray(String[]::new));
        Files.createDirectories(apk.getParent());
        Files.copy(built, apk, StandardCopyOption.REPLACE_EXISTING);
        System.out.printf("%nSigned %s APK ready: %s (%.1f MB)%n", debug ? "debug" : "release", apk, Files.size(apk) / 1e6);
        return apk;
    }

    static void install(Path apk) throws Exception {
        Path adb = sdk().resolve("platform-tools/" + (WINDOWS ? "adb.exe" : "adb"));
        if (!Files.exists(adb)) sdkmanager(sdk(), "platform-tools");
        run(Map.of(), adb.toString(), "install", "-r", apk.toString());
    }

    // ---- Signing ----

    /** Android only accepts updates signed with the same key, so the key is made once and then reused. */
    static void signingKey() throws Exception {
        Path dir = ROOT.resolve("signing"), key = dir.resolve("release.p12"), props = dir.resolve("signing.properties");
        if (Files.exists(key) && Files.exists(props)) return;
        if (Files.exists(key) || Files.exists(props)) {
            fail("signing/ is incomplete. Restore both release.p12 and signing.properties from your backup, "
                + "or delete the folder to start over with a new key (the installed app must then be uninstalled first).");
        }
        System.out.println("Creating your signing key in signing/ (first build only)");
        Files.createDirectories(dir);
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Path keytool = Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "keytool.exe" : "keytool");
        run(Map.of("DOORSTOP_KEY_PASSWORD", password), keytool.toString(), "-genkeypair",
            "-alias", "doorstop", "-keyalg", "RSA", "-keysize", "4096", "-validity", "36500",
            "-storetype", "PKCS12", "-keystore", key.toString(),
            "-storepass:env", "DOORSTOP_KEY_PASSWORD", "-dname", "CN=Doorstop");
        Files.writeString(props, "alias=doorstop\npassword=" + password + "\n");
        for (Path p : List.of(key, props)) { // owner only, where the OS supports it
            p.toFile().setReadable(false, false);
            p.toFile().setReadable(true, true);
        }
    }

    // ---- Android SDK ----

    static Path sdk() throws Exception {
        Path sdk = findSdk();
        if (sdk == null) {
            sdk = defaultSdk();
            System.out.println("No Android SDK found. Setting one up in " + sdk);
        }
        List<String> missing = new ArrayList<>();
        if (!Files.exists(sdk.resolve("platforms/android-" + PLATFORM + "/android.jar"))) missing.add("platforms;android-" + PLATFORM);
        if (!Files.exists(sdk.resolve("build-tools/" + BUILD_TOOLS + "/lib/apksigner.jar"))) missing.add("build-tools;" + BUILD_TOOLS);
        if (!missing.isEmpty()) sdkmanager(sdk, missing.toArray(String[]::new));
        return sdk;
    }

    static Path findSdk() throws IOException {
        List<String> candidates = new ArrayList<>();
        Path local = ROOT.resolve("local.properties");
        if (Files.exists(local)) {
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(local)) { p.load(in); }
            candidates.add(p.getProperty("sdk.dir"));
        }
        candidates.add(System.getenv("ANDROID_HOME"));
        candidates.add(System.getenv("ANDROID_SDK_ROOT"));
        candidates.add(defaultSdk().toString());
        for (String c : candidates) {
            if (c != null && !c.isBlank() && Files.isDirectory(Path.of(c))) return Path.of(c).toAbsolutePath();
        }
        return null;
    }

    static Path defaultSdk() {
        String home = System.getProperty("user.home");
        if (WINDOWS) {
            String local = System.getenv("LOCALAPPDATA");
            return Path.of(local != null ? local : home + "/AppData/Local", "Android", "Sdk");
        }
        return MAC ? Path.of(home, "Library/Android/sdk") : Path.of(home, "Android/Sdk");
    }

    static void sdkmanager(Path sdk, String... packages) throws Exception {
        Path tools = sdk.resolve("cmdline-tools/latest");
        Path manager = tools.resolve("bin/" + (WINDOWS ? "sdkmanager.bat" : "sdkmanager"));
        if (!Files.exists(manager)) {
            String os = WINDOWS ? "win" : MAC ? "mac" : "linux";
            String url = "https://dl.google.com/android/repository/commandlinetools-" + os + "-" + CMDLINE_TOOLS + "_latest.zip";
            System.out.println("Downloading Android command-line tools");
            unzip(url, tools);
            try (Stream<Path> bin = Files.list(tools.resolve("bin"))) { bin.forEach(f -> f.toFile().setExecutable(true)); }
        }
        // sdkmanager asks you to accept Google's licenses in the terminal.
        List<String> cmd = new ArrayList<>(WINDOWS ? List.of("cmd", "/c", manager.toString()) : List.of(manager.toString()));
        cmd.add("--sdk_root=" + sdk);
        cmd.addAll(List.of(packages));
        run(Map.of("JAVA_HOME", System.getProperty("java.home")), cmd.toArray(String[]::new));
    }

    /** Unpacks the archive, dropping its top-level folder. */
    static void unzip(String url, Path target) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(URI.create(url).toURL().openStream())) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                Path out = target.resolve(e.getName().substring(e.getName().indexOf('/') + 1)).normalize();
                if (!out.startsWith(target)) throw new IOException("Unsafe path in archive: " + e.getName());
                if (e.isDirectory()) { Files.createDirectories(out); continue; }
                Files.createDirectories(out.getParent());
                Files.copy(zip, out, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    // ---- Helpers ----

    /** Runs the Gradle wrapper directly, which avoids gradlew / gradlew.bat differences. */
    static void gradle(Path sdk, String task) throws Exception {
        run(Map.of("ANDROID_HOME", sdk.toString(), "ANDROID_SDK_ROOT", sdk.toString()), java(),
            "-classpath", ROOT.resolve("gradle/wrapper/gradle-wrapper.jar").toString(),
            "org.gradle.wrapper.GradleWrapperMain", "--console=plain", task);
    }

    static String java() {
        return Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "java.exe" : "java").toString();
    }

    static void run(Map<String, String> env, String... cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd).inheritIO().directory(ROOT.toFile());
        pb.environment().putAll(env);
        int code = pb.start().waitFor();
        if (code != 0) fail(Path.of(cmd[0]).getFileName() + " failed (exit code " + code + ")");
    }

    static void delete(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }

    static void fail(String message) {
        System.err.println("\nError: " + message);
        System.exit(1);
    }
}
