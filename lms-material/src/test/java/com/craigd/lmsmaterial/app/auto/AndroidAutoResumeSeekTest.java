// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AndroidAutoResumeSeekTest {
    @Test
    public void otherSavedPositionsKeepWaitingForTheNextStatus() {
        AndroidAutoResumeSeek seek = new AndroidAutoResumeSeek();
        // Power off or a paused player stopped as it reconnected: no fallback
        assertEquals(-1, seek.atEnd(false, 1000));
        assertEquals(-1, seek.atEnd(false, 60000));
    }

    @Test
    public void aCarResumeSeeksAnywayAfterThreeSecondsAtTheEnd() {
        AndroidAutoResumeSeek seek = new AndroidAutoResumeSeek();
        assertEquals(AndroidAutoResumeSeek.AT_END_MS, seek.atEnd(true, 10000));
        assertEquals(AndroidAutoResumeSeek.AT_END_MS - 1000, seek.atEnd(true, 11000));
        assertEquals(0, seek.atEnd(true, 13000));
        assertEquals(3000, seek.atEndFor(13000));
        seek.reset(); // the seek was sent, or a new position saved
        assertEquals(AndroidAutoResumeSeek.AT_END_MS, seek.atEnd(true, 20000));
    }

    @Test
    public void onlyACarResumeSeeksAtTheEndOfTheTrack() {
        // A 100 s track, saved at 99.9 s, LMS at 100 s: no seek for Power off or a reconnect stop, as before
        assertFalse(AndroidAutoResumeSeek.needed(false, 100000, 99900, 100000));
        assertTrue(AndroidAutoResumeSeek.needed(true, 100000, 99900, 100000));
        // Short of the saved position: always
        assertTrue(AndroidAutoResumeSeek.needed(false, 1000, 65000, 100000));
        assertTrue(AndroidAutoResumeSeek.needed(true, 1000, 65000, 100000));
        // At it (within the tolerance), not at the end: never
        assertFalse(AndroidAutoResumeSeek.needed(false, 64000, 65000, 100000));
        assertFalse(AndroidAutoResumeSeek.needed(true, 64000, 65000, 100000));
    }
}
