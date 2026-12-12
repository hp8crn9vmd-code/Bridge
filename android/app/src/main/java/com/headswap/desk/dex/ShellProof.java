package com.headswap.desk.dex;

/**
 * Proves that an ADB shell reaches this installation by reading one of its private records, without run-as.
 *
 * <p>run-as only works for a debuggable package. {@link ShellProofProvider} serves the same fixed records, read-only,
 * to the shell UID alone (its manifest entry also requires DUMP, which only the shell and the system hold). A shell
 * that can read them is therefore a shell on this device, in this user, talking to this package: the same guarantee
 * run-as gave. The command still falls back to run-as, so a debuggable build keeps working on firmware whose
 * {@code content} tool misbehaves.
 */
public final class ShellProof {
    public static final String AUTHORITY = ManualAccessPolicy.PACKAGE + ".shellproof";
    static final int SHELL_UID = 2000;
    static final int MAX_BYTES = 64 * 1024;

    /** Fixed records; paths are relative to the app's data directory, as run-as sees them. */
    public enum Item {
        /** The package's own UID, replacing {@code run-as <pkg> id -u}. */
        UID("uid", null),
        ACTIVATION_REQUEST("activation-request", PhoneActivationPolicy.REQUEST),
        DISPLAY_HELPER("display-helper", DisplayHelperRendezvous.RUN_AS_PATH),
        RECOVERY_PROOF("recovery-proof", "no_backup/independent-recovery-proof"),
        COMPUTER_STATUS("computer-status", "files/computer-access-status.json"),
        /** HUD preference file; SharedPreferences restores the .bak first if its last write was interrupted. */
        HUD_PREFS("hud-prefs", "shared_prefs/aa.xml");

        public final String segment;
        public final String path;

        Item(String segment, String path) {
            this.segment = segment;
            this.path = path;
        }

        public static Item fromSegment(String segment) {
            for (Item item : values()) if (item.segment.equals(segment)) return item;
            return null;
        }
    }

    private ShellProof() { }

    /** Path segment of the activation result written by {@link PhoneActivationLauncher}: {@code activation-status/<token>}. */
    public static final String STATUS_SEGMENT = "activation-status";

    /** The one writable record: the result of the activation request with this token. */
    public static String statusUri(String token) {
        PhoneActivationPolicy.statusPath(token); // validates the token
        return "content://" + AUTHORITY + "/" + STATUS_SEGMENT + "/" + token;
    }

    public static String uri(Item item) {
        return "content://" + AUTHORITY + "/" + item.segment;
    }

    /** Only the ADB shell may read. It always runs as UID 2000, whichever user it addresses with --user. */
    public static boolean callerAllowed(int callingUid) {
        return callingUid == SHELL_UID;
    }

    /**
     * Shell command printing the record. Uses the provider first; when it is missing or prints nothing, run-as.
     * Values are fixed (enum, numeric user), so nothing here comes from user input.
     */
    public static String command(Item item, int userId) {
        if (userId < 0) throw new IllegalArgumentException("Invalid user");
        String content = "content read --user " + userId + " --uri " + uri(item);
        String runAs = "run-as " + ManualAccessPolicy.PACKAGE + " --user " + userId + " " + runAsTail(item);
        return "out=$(" + content + " 2>/dev/null) && [ -n \"$out\" ] && { printf '%s' \"$out\"; exit 0; }; " + runAs;
    }

    private static String runAsTail(Item item) {
        switch (item) {
            case UID: return "id -u";
            case HUD_PREFS: return "sh -c " + quote(
                "if [ ! -e shared_prefs ]; then printf '<map/>'; exit; fi; " +
                "[ -d shared_prefs ] && [ -x shared_prefs ] || exit 1; " +
                "f=" + item.path + "; if [ -e \"$f.bak\" ]; then f=$f.bak; fi; " +
                "if [ -f \"$f\" ]; then exec cat \"$f\"; fi; [ ! -e \"$f\" ] && printf '<map/>'");
            default: return "cat " + item.path;
        }
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
