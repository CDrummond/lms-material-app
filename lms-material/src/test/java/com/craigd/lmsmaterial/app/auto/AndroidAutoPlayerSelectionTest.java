// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class AndroidAutoPlayerSelectionTest {
    private final PlayerAvailability.Player local = new PlayerAvailability.Player("phone", "Phone", true);
    private final PlayerAvailability.Player remote = new PlayerAvailability.Player("kitchen", "Kitchen", true);

    @Test public void keepsAnActiveRemotePlayerUnlessLocalIsDefault() {
        AndroidAutoPlayerSelection.Result selected = AndroidAutoPlayerSelection.choose(Arrays.asList(local, remote), remote, local, "Kitchen", true, true);
        assertSame(remote, selected.player);
        assertFalse(selected.switchOn);
        selected = AndroidAutoPlayerSelection.choose(Arrays.asList(local, remote), remote, local, "Phone", true, true);
        assertSame(local, selected.player);
        assertTrue(selected.switchOn);
    }

    @Test public void waitsForStartedPhonePlayerUnlessActivePlayerIsDefault() {
        AndroidAutoPlayerSelection.Result selected = AndroidAutoPlayerSelection.choose(Collections.singletonList(remote), remote, null, "Phone", true, true);
        assertTrue(selected.wait);
        selected = AndroidAutoPlayerSelection.choose(Collections.singletonList(remote), remote, null, "Kitchen", true, true);
        assertSame(remote, selected.player);
        assertFalse(selected.wait);
    }

    @Test public void fallsBackToConnectedDefaultAndDoesNotStartIt() {
        AndroidAutoPlayerSelection.Result selected = AndroidAutoPlayerSelection.choose(Collections.singletonList(remote), null, null, "Kitchen", false, false);
        assertSame(remote, selected.player);
        assertFalse(selected.switchOn);
    }

    @Test public void missingPlayersEventuallyReturnsNoSelection() {
        AndroidAutoPlayerSelection.Result selected = AndroidAutoPlayerSelection.choose(null, null, null, null, true, false);
        assertNull(selected.player);
        assertFalse(selected.wait);
    }
}
