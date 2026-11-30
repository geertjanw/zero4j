package zero4j;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Zero4J: zero Oracle licence fees, zero audit surprises.
 *
 * <pre>
 * zero4j scan [path...] [--json] [--depth N] [--no-exec] [--fail-on-paid]
 * zero4j swap &lt;java-home&gt; [--to temurin] [--into dir] [--dry-run] [--api url]
 * </pre>
 */
public final class Main {

    public static final String VERSION = "0.1.0";

    private Main() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("--help") || args[0].equals("-h")) {
            usage();
            return;
        }
        List<String> positional = new ArrayList<>();
        Map<String, String> opts = new TreeMap<>();
        for (int i = 1; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--")) {
                boolean flag = List.of("--json", "--no-exec", "--fail-on-paid", "--dry-run").contains(a);
                opts.put(a, flag ? "true" : (i + 1 < args.length ? args[++i] : ""));
            } else {
                positional.add(a);
            }
        }
        switch (args[0]) {
            case "scan" -> System.exit(scan(positional, opts));
            case "swap" -> {
                try {
                    System.exit(swap(positional, opts));
                } catch (java.io.IOException e) {
                    System.err.println("zero4j: " + (e.getMessage() != null ? e.getMessage() : "cannot reach the Disco API (" + e + ")"));
                    System.exit(1);
                }
            }
            case "version", "--version" -> System.out.println("Zero4J " + VERSION);
            default -> usage();
        }
    }

    private static void usage() {
        System.out.println("""
                Zero4J %s: find Oracle JDKs that need a paid licence, and swap them for free OpenJDK builds.

                  zero4j scan [path...]          scan this machine (default locations, JAVA_HOME, PATH)
                         --json                  one JSON object per install, for fleet reports
                         --depth N               how deep to look under each path (default 3)
                         --no-exec               never run a java binary to identify it
                         --fail-on-paid          exit 2 when any install needs a paid licence (for CI)

                  zero4j swap <java-home>        install a free OpenJDK build matching that install
                         --to temurin            distribution from the foojay Disco API (default temurin;
                                                 also corretto, zulu, microsoft, liberica, sap_machine, ...)
                         --into DIR              where to unpack (default ~/.zero4j/jdks)
                         --dry-run               show what would be downloaded, change nothing

                Licence verdicts follow Oracle's published terms (Java SE Licensing FAQ, November 2026).
                Zero4J is not legal advice: it tells you where to look.
                """.formatted(VERSION));
    }

    private static int scan(List<String> paths, Map<String, String> opts) {
        List<Path> roots = new ArrayList<>();
        if (paths.isEmpty()) {
            roots.addAll(Scanner.defaultRoots());
        } else {
            paths.forEach(p -> roots.add(Path.of(p)));
        }
        int depth = Integer.parseInt(opts.getOrDefault("--depth", "3"));
        List<Scanner.Install> installs = new ArrayList<>(new Scanner(!opts.containsKey("--no-exec")).scan(roots, depth));
        installs.sort(java.util.Comparator.comparing((Scanner.Install i) -> i.licence().ordinal())
                .thenComparing(i -> i.home().toString()));

        if (opts.containsKey("--json")) {
            String host = hostName();
            for (Scanner.Install i : installs) {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("host", host);
                m.putAll(i.toMap());
                System.out.println(Json.write(m));
            }
        } else {
            print(installs);
        }
        boolean paid = installs.stream().anyMatch(i -> i.licence() == Licence.SUBSCRIPTION);
        return paid && opts.containsKey("--fail-on-paid") ? 2 : 0;
    }

    private static void print(List<Scanner.Install> installs) {
        if (installs.isEmpty()) {
            System.out.println("No Java installations found. Pass a path to scan: zero4j scan /some/dir");
            return;
        }
        System.out.printf("%-6s %-22s %-24s %s%n", "", "VERSION", "VENDOR", "LOCATION");
        for (Scanner.Install i : installs) {
            String kind = i.oracleJdk() ? "Oracle JDK" : i.vendor();
            System.out.printf("%-6s %-22s %-24s %s%n", i.licence().label,
                    trim(i.version() + (i.jre() ? " (JRE)" : ""), 22), trim(kind, 24), i.home());
        }
        long paid = installs.stream().filter(i -> i.licence() == Licence.SUBSCRIPTION).count();
        long stale = installs.stream().filter(i -> i.licence() == Licence.NO_FREE_UPDATES).count();
        long check = installs.stream().filter(i -> i.licence() == Licence.CHECK).count();
        System.out.println();
        System.out.printf("%d install%s: %d need a paid Oracle licence, %d have no more free updates, %d to check.%n",
                installs.size(), installs.size() == 1 ? "" : "s", paid, stale, check);
        for (Licence l : Licence.values()) {
            if (installs.stream().anyMatch(i -> i.licence() == l)) {
                System.out.printf("  %-6s %s%n", l.label, l.explanation);
            }
        }
        installs.stream().filter(i -> i.licence() == Licence.SUBSCRIPTION || i.licence() == Licence.NO_FREE_UPDATES)
                .findFirst().ifPresent(i -> System.out.println(
                        "\nSwap one for a free OpenJDK build of the same version:\n  zero4j swap \"" + i.home() + "\""));
    }

    private static int swap(List<String> paths, Map<String, String> opts) throws Exception {
        if (paths.size() != 1) {
            System.err.println("Usage: zero4j swap <java-home> [--to temurin] [--into dir] [--dry-run]");
            return 1;
        }
        Path home = Path.of(paths.get(0));
        if (!Scanner.isHome(home) && Scanner.isHome(home.resolve("Contents/Home"))) {
            home = home.resolve("Contents/Home");
        }
        if (!Scanner.isHome(home)) {
            System.err.println(home + " is not a Java installation (no bin/java).");
            return 1;
        }
        Scanner.Install install = new Scanner(!opts.containsKey("--no-exec")).inspect(home);
        String api = opts.getOrDefault("--api",
                System.getenv().getOrDefault("ZERO4J_DISCO_URL", Swap.DEFAULT_API));
        String to = opts.getOrDefault("--to", "temurin");
        Swap swap = new Swap(api);
        Swap.Offer offer = swap.find(install, to);

        System.out.printf("Replacing  %s %s (%s)%n", install.oracleJdk() ? "Oracle JDK" : install.vendor(),
                install.version(), install.licence().label);
        System.out.printf("with       %s %s%n", offer.distribution(), offer.version());
        System.out.printf("from       %s%n", offer.downloadUri());
        if (opts.containsKey("--dry-run")) {
            System.out.println("\nDry run: nothing downloaded.");
            return 0;
        }
        Path into = Path.of(opts.getOrDefault("--into", System.getProperty("user.home") + "/.zero4j/jdks"));
        Path newHome = swap.install(offer, into);
        Scanner.Install installed = new Scanner(true).inspect(newHome);
        System.out.printf("%nInstalled  %s %s (%s)%n  at %s%n", installed.vendor(), installed.version(),
                installed.licence().label, newHome);
        System.out.println("\nNext:");
        System.out.println("  1. Point JAVA_HOME (and PATH) at the new home, and test your applications on it.");
        System.out.println("  2. Then remove the old installation yourself; Zero4J never deletes it:");
        System.out.println("       " + home);
        return 0;
    }

    private static String trim(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    private static String hostName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
