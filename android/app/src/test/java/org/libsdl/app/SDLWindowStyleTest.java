package org.libsdl.app;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SDLWindowStyleTest {
    @Test
    public void mainThreadNeverQueriesTheSurfaceOrWaitsForIt() {
        for (int style : new int[] {0, 1}) {
            assertFalse(SDLActivity.shouldWaitForResize(true, style, () -> {
                throw new AssertionError("The surface may not be laid out yet");
            }));
        }
    }

    @Test
    public void workerWaitsOnlyForAnExpectedSizeChange() {
        assertTrue(SDLActivity.shouldWaitForResize(false, 1, () -> false));
        assertFalse(SDLActivity.shouldWaitForResize(false, 1, () -> true));
        assertTrue(SDLActivity.shouldWaitForResize(false, 0, () -> true));
        assertFalse(SDLActivity.shouldWaitForResize(false, 0, () -> false));
    }
}
