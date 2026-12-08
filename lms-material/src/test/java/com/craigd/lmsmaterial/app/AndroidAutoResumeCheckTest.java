// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app;

import static org.junit.Assert.*;
import org.junit.Test;

public class AndroidAutoResumeCheckTest {
    private final CarResume resume = new CarResume("phone", 42, 3, 65000);
    private AndroidAutoCarState.Snapshot state() {
        AndroidAutoCarState.Snapshot result = new AndroidAutoCarState.Snapshot();
        result.ok = true; result.index = 3; result.trackId = 42; result.time = 0;
        return result;
    }

    @Test public void disconnectedDuringReadDoesNotResumeOrClear() {
        AndroidAutoResumeCheck check = new AndroidAutoResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        AndroidAutoResumeCheck.Outcome result = check.finish(resume, resume, false, 1, "phone", state());
        assertEquals(AndroidAutoResumeCheck.Action.DISCONNECTED, result.action);
    }

    @Test public void pauseDuringReadCancelsResume() {
        AndroidAutoResumeCheck check = new AndroidAutoResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        AndroidAutoResumeCheck.Outcome result = check.finish(resume, resume, true, 2, "phone", state());
        assertEquals(AndroidAutoResumeCheck.Action.CANCELLED, result.action);
    }

    @Test public void validSavedPositionResumesAndNewerPlayerStateDoesNot() {
        AndroidAutoResumeCheck check = new AndroidAutoResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        assertEquals(AndroidAutoResumeCheck.Action.RESUME, check.finish(resume, resume, true, 1, "phone", state()).action);
        assertTrue(check.begin(resume, false, 1));
        AndroidAutoCarState.Snapshot moved = state(); moved.index = 4;
        assertEquals(AndroidAutoResumeCheck.Action.MOVED, check.finish(resume, resume, true, 1, "phone", moved).action);
    }

    @Test public void manualPlayDuringPendingReadIsPreserved() {
        AndroidAutoResumeCheck check = new AndroidAutoResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        assertFalse(check.begin(resume, true, 1));
        AndroidAutoCarState.Snapshot failed = state(); failed.ok = false;
        AndroidAutoResumeCheck.Outcome result = check.finish(resume, resume, true, 1, "phone", failed);
        assertEquals(AndroidAutoResumeCheck.Action.RETRY, result.action);
        assertTrue(result.play);
    }
}
