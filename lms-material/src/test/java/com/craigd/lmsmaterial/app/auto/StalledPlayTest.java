// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StalledPlayTest {
    private static final long DURATION = 170000;
    private static final long STALLED = StalledPlay.STALLED_MS;

    @Test
    public void aPositionThatDoesntMoveIsSeekedOnce() {
        // "play" at 2:14 while silent: the stream command was lost when the phone left WiFi
        StalledPlay stalled = new StalledPlay();
        assertFalse(stalled.check("phone", 6, 18, true, 134000, DURATION, 0));
        assertEquals(STALLED, stalled.msUntilCheck(0));
        assertFalse(stalled.check("phone", 6, 18, true, 134000, DURATION, STALLED - 1));
        assertTrue(stalled.check("phone", 6, 18, true, 134000, DURATION, STALLED));
        // once per stall: the seek lands on the same position
        assertFalse(stalled.check("phone", 6, 18, true, 134000, DURATION, 3 * STALLED));
        assertEquals(-1, stalled.msUntilCheck(3 * STALLED));
    }

    @Test
    public void aMovingPositionIsntAStall() {
        StalledPlay stalled = new StalledPlay();
        long t = 0;
        for (long pos = 10000; pos < 150000; pos += 20000, t += 20000) {
            assertFalse(stalled.check("phone", 6, 18, true, pos, DURATION, t));
        }
        // a small jitter of the same position still counts as not moving
        stalled.check("phone", 6, 18, true, 150000, DURATION, t);
        assertTrue(stalled.check("phone", 6, 18, true, 150400, DURATION, t + STALLED));
    }

    @Test
    public void pausedTheEndOfTheTrackAndStreamsAreLeftAlone() {
        StalledPlay stalled = new StalledPlay();
        stalled.check("phone", 6, 18, false, 134000, DURATION, 0);
        assertFalse(stalled.check("phone", 6, 18, false, 134000, DURATION, 2 * STALLED));
        // the end of the track is StuckTrack's
        stalled.check("phone", 6, 18, true, DURATION, DURATION, 0);
        assertFalse(stalled.check("phone", 6, 18, true, DURATION, DURATION, 2 * STALLED));
        // radio: no library track, no duration
        stalled.check("phone", -1, 0, true, 5000, 0, 0);
        assertFalse(stalled.check("phone", -1, 0, true, 5000, 0, 2 * STALLED));
    }

    @Test
    public void aNewTrackOrAMoveStartsAgain() {
        StalledPlay stalled = new StalledPlay();
        stalled.check("phone", 6, 18, true, 134000, DURATION, 0);
        assertTrue(stalled.check("phone", 6, 18, true, 134000, DURATION, STALLED));
        // the seek helped: the position moves, and a later stall is handled again
        assertFalse(stalled.check("phone", 6, 18, true, 140000, DURATION, STALLED + 6000));
        long t = STALLED + 6000;
        assertFalse(stalled.check("phone", 6, 18, true, 140000, DURATION, t + STALLED - 1));
        assertTrue(stalled.check("phone", 6, 18, true, 140000, DURATION, t + STALLED));
        // another track, or the same one at another queue index
        stalled.check("phone", 7, 19, true, 0, DURATION, t + 2 * STALLED);
        assertFalse(stalled.check("phone", 7, 20, true, 0, DURATION, t + 3 * STALLED));
        assertTrue(stalled.check("phone", 7, 20, true, 0, DURATION, t + 4 * STALLED));
    }
}
