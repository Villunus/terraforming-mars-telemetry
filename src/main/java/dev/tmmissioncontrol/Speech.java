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
 * and come in the {@link SpeechBundle}, so nothing needs AWS while playing. "Your turn",
 * "Still your turn" and "Mars is terraformed" also ship in the app.
 */
final class Speech {
    /** The switches in the page's Announcements menu, which are also their names in the saved preferences. */
    static final String ALL = "speakAll"; // off silences everything, whatever the others say
    static final String TURNS = "speakTurns";
    static final String YOURS = "speakYours";
    static final String MOVES = "speakMoves"; // opponents'
    static final String TERRAFORMED = "speakTerraformed";
    static final List<String> SWITCH_NAMES = List.of(ALL, TURNS, YOURS, MOVES, TERRAFORMED);

    /** Who made a move, when it was you. */
    static final String YOU = "you";

    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    /** What's playing now, so that turning sound off cuts it short. */
    private static volatile Clip playing;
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
        // Everything starts on but your own moves: you know what you've just done.
        return SWITCHES.computeIfAbsent(what, key -> prefs().getBoolean(key, !YOURS.equals(key)));
    }

    /** Whether to say this kind of thing: its own switch is on, and so is sound as a whole. */
    static boolean wants(String what) {
        return isOn(ALL) && isOn(what);
    }

    static void setOn(String what, boolean on) {
        SWITCHES.put(what, on);
        prefs().putBoolean(what, on);
        Clip clip = playing;
        if (ALL.equals(what) && !on && clip != null) {
            clip.stop();
        }
    }

    static void terraformed() {
        say("terraformed");
    }

    static void stillYourTurn() {
        say("still-your-turn");
    }

    static void yourTurn() {
        say("your-turn");
    }

    /** A move someone has made: who ({@link #YOU}, "opponent", or an opponent's color), and the game log's kind and name for it. */
    record Move(String who, String kind, String name) {
    }

    /** "You play Comet", "Opponent builds a city"; with several opponents, their color says which one. */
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
        String action = "actions/" + slug;
        boolean yours = YOU.equals(move.who());
        if (yours && !exists.test(who)) {
            return new String[0]; // a bundle from before your own moves were announced
        }
        String folder = yours ? "yours/" : "moves/"; // "build a city", "builds a city"
        String moves = folder + move.kind();
        String other = folder + "other";
        return switch (move.kind()) {
            case "bonus" -> new String[0]; // someone else's trade, already announced
            case "card" -> new String[] {who + "-plays", exists.test(card) ? card : "moves/card"};
            case "action", "corp-action" -> exists.test(action)
                    ? new String[] {who + "-uses", action} // "Birds action", so it isn't taken for playing the card
                    : exists.test(card) ? new String[] {who + "-uses", card, "words/action"}
                    : new String[] {who, exists.test(moves) ? moves : other};
            case "project" -> "buildcolony".equals(slug) ? new String[0] // announced as a colony, with where
                    : new String[] {who, exists.test(moves + "-" + slug) ? moves + "-" + slug : moves};
            default -> new String[] {who, exists.test(moves + "-" + slug) ? moves + "-" + slug
                    : exists.test(moves) ? moves : other};
        };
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
            if (!isOn(ALL)) {
                return; // turned off while this was waiting its turn
            }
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
            playing = clip;
            if (!isOn(ALL)) {
                return;
            }
            clip.start();
            // Bounded, so a sound device that goes away can't hold up everything after it.
            done.await(clip.getMicrosecondLength() / 1000 + 1500, TimeUnit.MILLISECONDS);
        } finally {
            playing = null;
        }
    }
}
