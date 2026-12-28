// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayRequestsTest {
    @Test
    public void aPlayIsWantedUntilPausedReplacedOrAnotherPlayerIsActive() {
        PlayRequests requests = new PlayRequests();
        PlayRequests.Request play = requests.next("phone");
        assertTrue(requests.isWanted(play, "phone"));
        assertFalse(requests.isWanted(play, "kitchen"));
        assertFalse(requests.isWanted(play, null));

        PlayRequests.Request newer = requests.next("phone");
        assertFalse(requests.isWanted(play, "phone"));
        assertTrue(requests.isWanted(newer, "phone"));

        requests.cancel();
        assertFalse(requests.isWanted(newer, "phone"));
        assertFalse(requests.isWanted(null, "phone"));
    }

    @Test
    public void aPauseBeforeAQueuedPlayStartsStillDropsIt() {
        // The number is taken when the play arrives, not when the busy browse executor gets to it.
        PlayRequests requests = new PlayRequests();
        PlayRequests.Request play = requests.next("phone");
        requests.cancel(); // Pause, while the play waits in the executor's queue
        assertFalse(requests.isWanted(play, "phone"));
    }

    @Test
    public void theCancelCountChangesOnPauseOnly() {
        // The car resume check uses it: a Pause during the check drops the resume, a new play doesn't.
        PlayRequests requests = new PlayRequests();
        int before = requests.cancelCount();
        requests.next("phone");
        assertTrue(before == requests.cancelCount());
        requests.cancel();
        assertFalse(before == requests.cancelCount());
    }
}
