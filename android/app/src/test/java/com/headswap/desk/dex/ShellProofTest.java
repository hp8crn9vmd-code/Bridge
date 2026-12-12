package com.headswap.desk.dex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class ShellProofTest {
    @Test
    public void onlyTheAdbShellMayRead() {
        assertTrue(ShellProof.callerAllowed(2000));
        assertFalse(ShellProof.callerAllowed(0));
        assertFalse(ShellProof.callerAllowed(1000));
        assertFalse(ShellProof.callerAllowed(10123));
        assertFalse(ShellProof.callerAllowed(1002000));
    }

    @Test
    public void recordsKeepTheirRunAsPaths() {
        assertEquals(PhoneActivationPolicy.REQUEST, ShellProof.Item.ACTIVATION_REQUEST.path);
        assertEquals(DisplayHelperRendezvous.RUN_AS_PATH, ShellProof.Item.DISPLAY_HELPER.path);
        assertEquals("no_backup/independent-recovery-proof", ShellProof.Item.RECOVERY_PROOF.path);
        assertEquals("files/computer-access-status.json", ShellProof.Item.COMPUTER_STATUS.path);
        for (ShellProof.Item item : ShellProof.Item.values()) assertEquals(item, ShellProof.Item.fromSegment(item.segment));
        assertNull(ShellProof.Item.fromSegment("../files"));
        assertNull(ShellProof.Item.fromSegment(""));
    }

    @Test
    public void commandTriesTheProviderThenRunAs() {
        String command = ShellProof.command(ShellProof.Item.ACTIVATION_REQUEST, 10);
        assertTrue(command, command.startsWith(
            "out=$(content read --user 10 --uri content://com.headswap.desk.shellproof/activation-request 2>/dev/null)"));
        assertTrue(command, command.endsWith("; run-as com.headswap.desk --user 10 cat files/phone-activation-request.json"));
        assertTrue(ShellProof.command(ShellProof.Item.UID, 0).endsWith("run-as com.headswap.desk --user 0 id -u"));
        assertThrows(IllegalArgumentException.class, () -> ShellProof.command(ShellProof.Item.UID, -1));
    }

    @Test
    public void hudPreferenceFallbackKeepsTheBackupRule() {
        String command = ShellProof.command(ShellProof.Item.HUD_PREFS, 0);
        assertTrue(command, command.contains("run-as com.headswap.desk --user 0 sh -c '"));
        assertTrue(command, command.contains("f=shared_prefs/aa.xml; if [ -e \"$f.bak\" ]; then f=$f.bak; fi;"));
    }

    @Test
    public void statusUriAcceptsOnlyActivationTokens() {
        String token = "0123456789abcdef0123456789abcdef";
        assertEquals("content://com.headswap.desk.shellproof/activation-status/" + token, ShellProof.statusUri(token));
        assertThrows(IllegalArgumentException.class, () -> ShellProof.statusUri("../../shared_prefs"));
        assertThrows(IllegalArgumentException.class, () -> ShellProof.statusUri(null));
    }
}
