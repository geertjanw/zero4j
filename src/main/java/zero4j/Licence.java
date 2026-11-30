package zero4j;

/**
 * Oracle's licence terms per release line, as published in the Oracle Java SE Licensing FAQ and
 * Support Roadmap (checked November 2026). Not legal advice: Zero4J flags what to look at.
 *
 * <ul>
 *   <li>Oracle JDK 8u211 (April 2019) and later, all of 11, and 12-16: OTN licence, free for
 *       personal and development use only.</li>
 *   <li>Oracle JDK 17: NFTC (free for all use) for updates through September 2024 (17.0.12);
 *       later updates are OTN.</li>
 *   <li>Oracle JDK 21: NFTC for updates through September 2026 (21.0.12); later updates are
 *       OTN.</li>
 *   <li>Oracle JDK 25: NFTC for updates through September 2028.</li>
 *   <li>Non-LTS 18-20, 22-24, 26, 27: NFTC for their whole six-month life.</li>
 *   <li>OpenJDK builds from any vendor, Oracle's own jdk.java.net builds included: GPLv2+CPE.</li>
 * </ul>
 */
public enum Licence {

    SUBSCRIPTION("PAID", "Oracle OTN licence: needs a Java SE subscription for commercial production use"),
    NO_FREE_UPDATES("STALE", "Free to keep running, but no more free updates: every security fix from here is paid"),
    FREE_NFTC("FREE", "Oracle No-Fee Terms and Conditions: free for all use, for now"),
    OPEN("OPEN", "OpenJDK build (GPLv2+CPE): free for all use"),
    CHECK("CHECK", "Commercial build with its own licence terms: check them");

    public final String label;
    public final String explanation;

    Licence(String label, String explanation) {
        this.label = label;
        this.explanation = explanation;
    }

    /** Classifies an Oracle JDK (not an OpenJDK build) by feature and update number. */
    public static Licence forOracleJdk(int feature, int update) {
        return switch (feature) {
            case 8 -> update >= 211 ? SUBSCRIPTION : NO_FREE_UPDATES;
            case 9, 10 -> NO_FREE_UPDATES;
            case 11, 12, 13, 14, 15, 16 -> SUBSCRIPTION;
            case 17 -> update >= 13 ? SUBSCRIPTION : NO_FREE_UPDATES;
            case 21 -> update >= 13 ? SUBSCRIPTION : NO_FREE_UPDATES;
            default -> FREE_NFTC; // 18-20, 22-27 and 25 LTS are NFTC
        };
    }

    /** A note on how long the free licence lasts, for the lines where that matters. */
    public static String note(int feature) {
        return switch (feature) {
            case 17 -> "free updates ended September 2024";
            case 21 -> "free updates ended September 2026";
            case 25 -> "free updates end September 2028";
            case 18, 19, 20, 22, 23, 24, 26 -> "non-LTS release, no longer updated";
            default -> "";
        };
    }
}
