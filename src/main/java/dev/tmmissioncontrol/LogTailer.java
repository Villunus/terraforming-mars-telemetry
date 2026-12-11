package dev.tmmissioncontrol;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class LogTailer implements Runnable {
    private final Path logFile;
    private final LogParser parser;
    private final TurnVoice voice = new TurnVoice();
    /** How many of the game's announcements have been looked at. */
    private int heard;
    /** Mars was already terraformed the last time we looked. */
    private boolean terraformed;
    private volatile boolean running = true;

    public LogTailer(Path logFile, LogParser parser) {
        this.logFile = logFile;
        this.parser = parser;
    }

    public void stop() {
        running = false;
    }

    /** After a replay: what's already happened isn't news. */
    private void skipSpeech() {
        voice.skipCurrent(parser.state().yourTurn());
        heard = parser.state().announcementCount();
        terraformed = parser.state().terraformed();
    }

    private void speak() {
        GameState state = parser.state();
        int count = state.announcementCount();
        if (count < heard) {
            heard = 0; // a new game began
        }
        if (count > heard) {
            if (Speech.isOn(Speech.MOVES)) {
                state.opponentMoves(heard).forEach(Speech::move);
            }
            heard = count;
        }
        // After the move that did it, before whose turn is next. Either switch being on is enough.
        boolean now = state.terraformed();
        if (now && !terraformed && (Speech.isOn(Speech.MOVES) || Speech.isOn(Speech.TURNS))) {
            Speech.terraformed();
        }
        terraformed = now;
        if (voice.update(state.yourTurn(), System.currentTimeMillis()) && Speech.isOn(Speech.TURNS)) {
            Speech.yourTurn();
        }
    }

    @Override
    public void run() {
        long position = 0;
        try {
            if (Files.exists(logFile)) {
                parser.replay(logFile);
                position = Files.size(logFile);
            }
        } catch (Exception e) {
            System.err.println("Initial parse failed: " + e.getMessage());
        }
        skipSpeech();
        while (running) {
            try {
                if (!Files.exists(logFile)) {
                    Thread.sleep(500);
                    continue;
                }
                long size = Files.size(logFile);
                if (size < position) {
                    parser.replay(logFile);
                    position = Files.size(logFile);
                    skipSpeech();
                }
                if (size > position) {
                    try (var in = Files.newInputStream(logFile);
                         var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        in.skipNBytes(position);
                        String line;
                        while ((line = reader.readLine()) != null) {
                            parser.consume(line);
                        }
                    }
                    position = Files.size(logFile);
                }
                speak();
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                System.err.println("Tail error: " + e.getMessage());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
