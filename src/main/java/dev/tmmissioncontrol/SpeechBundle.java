package dev.tmmissioncontrol;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The spoken clips, downloaded from the project's "speech" release on GitHub (made and published by
 * tools/make-speech.js). A small description file there holds the zip's hash; when it isn't the one installed,
 * the bundle has been updated and is downloaded again.
 */
final class SpeechBundle {
    private static final String BASE =
            "https://github.com/Villunus/terraforming-mars-telemetry/releases/download/speech/";
    /** Kept beside the clips: the description of the bundle they came from. Written last. */
    private static final String MARKER = "bundle.json";
    private static final long MAX_BYTES = 100_000_000;

    private static volatile String status = "";

    private SpeechBundle() {
    }

    /** The speech folder beside the saved games. */
    static Path dir() throws IOException {
        return LocalCert.dir().resolve("speech");
    }

    /** For the page: "Voices from 2026-12-10", what's being downloaded, or why there are none. */
    static String status() {
        return status;
    }

    /** Checks now, then every hour. */
    static void start() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "speech-bundle");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(SpeechBundle::check, 0, 60, TimeUnit.MINUTES);
    }

    private static void check() {
        JsonObject installed = null;
        try {
            installed = installed();
            describe(installed);
            HttpClient client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(20))
                    .build();
            byte[] description = get(client, "speech-bundle.json");
            JsonObject latest = JsonParser.parseString(new String(description, "UTF-8")).getAsJsonObject();
            String hash = latest.get("sha256").getAsString();
            if (installed != null && hash.equals(installed.get("sha256").getAsString())) {
                return;
            }
            status = installed == null ? "Downloading the voices…" : "Updating the voices…";
            byte[] zip = get(client, "speech-bundle.zip");
            if (!hash.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip)))) {
                throw new IOException("the download doesn't match its description");
            }
            Path fresh = dir().resolveSibling("speech.new");
            delete(fresh);
            unzip(zip, fresh);
            Files.write(fresh.resolve(MARKER), description);
            Speech.whenQuiet(() -> install(fresh, latest));
        } catch (Exception e) {
            // Offline, or caught mid-publish: keep the voices there are and try again in an hour.
            System.err.println("Speech bundle not updated: " + e.getMessage());
            if (installed == null) {
                status = "Couldn't download the voices; trying again within the hour";
            } else {
                describe(installed);
            }
        }
    }

    private static void install(Path fresh, JsonObject latest) {
        try {
            delete(dir());
            Files.move(fresh, dir());
            describe(latest);
        } catch (IOException e) {
            System.err.println("Speech bundle not installed: " + e.getMessage());
            status = "Couldn't install the voices; trying again within the hour";
        }
    }

    /** The installed bundle's description, or null when there isn't one that works. */
    private static JsonObject installed() throws IOException {
        Path marker = dir().resolve(MARKER);
        if (!Files.isRegularFile(marker)) {
            return null;
        }
        try {
            JsonObject bundle = JsonParser.parseString(Files.readString(marker)).getAsJsonObject();
            return bundle.has("sha256") && bundle.has("made") ? bundle : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void describe(JsonObject bundle) {
        status = bundle == null ? "" : "Voices from " + bundle.get("made").getAsString();
    }

    private static byte[] get(HttpClient client, String name) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + name))
                .timeout(Duration.ofMinutes(5))
                .header("User-Agent", "Terraforming-Mars-Telemetry-Updater")
                .build();
        HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException(name + " returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    /** Only .wav files, only inside {@code target}. */
    static void unzip(byte[] zip, Path target) throws IOException {
        Path root = target.toAbsolutePath().normalize();
        Files.createDirectories(root);
        long total = 0;
        try (ZipInputStream in = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                Path file = root.resolve(entry.getName()).normalize();
                if (!file.startsWith(root) || !entry.getName().endsWith(".wav")) {
                    throw new IOException("unexpected file in the bundle: " + entry.getName());
                }
                byte[] data = in.readNBytes((int) (MAX_BYTES - total) + 1);
                total += data.length;
                if (total > MAX_BYTES) {
                    throw new IOException("the bundle is too big");
                }
                Files.createDirectories(file.getParent());
                Files.write(file, data);
            }
        }
    }

    private static void delete(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(dir)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.delete(path);
        }
    }
}
