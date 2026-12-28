// Android Auto contributors: arigit and chrober.

package com.craigd.lmsmaterial.app.auto;



import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.ContentResolver;
import android.database.MatrixCursor;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class AndroidAutoConnectionTest {
    @Test
    public void readsProjectionAndClosesCursor() {
        ContentResolver resolver = mock(ContentResolver.class);
        MatrixCursor cursor = new MatrixCursor(new String[]{"CarConnectionState"});
        cursor.addRow(new Object[]{2});
        when(resolver.query(any(Uri.class), any(String[].class), isNull(), isNull(), isNull())).thenReturn(cursor);

        assertEquals(2, AndroidAutoConnection.readState(resolver));
        assertEquals(true, cursor.isClosed());
    }

    @Test
    public void unavailableProviderDoesNotReportDisconnect() {
        ContentResolver resolver = mock(ContentResolver.class);
        when(resolver.query(any(Uri.class), any(String[].class), isNull(), isNull(), isNull()))
                .thenThrow(new SecurityException("unavailable"));

        assertEquals(-1, AndroidAutoConnection.readState(resolver));
    }
}
