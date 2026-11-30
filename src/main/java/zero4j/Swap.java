package zero4j;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Finds the free OpenJDK build that matches an installation (same feature release, same
 * platform, JDK or JRE) through the foojay Disco API, downloads it, verifies its checksum and
 * unpacks it side by side. It never touches the original installation.
 */
public final class Swap {

    public static final String DEFAULT_API = "https://api.foojay.io/disco/v3.0";

    private final String api;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15)).build();

    public Swap(String api) {
        this.api = api.replaceAll("/+$", "");
    }

    /** The package the Disco API offers for a given install, or an explanation of why not. */
    public record Offer(String distribution, String version, String filename, String downloadUri,
            String checksum, String checksumType) {
    }

    public Offer find(Scanner.Install install, String distribution) throws IOException, InterruptedException {
        String os = os();
        boolean windows = os.equals("windows");
        Map<String, String> q = new java.util.LinkedHashMap<>();
        q.put("version", String.valueOf(install.feature()));
        q.put("distribution", distribution);
        q.put("architecture", arch());
        q.put("operating_system", os);
        q.put("archive_type", windows ? "zip" : "tar.gz");
        q.put("package_type", install.jre() ? "jre" : "jdk");
        q.put("javafx_bundled", "false");
        q.put("release_status", "ga");
        q.put("directly_downloadable", "true");
        q.put("latest", "available");
        StringBuilder url = new StringBuilder(api).append("/packages?");
        q.forEach((k, v) -> url.append(k).append('=')
                .append(URLEncoder.encode(v, StandardCharsets.UTF_8)).append('&'));

        List<Object> results = results(get(url.toString()));
        if (results.isEmpty()) {
            throw new IOException("No " + distribution + " " + q.get("package_type") + " "
                    + install.feature() + " for " + os + "/" + q.get("architecture")
                    + " on the Disco API. Try another --to distribution.");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> pkg = (Map<String, Object>) results.get(0);
        List<Object> ids = results(get(api + "/ids/" + pkg.get("id")));
        @SuppressWarnings("unchecked")
        Map<String, Object> detail = ids.isEmpty() ? Map.of() : (Map<String, Object>) ids.get(0);
        String uri = str(detail.get("direct_download_uri"));
        if (uri.isEmpty()) {
            throw new IOException("The Disco API returned no direct download for " + pkg.get("filename"));
        }
        return new Offer(str(pkg.get("distribution")), str(pkg.get("java_version")),
                str(pkg.get("filename")), uri, str(detail.get("checksum")), str(detail.get("checksum_type")));
    }

    /** Downloads, verifies and unpacks the offer into {@code into}; returns the new home. */
    public Path install(Offer offer, Path into) throws IOException, InterruptedException {
        Files.createDirectories(into);
        Path archive = into.resolve(offer.filename());
        HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(offer.downloadUri()))
                .timeout(Duration.ofMinutes(10)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() >= 300) {
            throw new IOException("Download failed with HTTP " + res.statusCode() + ": " + offer.downloadUri());
        }
        try (InputStream in = res.body()) {
            Files.copy(in, archive, StandardCopyOption.REPLACE_EXISTING);
        }
        verify(archive, offer);

        Path target = into.resolve(offer.distribution() + "-" + offer.version());
        Files.createDirectories(target);
        // tar ships with macOS, Linux and Windows 10+, and reads both .tar.gz and .zip
        Process tar = new ProcessBuilder("tar", "-xf", archive.toString(), "-C", target.toString())
                .redirectErrorStream(true).start();
        String out = new String(tar.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (tar.waitFor() != 0) {
            throw new IOException("Unpacking " + archive + " failed: " + out);
        }
        Files.delete(archive);
        try (Stream<Path> walk = Files.walk(target, 4)) {
            return walk.filter(Scanner::isHome).findFirst()
                    .orElseThrow(() -> new IOException("No Java home found in " + target));
        }
    }

    private static void verify(Path archive, Offer offer) throws IOException {
        String type = offer.checksumType().toLowerCase(Locale.ROOT).replace("-", "");
        if (offer.checksum().isEmpty() || !(type.equals("sha256") || type.equals("sha1"))) {
            System.err.println("[zero4j] no checksum published for " + offer.filename() + "; not verified");
            return;
        }
        try (InputStream in = Files.newInputStream(archive)) {
            MessageDigest md = MessageDigest.getInstance(type.equals("sha256") ? "SHA-256" : "SHA-1");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) {
                md.update(buf, 0, n);
            }
            String actual = HexFormat.of().formatHex(md.digest());
            if (!actual.equalsIgnoreCase(offer.checksum().trim())) {
                Files.delete(archive);
                throw new IOException("Checksum mismatch for " + offer.filename() + ": expected "
                        + offer.checksum() + ", got " + actual + ". Download deleted.");
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String get(String url) throws IOException, InterruptedException {
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url))
                .header("Accept", "application/json").timeout(Duration.ofSeconds(30)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() >= 300) {
            throw new IOException("Disco API returned HTTP " + res.statusCode() + " for " + url);
        }
        return res.body();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> results(String body) {
        Object parsed = Json.parse(body);
        if (parsed instanceof Map<?, ?> m && m.get("result") instanceof List<?> l) {
            return (List<Object>) l;
        }
        return parsed instanceof List<?> l ? (List<Object>) l : List.of();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    static String os() {
        String n = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (n.contains("mac")) {
            return "macos";
        }
        if (n.contains("win")) {
            return "windows";
        }
        return Files.exists(Path.of("/etc/alpine-release")) ? "alpine_linux" : "linux";
    }

    static String arch() {
        String a = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return switch (a) {
            case "amd64", "x86_64" -> "x64";
            case "aarch64", "arm64" -> "aarch64";
            default -> a;
        };
    }
}
