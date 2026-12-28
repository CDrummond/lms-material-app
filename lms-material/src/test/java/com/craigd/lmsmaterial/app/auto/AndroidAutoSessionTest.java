// Android Auto contributors: arigit and chrober.
package com.craigd.lmsmaterial.app.auto;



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
        assertFalse(session.isWithinConnectPlayWindow(32000));
        assertTrue(session.markConnected());
        assertTrue(session.startIfDue(32000));
    }

    @Test public void providerCanStartConnectionWithoutPriorBrowserBind() {
        AndroidAutoSession session = new AndroidAutoSession();
        assertEquals(AndroidAutoSession.Event.CONNECTED, session.providerState(true));
        assertTrue(session.markConnected());
        assertTrue(session.startIfDue(1000));
    }

    @Test public void mediaKeyIsConsumedOnlyOnceWithinDispatchWindow() {
        AndroidAutoSession session = new AndroidAutoSession();
        session.recordMediaKey(126, 10000);
        assertTrue(session.consumeMediaKey(11000, 126));
        assertFalse(session.consumeMediaKey(11001, 126));
    }

    @Test public void mismatchedKeyIsNotConsumedAndOldKeyExpires() {
        AndroidAutoSession session = new AndroidAutoSession();
        session.recordMediaKey(126, 10000);
        assertFalse(session.consumeMediaKey(10500, 127));
        assertTrue(session.consumeMediaKey(10500, 126));
        session.recordMediaKey(126, 20000);
        assertFalse(session.consumeMediaKey(21001, 126));
    }

    @Test public void connectPlayWindowExpiresAndResetsOnDisconnect() {
        AndroidAutoSession session = new AndroidAutoSession();
        assertFalse(session.isWithinConnectPlayWindow(1000));
        session.markConnected(); session.startIfDue(1000);
        assertTrue(session.isWithinConnectPlayWindow(16000));
        assertFalse(session.isWithinConnectPlayWindow(16001));
        session.disconnected();
        assertFalse(session.isWithinConnectPlayWindow(2000));
    }
}
