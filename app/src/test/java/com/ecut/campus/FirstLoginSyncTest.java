package com.ecut.campus;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 首次登录后一次性自动后台同步的触发条件回归测试。 */
public class FirstLoginSyncTest {

    @Test
    public void runsOnlyWhenFirstLoginAndAllFourStoresEmpty() {
        assertTrue(FirstLoginSync.shouldRun(false, true, false, false, false, false, false));
    }

    @Test
    public void doesNotRunAfterInitialSyncAlreadyCompleted() {
        assertFalse(FirstLoginSync.shouldRun(true, true, false, false, false, false, false));
    }

    @Test
    public void doesNotRunWithoutActivePortalSession() {
        assertFalse(FirstLoginSync.shouldRun(false, false, false, false, false, false, false));
        assertFalse(FirstLoginSync.shouldRun(false, true, true, false, false, false, false));
    }

    @Test
    public void doesNotRunWhenAnyCoreLocalDatasetExists() {
        assertFalse(FirstLoginSync.shouldRun(false, true, false, true, false, false, false));
        assertFalse(FirstLoginSync.shouldRun(false, true, false, false, true, false, false));
        assertFalse(FirstLoginSync.shouldRun(false, true, false, false, false, true, false));
        assertFalse(FirstLoginSync.shouldRun(false, true, false, false, false, false, true));
    }
}
