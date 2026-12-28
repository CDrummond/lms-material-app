// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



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
        AndroidAutoResumeController.ResumeCheck check = new AndroidAutoResumeController.ResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        AndroidAutoResumeController.ResumeCheck.Outcome result = check.finish(resume, resume, false, 1, "phone", state());
        assertEquals(AndroidAutoResumeController.ResumeCheck.Action.DISCONNECTED, result.action);
    }

    @Test public void pauseDuringReadCancelsResume() {
        AndroidAutoResumeController.ResumeCheck check = new AndroidAutoResumeController.ResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        AndroidAutoResumeController.ResumeCheck.Outcome result = check.finish(resume, resume, true, 2, "phone", state());
        assertEquals(AndroidAutoResumeController.ResumeCheck.Action.CANCELLED, result.action);
    }

    @Test public void validSavedPositionResumesAndNewerPlayerStateDoesNot() {
        AndroidAutoResumeController.ResumeCheck check = new AndroidAutoResumeController.ResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        assertEquals(AndroidAutoResumeController.ResumeCheck.Action.RESUME, check.finish(resume, resume, true, 1, "phone", state()).action);
        assertTrue(check.begin(resume, false, 1));
        AndroidAutoCarState.Snapshot moved = state(); moved.index = 4;
        assertEquals(AndroidAutoResumeController.ResumeCheck.Action.MOVED, check.finish(resume, resume, true, 1, "phone", moved).action);
    }

    @Test public void manualPlayDuringPendingReadIsPreserved() {
        AndroidAutoResumeController.ResumeCheck check = new AndroidAutoResumeController.ResumeCheck();
        assertTrue(check.begin(resume, false, 1));
        assertFalse(check.begin(resume, true, 1));
        AndroidAutoCarState.Snapshot failed = state(); failed.ok = false;
        AndroidAutoResumeController.ResumeCheck.Outcome result = check.finish(resume, resume, true, 1, "phone", failed);
        assertEquals(AndroidAutoResumeController.ResumeCheck.Action.RETRY, result.action);
        assertTrue(result.play);
    }
}
