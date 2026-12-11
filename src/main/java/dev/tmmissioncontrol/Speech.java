package dev.tmmissioncontrol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.prefs.Preferences;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;

/**
 * Speaks on this PC's speakers. The clips were made once with Amazon Polly (voice Matthew, tools/make-speech.js)
 * and come in the {@link SpeechBundle}, so nothing needs AWS while playing. "Your turn" also ships in the app.
 */
final class Speech {
    /** The switches on the page, which are also their names in the saved preferences. */
    static final String TURNS = "speakTurns";
    static final String MOVES = "speakMoves";

    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    private static final Map<String, Boolean> SWITCHES = new ConcurrentHashMap<>();
    /** One at a time, in order: a move is finished before "Your turn" starts. */
    private static final ExecutorService QUEUE = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "speech");
        thread.setDaemon(true);
        return thread;
    });

    private Speech() {
    }

    private static Preferences prefs() {
        return Preferences.userRoot().node("dev/tmmissioncontrol");
    }

    static boolean isOn(String what) {
        return SWITCHES.computeIfAbsent(what, key -> prefs().getBoolean(key, true));
    }

    static void setOn(String what, boolean on) {
        SWITCHES.put(what, on);
        prefs().putBoolean(what, on);
    }

    static void yourTurn() {
        say("your-turn");
    }

    /** A move an opponent has made: who ("opponent", or their color), and the game log's kind and name for it. */
    record Move(String who, String kind, String name) {
    }

    /** "Opponent plays Comet", "Red builds a city"; with several opponents, their color says which one. */
    static void move(Move move) {
        String[] clips = clipsFor(move, Speech::exists);
        if (clips.length > 0) {
            say(clips);
        }
    }

    /** Empty for moves nothing is said about. A name without a clip of its own gets a plainer one for its kind. */
    static String[] clipsFor(Move move, java.util.function.Predicate<String> exists) {
        String who = "who/" + move.who();
        String slug = slug(move.name());
        String card = "cards/" + slug;
        String moves = "moves/" + move.kind();
        return switch (move.kind()) {
            case "bonus" -> new String[0]; // someone else's trade, already announced
            case "card" -> new String[] {who + "-plays", exists.test(card) ? card : "moves/card"};
            case "action", "corp-action" -> exists.test(card) ? usesAction(who, card, exists)
                    : new String[] {who, exists.test(moves) ? moves : "moves/other"};
            case "project" -> "buildcolony".equals(slug) ? new String[0] // announced as a colony, with where
                    : new String[] {who, exists.test(moves + "-" + slug) ? moves + "-" + slug : moves};
            default -> new String[] {who, exists.test(moves + "-" + slug) ? moves + "-" + slug
                    : exists.test(moves) ? moves : "moves/other"};
        };
    }

    /** "Opponent uses Birds action", so it isn't taken for playing the card. */
    private static String[] usesAction(String who, String card, java.util.function.Predicate<String> exists) {
        String action = "words/action";
        return exists.test(action) ? new String[] {who + "-uses", card, action} : new String[] {who + "-uses", card};
    }

    static String slug(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** The bundle's clip if there is one, else the copy in the app; null when neither has it. */
    private static byte[] read(String clip) throws IOException {
        Path file = SpeechBundle.dir().resolve(clip + ".wav");
        if (Files.isRegularFile(file)) {
            return Files.readAllBytes(file);
        }
        try (InputStream in = Speech.class.getResourceAsStream("/speech/" + clip + ".wav")) {
            return in == null ? null : in.readAllBytes();
        }
    }

    private static boolean exists(String clip) {
        try {
            return read(clip) != null;
        } catch (IOException e) {
            return false;
        }
    }

    /** Runs between announcements, so the clips aren't swapped while one is being read. */
    static void whenQuiet(Runnable task) {
        QUEUE.submit(task);
    }

    private static void say(String... clips) {
        QUEUE.submit(() -> {
            try {
                play(pcm(List.of(clips)));
            } catch (Exception e) {
                System.err.println("Could not speak: " + e.getMessage());
            }
        });
    }

    /** The clips joined end to end. Bundle clips are stored as mu-law, half the size. */
    static byte[] pcm(List<String> clips) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String clip : clips) {
            byte[] wav = read(clip);
            if (wav == null) {
                throw new IOException("no clip " + clip);
            }
            try (AudioInputStream raw = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wav));
                 AudioInputStream audio = AudioSystem.getAudioInputStream(FORMAT, raw)) {
                audio.transferTo(out);
            }
        }
        return out.toByteArray();
    }

    private static void play(byte[] pcm) throws Exception {
        try (Clip clip = AudioSystem.getClip()) {
            CountDownLatch done = new CountDownLatch(1);
            clip.addLineListener(e -> {
                if (e.getType() == LineEvent.Type.STOP) {
                    done.countDown();
                }
            });
            clip.open(new AudioInputStream(new ByteArrayInputStream(pcm), FORMAT, pcm.length / FORMAT.getFrameSize()));
            clip.start();
            // Bounded, so a sound device that goes away can't hold up everything after it.
            done.await(clip.getMicrosecondLength() / 1000 + 1500, TimeUnit.MILLISECONDS);
        }
    }
}
