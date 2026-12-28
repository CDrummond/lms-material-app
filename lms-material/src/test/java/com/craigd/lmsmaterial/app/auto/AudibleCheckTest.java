// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AudibleCheckTest {
    private static final long TRACK = 3503752;
    private static final long NEXT = 3493371;
    private static final long DURATION = 537000;

    @Test
    public void staysBufferingWhileLmsParksTheTrackAtItsEnd() {
        // play sent at 51.5 s, LMS shows "play" 8:57/8:57 until the seek at 75.8 s,
        // heard from 76.5 s; LMS's statuses then: 8:45, 8:57 (a blip), 8:47, 8:48
        AudibleCheck check = new AudibleCheck();
        check.start("phone", true, 51540);
        assertNull(check.status("phone", "stop", TRACK, 0, DURATION, 51541));
        assertNull(check.status("phone", "play", TRACK, DURATION, DURATION, 51698));
        assertNull(check.status("phone", "play", TRACK, DURATION, DURATION, 55731));
        assertTrue(check.active("phone", 60000));
        assertNull(check.status("phone", "play", TRACK, 247000, DURATION, 75785)); // before the seek
        assertNull(check.status("phone", "play", TRACK, 525000, DURATION, 76346)); // jumped: not playback
        assertNull(check.status("phone", "play", TRACK, DURATION, DURATION, 77070));
        assertNull(check.status("phone", "play", TRACK, 527000, DURATION, 78632));
        assertEquals("the position moved", check.status("phone", "play", TRACK, 528000, DURATION, 79366));
        assertFalse(check.active("phone", 79366));
    }

    @Test
    public void endsWithinASecondOrTwoWhenItPlaysAtOnce() {
        // play at 47.1 s, heard at 47.15 s
        AudibleCheck check = new AudibleCheck();
        check.start("phone", true, 47087);
        assertNull(check.status("phone", "play", TRACK, 200000, DURATION, 47300));
        assertNull(check.status("phone", "play", TRACK, 200300, DURATION, 47700)); // not enough yet
        assertEquals("the position moved", check.status("phone", "play", TRACK, 201200, DURATION, 48400));
    }

    @Test
    public void aTrackChangeIsMeasuredFromTheNewTrack() {
        AudibleCheck check = new AudibleCheck();
        check.start("phone", true, 0);
        assertNull(check.status("phone", "play", TRACK, 530000, DURATION, 1000));
        assertNull(check.status("phone", "play", NEXT, 1000, 17000, 2000));
        assertEquals("the position moved", check.status("phone", "play", NEXT, 2000, 17000, 3000));
    }

    @Test
    public void waitingForTheReconnectAPauseOrStopIsExpected() {
        AudibleCheck check = new AudibleCheck();
        check.start("phone", false, 0);
        assertNull(check.status("phone", "pause", TRACK, 100000, DURATION, 1000));
        assertNull(check.status("phone", "stop", TRACK, 0, DURATION, 2000));
        assertTrue(check.active("phone", 2000));
        check.start("phone", true, 5000); // the play is sent
        // the answer to a read sent before the play, 270 ms after it
        assertNull(check.status("phone", "pause", TRACK, 100000, DURATION, 5270));
        assertTrue(check.active("phone", 5270));
        assertEquals("paused", check.status("phone", "pause", TRACK, 100000, DURATION, 5000 + AudibleCheck.PAUSE_AFTER_PLAY_MS));
        assertFalse(check.active("phone", 7000));
    }

    @Test
    public void givesUpAfterMaxAndOnlyForItsPlayer() {
        AudibleCheck check = new AudibleCheck();
        check.start("phone", true, 0);
        assertFalse(check.active("other", 1000));
        assertNull(check.status("other", "play", TRACK, 1000, DURATION, 1000));
        assertTrue(check.active("phone", AudibleCheck.MAX_MS - 1));
        assertFalse(check.active("phone", AudibleCheck.MAX_MS));
        check.start("phone", true, 100000);
        check.stop();
        assertFalse(check.active("phone", 100001));
    }
}
