package dev.tmmissioncontrol;

/** Decides when to say "Your turn": once, when the turn comes round to you. */
final class TurnVoice {
    /** The turn must still be yours this much later, so a quick hand-over and back stays quiet. */
    private static final long SETTLE_MS = 300;

    /** True when the current turn has already been announced, or was already yours when the app started. */
    private boolean announced;
    private long yoursSince = -1;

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
}
