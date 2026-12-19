// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



/**
 * The seek to a saved position waits while LMS shows the end of the track: right after a (re)start LMS can report
 * it until the player's first status. For a car resume it doesn't wait for ever: a play lost on a dead connection
 * (sent right after the phone changed networks) can leave LMS at the end of the track, "playing" in silence, and
 * only the seek makes it stream again. Other saved positions (Power off, a paused player stopped by LMS as it
 * reconnected) keep waiting for the next status. Guarded by the caller.
 */
public final class AndroidAutoResumeSeek {
    public static final long AT_END_MS = 3000;
    static final long TOLERANCE_MS = 3000;

    private long atEndSince;

    public void reset() {
        atEndSince = 0;
    }

    /**
     * LMS shows the end of the track before the seek: how long (ms) to wait still before seeking anyway, 0 to seek
     * now, or -1 to wait for the next status (not a car resume).
     */
    public long atEnd(boolean carResume, long now) {
        if (!carResume) {
            return -1;
        }
        if (0==atEndSince) {
            atEndSince = now;
        }
        return Math.max(0, AT_END_MS - (now - atEndSince));
    }

    /**
     * Whether to send the seek (ms): LMS is short of the saved position, or, for a car resume only (once atEnd allowed
     * it), LMS still shows the end of the track. Other saved positions near the end aren't sought to there.
     */
    public static boolean needed(boolean carResume, long time, long saved, long duration) {
        return time < saved - TOLERANCE_MS ||
                (carResume && duration > 0 && time >= duration - StuckTrack.AT_END_MS);
    }

    public long atEndFor(long now) {
        return 0==atEndSince ? 0 : now - atEndSince;
    }
}
