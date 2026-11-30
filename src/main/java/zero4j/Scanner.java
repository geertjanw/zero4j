package zero4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds Java installations on this machine and works out what each one is. */
public final class Scanner {

    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    private static final Pattern VERSION = Pattern.compile("^(?:1\\.)?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:_(\\d+))?(?:\\.(\\d+))?");

    /** One Java installation and what Zero4J concluded about it. */
    public record Install(Path home, String vendor, String version, int feature, int update,
            int patch, boolean jre, boolean oracleJdk, String runtimeName, Licence licence,
            String note) {

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("home", home.toString());
            m.put("vendor", vendor);
            m.put("version", version);
            m.put("feature", feature);
            m.put("jre", jre);
            m.put("oracleJdk", oracleJdk);
            m.put("runtimeName", runtimeName);
            m.put("licence", licence.label);
            m.put("explanation", licence.explanation);
            m.put("note", note);
            return m;
        }
    }

    private final boolean exec;

    public Scanner(boolean exec) {
        this.exec = exec;
    }

    /** Where Java usually lives, per platform, plus JAVA_HOME and the java on the PATH. */
    public static List<Path> defaultRoots() {
        String home = System.getProperty("user.home");
        List<String> roots = new ArrayList<>(List.of(
                // macOS
                "/Library/Java/JavaVirtualMachines",
                home + "/Library/Java/JavaVirtualMachines",
                "/Library/Internet Plug-Ins/JavaAppletPlugin.plugin/Contents/Home",
                // Linux
                "/usr/lib/jvm", "/usr/java", "/usr/local/java", "/opt", "/opt/java",
                // version managers and IDEs
                home + "/.sdkman/candidates/java", home + "/.jdks", home + "/.gradle/jdks",
                home + "/.asdf/installs/java", home + "/.local/share/mise/installs/java",
                home + "/.zero4j/jdks"));
        if (WINDOWS) {
            for (String pf : new String[] {System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)")}) {
                if (pf != null) {
                    for (String v : new String[] {"Java", "Eclipse Adoptium", "Amazon Corretto",
                            "Microsoft", "Zulu", "BellSoft", "Semeru", "RedHat"}) {
                        roots.add(pf + "\\" + v);
                    }
                }
            }
        }
        String javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null && !javaHome.isBlank()) {
            roots.add(javaHome);
        }
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(java.io.File.pathSeparator)) {
                Path java = Path.of(dir, WINDOWS ? "java.exe" : "java");
                if (Files.isRegularFile(java)) {
                    try {
                        // /usr/bin/java is usually a chain of symlinks into the real home
                        Path real = java.toRealPath().getParent().getParent();
                        roots.add(real.toString());
                    } catch (IOException ignored) {
                        // a dangling link: nothing to scan
                    }
                }
            }
        }
        List<Path> out = new ArrayList<>();
        for (String r : roots) {
            out.add(Path.of(r));
        }
        return out;
    }

    /** Scans the roots, depth-first, and returns each distinct installation once. */
    public List<Install> scan(List<Path> roots, int depth) {
        Set<Path> homes = new LinkedHashSet<>();
        for (Path root : roots) {
            collect(root, depth, homes);
        }
        List<Install> out = new ArrayList<>();
        for (Path home : homes) {
            try {
                out.add(inspect(home));
            } catch (Exception e) {
                System.err.println("[zero4j] cannot inspect " + home + ": " + e.getMessage());
            }
        }
        return out;
    }

    private static void collect(Path dir, int depth, Set<Path> homes) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        for (Path candidate : new Path[] {dir, dir.resolve("Contents/Home")}) {
            if (isHome(candidate)) {
                try {
                    homes.add(candidate.toRealPath());
                } catch (IOException e) {
                    homes.add(candidate.toAbsolutePath().normalize());
                }
                return; // a JDK 8's jre/ subfolder is part of this home, not a second install
            }
        }
        if (depth <= 0) {
            return;
        }
        try (DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
            for (Path child : children) {
                if (Files.isDirectory(child) && !child.getFileName().toString().startsWith(".")) {
                    collect(child, depth - 1, homes);
                }
            }
        } catch (IOException | SecurityException ignored) {
            // unreadable folders are skipped, not fatal
        }
    }

    static boolean isHome(Path p) {
        Path java = p.resolve(WINDOWS ? "bin/java.exe" : "bin/java");
        return Files.isRegularFile(java) && (Files.isRegularFile(p.resolve("release"))
                || Files.isDirectory(p.resolve("lib")));
    }

    /** Works out vendor, version and licence from the release file, and the binary if needed. */
    public Install inspect(Path home) throws IOException {
        Map<String, String> release = readRelease(home.resolve("release"));
        String vendor = release.getOrDefault("IMPLEMENTOR", "");
        String version = release.getOrDefault("JAVA_RUNTIME_VERSION",
                release.getOrDefault("JAVA_VERSION", ""));
        String runtimeName = "";
        String vendorVersion = release.getOrDefault("IMPLEMENTOR_VERSION", "");

        // An Oracle-built home is either Oracle JDK (commercial terms) or Oracle's OpenJDK build
        // (GPL). The release file only sometimes says which, so ask the binary itself.
        boolean oracleBuilt = vendor.isEmpty() || vendor.startsWith("Oracle");
        if (oracleBuilt && exec) {
            Map<String, String> props = probe(home);
            runtimeName = props.getOrDefault("java.runtime.name", "");
            if (vendor.isEmpty()) {
                vendor = props.getOrDefault("java.vendor", "");
            }
            if (version.isEmpty()) {
                version = props.getOrDefault("java.runtime.version", props.getOrDefault("java.version", ""));
            }
            vendorVersion = props.getOrDefault("java.vendor.version", vendorVersion);
        }
        boolean commercial = "commercial".equals(release.get("BUILD_TYPE"))
                || runtimeName.contains("Java(TM)");
        boolean graal = vendorVersion.contains("GraalVM") || release.containsKey("GRAALVM_VERSION");
        boolean oracleJdk = vendor.startsWith("Oracle") && commercial;

        int[] v = parseVersion(version.isEmpty() ? release.getOrDefault("JAVA_VERSION", "") : version);
        Licence licence;
        if ((oracleJdk && graal) || (commercial && !oracleJdk)) {
            licence = Licence.CHECK; // Oracle GraalVM, IBM's SDK and unnamed Java(TM) builds have their own terms
        } else if (oracleJdk) {
            licence = Licence.forOracleJdk(v[0], v[1]);
        } else if (oracleBuilt && !exec && !release.containsKey("BUILD_TYPE")) {
            licence = Licence.CHECK; // can't tell Oracle JDK from Oracle OpenJDK without running it
        } else {
            licence = Licence.OPEN;
        }
        boolean jre = !Files.isRegularFile(home.resolve(WINDOWS ? "bin/javac.exe" : "bin/javac"));
        String note = oracleJdk ? Licence.note(v[0]) : "";
        return new Install(home, vendor.isEmpty() ? "unknown" : vendor, version, v[0], v[1], v[2],
                jre, oracleJdk, runtimeName, licence, note);
    }

    static Map<String, String> readRelease(Path file) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return m;
        }
        for (String line : Files.readAllLines(file, StandardCharsets.ISO_8859_1)) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                m.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim().replaceAll("^\"|\"$", ""));
            }
        }
        return m;
    }

    /** Runs {@code java -XshowSettings:properties -version} and reads the property dump. */
    static Map<String, String> probe(Path home) {
        Map<String, String> props = new LinkedHashMap<>();
        try {
            Process p = new ProcessBuilder(home.resolve(WINDOWS ? "bin/java.exe" : "bin/java").toString(),
                    "-XshowSettings:properties", "-version").redirectErrorStream(true).start();
            p.getOutputStream().close();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
            for (String line : out.split("\\R")) {
                int eq = line.indexOf(" = ");
                if (eq > 0) {
                    props.putIfAbsent(line.substring(0, eq).trim(), line.substring(eq + 3).trim());
                }
                // JDK 8 prints no java.runtime.name in some builds; the banner says it too
                if (line.startsWith("Java(TM) SE Runtime Environment")) {
                    props.putIfAbsent("java.runtime.name", "Java(TM) SE Runtime Environment");
                }
            }
        } catch (IOException | InterruptedException e) {
            props.put("error", e.toString());
        }
        return props;
    }

    /** Feature, update and patch from "1.8.0_391", "21.0.12", "21.0.13.1+2-LTS" and the like. */
    static int[] parseVersion(String s) {
        Matcher m = VERSION.matcher(s.trim());
        if (!m.find()) {
            return new int[] {0, 0, 0};
        }
        int feature = Integer.parseInt(m.group(1));
        int update = m.group(4) != null ? Integer.parseInt(m.group(4))
                : m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
        int patch = m.group(5) != null && m.group(4) == null ? Integer.parseInt(m.group(5)) : 0;
        return new int[] {feature, update, patch};
    }
}
