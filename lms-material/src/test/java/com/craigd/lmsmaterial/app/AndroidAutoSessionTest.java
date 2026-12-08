// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app;

import static org.junit.Assert.*;
import org.junit.Test;

public class AndroidAutoSessionTest {
    @Test public void initialDisconnectedProviderStateDoesNotUndoBrowseBinding() {
        AndroidAutoSession session = new AndroidAutoSession();
        assertTrue(session.markConnected());
        assertEquals(AndroidAutoSession.Event.NONE, session.providerState(false));
        assertTrue(session.isConnected());
        assertTrue(session.isStateKnown());
        assertFalse(session.isStateConnected());
    }

    @Test public void providerConfirmationThenDisconnectIsReported() {
        AndroidAutoSession session = new AndroidAutoSession();
        session.markConnected();
        assertEquals(AndroidAutoSession.Event.CONFIRMED, session.providerState(true));
        assertEquals(AndroidAutoSession.Event.DISCONNECTED, session.providerState(false));
        session.disconnected();
        assertFalse(session.isConnected());
        assertEquals(AndroidAutoSession.Event.NONE, session.providerState(false));
    }

    @Test public void repeatedConnectsAreDebouncedAndDisconnectResetsIt() {
        AndroidAutoSession session = new AndroidAutoSession();
        assertTrue(session.markConnected());
        assertTrue(session.startIfDue(1000));
        assertFalse(session.markConnected());
        assertFalse(session.startIfDue(2000));
        assertTrue(session.startIfDue(31000));
        session.disconnected();
        assertEquals(0, session.lastConnectAt());
        assertTrue(session.markConnected());
        assertTrue(session.startIfDue(32000));
    }

    @Test public void providerCanStartConnectionWithoutPriorBrowserBind() {
        AndroidAutoSession session = new AndroidAutoSession();
        assertEquals(AndroidAutoSession.Event.CONNECTED, session.providerState(true));
        assertTrue(session.markConnected());
        assertTrue(session.startIfDue(1000));
    }
}
