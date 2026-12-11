package dev.tmmissioncontrol;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.util.prefs.Preferences;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;

/**
 * Says "Your turn" on this PC's speakers when the turn comes round to you. The clip was made once with Amazon
 * Polly (voice Matthew) and ships with the app, so nothing needs AWS while playing.
 */
final class TurnVoice {
    private static final String CLIP = "/speech/your-turn.wav";
    private static final String KEY = "speakTurns";
    /** The turn must still be yours this much later, so a quick hand-over and back stays quiet. */
    private static final long SETTLE_MS = 300;

    private static volatile boolean on = prefs().getBoolean(KEY, true);

    /** True when the current turn has already been announced, or was already yours when the app started. */
    private boolean announced;
    private long yoursSince = -1;

    private static Preferences prefs() {
        return Preferences.userRoot().node("dev/tmmissioncontrol");
    }

    static boolean isOn() {
        return on;
    }

    static void setOn(boolean value) {
        on = value;
        prefs().putBoolean(KEY, value);
    }

    /** After replaying a log: a turn already under way isn't news. */
    void skipCurrent(boolean yours) {
        announced = yours;
        yoursSince = -1;
    }

    /** Called on every poll of the log; returns true when it's time to speak. */
    boolean update(boolean yours, long nowMs) {
        if (!yours) {
            announced = false;
            yoursSince = -1;
            return false;
        }
        if (announced) {
            return false;
        }
        if (yoursSince < 0) {
            yoursSince = nowMs;
            return false;
        }
        if (nowMs - yoursSince < SETTLE_MS) {
            return false;
        }
        announced = true;
        return true;
    }

    /** Plays the clip without waiting for it to finish. */
    static void speak() {
        Thread thread = new Thread(() -> {
            try (InputStream in = TurnVoice.class.getResourceAsStream(CLIP)) {
                if (in == null) {
                    return;
                }
                Clip clip = AudioSystem.getClip();
                clip.addLineListener(e -> {
                    if (e.getType() == LineEvent.Type.STOP) {
                        clip.close();
                    }
                });
                try (var audio = AudioSystem.getAudioInputStream(new BufferedInputStream(in))) {
                    clip.open(audio);
                }
                clip.start();
            } catch (Exception e) {
                System.err.println("Could not say \"Your turn\": " + e.getMessage());
            }
        }, "turn-voice");
        thread.setDaemon(true);
        thread.start();
    }
}
