import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Boundary and error-case tests for milestones 3-8. No JUnit on purpose: a plain main()
 * means anyone can run these with just a JDK, same as the app itself.
 *
 * Run from the repo root (both files have to be compiled together, which is also why an
 * editor may show HomeClock.* as unresolved when this file is opened on its own):
 *   javac -d out src/HomeClock.java tests/HomeClockTest.java
 *   java -cp out HomeClockTest
 *
 * Dates use 2026-11-16, a Monday. In November Indy is UTC-5 and India is UTC+5:30 (10.5h apart).
 */
public class HomeClockTest {

    static int total = 0;
    static int failed = 0;

    // Schedule for testing
    static final List<HomeClock.Window> W = HomeClock.parseWindows(List.of(
            "me  class 10:00 14:30 Monday",
            "me  sleep 22:30 06:30 Monday",     // crosses midnight
            "mom sleep 21:00 24:00 all",        // 24:00 = end of day
            "mom sleep 00:00 05:30 weekday",
            "mom work  10:30 13:30 all"));

    // Busy all day, everyday, not any free windows
    static final List<HomeClock.Window> NEVER = HomeClock.parseWindows(List.of("me sleep 00:00 24:00 all"));

    // Me free except for a 1-minute gap at 23:59
    static final List<HomeClock.Window> GAP = HomeClock.parseWindows(List.of(
            "me sleep 20:00 23:59 all",
            "me sleep 00:00 08:00 all"));

    static ZonedDateTime indy(String iso) {
        return LocalDateTime.parse(iso).atZone(HomeClock.INDY);
    }

    // Prints PASS/FAIL and keeps count
    static void expectEq(String name, Object expected, Object actual) {
        total++;

        if (Objects.equals(expected, actual)) {
            System.out.println("PASS  " + name);
        } else {
            failed++;
            System.out.println("FAIL  " + name + "  expected=" + expected + " actual=" + actual);
        }
    }

    // Label of who blocks the free window at given time 't'
    static String busy(List<HomeClock.Window> w, String who, ZonedDateTime t) {
        HomeClock.Window b = HomeClock.busyWindow(w, who, t);
        return b == null ? null : b.label();
    }

    // Runs r and returns the exception it threw (null if none)
    static Exception thrown(Runnable r) {
        try {
            r.run();
            return null;
        } catch (Exception e) {
            return e;
        }
    }

    // Parses one schedule line and returns the error message (null if it's parsed)
    static String parseError(String... lines) {
        Exception e = thrown(() -> HomeClock.parseWindows(List.of(lines)));
        return e == null ? null : e.getMessage();
    }

    public static void main(String[] args) {

        // Milestone 3: parsing (boundaries) 
        expectEq("00:00 parses", LocalTime.MIDNIGHT, HomeClock.parseTime("00:00"));
        expectEq("23:59 parses", LocalTime.of(23, 59), HomeClock.parseTime("23:59"));
        expectEq("24:00 is stored as midnight", LocalTime.MIDNIGHT, HomeClock.parseTime("24:00"));
        expectEq("weekday is Mon-Fri", 5, HomeClock.parseDays("weekday").size());
        expectEq("weekend is Sat+Sun", EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), HomeClock.parseDays("weekend"));
        expectEq("all is 7 days", 7, HomeClock.parseDays("all").size());
        expectEq("day names ignore case", DayOfWeek.MONDAY, HomeClock.parseDay("MON"));
        expectEq("comments and blank lines skipped", 1, HomeClock.parseWindows(List.of("# comment", "", "me class 10:00 14:30 Monday")).size());

        // Milestone 3: parsing (exceptions)
        expectEq("25:00 rejected", true, thrown(() -> HomeClock.parseTime("25:00")) instanceof DateTimeParseException);
        expectEq("24:30 rejected", true, thrown(() -> HomeClock.parseTime("24:30")) instanceof DateTimeParseException);
        expectEq("9:30 rejected (needs 09:30)", true, thrown(() -> HomeClock.parseTime("9:30")) instanceof DateTimeParseException);
        expectEq("too few fields", "line 1: expected 5 fields (who label start end day), got 4", parseError("me sleep 00:00 08:00"));
        expectEq("unknown day", "line 1: unknown day funday", parseError("me sleep 00:00 08:00 funday"));
        expectEq("bad time", "line 1: bad time (use HH:mm, 24h)", parseError("me sleep 25:00 08:00 all"));
        expectEq("unknown person", "line 1: who must be 'me' or 'mom', got 'dad'", parseError("dad sleep 00:00 08:00 all"));
        expectEq("error line number skips comments", "line 3: unknown day funday", parseError("# header", "me class 10:00 14:30 Monday", "me sleep 00:00 08:00 funday"));

        // Milestone 4: is someone busy? (boundaries)
        expectEq("1 min before class: free", null, busy(W, "me", indy("2026-11-16T09:59")));
        expectEq("class start is busy (inclusive)", "class", busy(W, "me", indy("2026-11-16T10:00")));
        expectEq("last minute of class: busy", "class", busy(W, "me", indy("2026-11-16T14:29")));
        expectEq("class end is free (exclusive)", null, busy(W, "me", indy("2026-11-16T14:30")));
        expectEq("midnight-crossing: 23:59 asleep", "sleep", busy(W, "me", indy("2026-11-16T23:59")));
        expectEq("midnight-crossing: next day 00:00 asleep", "sleep", busy(W, "me", indy("2026-11-17T00:00")));
        expectEq("midnight-crossing: 06:30 awake", null, busy(W, "me", indy("2026-11-17T06:30")));
        expectEq("only Monday's sleep: Tuesday 22:30 free", null, busy(W, "me", indy("2026-11-17T22:30")));
        expectEq("24:00 end: mom asleep at 23:59 IST", "sleep", busy(W, "mom", LocalDateTime.parse("2026-11-16T23:59").atZone(HomeClock.IST)));
        expectEq("24:00 end: mom asleep at 00:00 IST next day", "sleep", busy(W, "mom", LocalDateTime.parse("2026-11-17T00:00").atZone(HomeClock.IST)));

        // Milestone 5: verdict 
        HomeClock.Verdict yes = HomeClock.verdict(W, Clock.fixed(indy("2026-11-16T19:00").toInstant(), ZoneOffset.UTC));
        expectEq("both free: YES", true, yes.good());

        HomeClock.Verdict both = HomeClock.verdict(W, Clock.fixed(indy("2026-11-16T10:30").toInstant(), ZoneOffset.UTC));
        expectEq("both busy: NO", false, both.good());
        expectEq("both busy: both reasons listed", "You're in class; Mom is asleep", both.reason());
        
        HomeClock.Verdict early = HomeClock.verdict(W, Clock.fixed(indy("2026-11-16T18:59").toInstant(), ZoneOffset.UTC));
        expectEq("1 min before Mom wakes: NO", false, early.good());

        // Milestone 6: next window (boundaries) 
        Instant from = indy("2026-11-16T10:00").toInstant();
        expectEq("next window starts Mon 19:00 Indy", Optional.of(indy("2026-11-16T19:00").toInstant()), HomeClock.nextGoodStart(W, from));
        expectEq("1-minute gap is skipped", Optional.of(indy("2026-11-17T08:00").toInstant()), HomeClock.nextGoodStart(GAP, indy("2026-11-16T21:00").toInstant()));
        expectEq("no window in 7 days: empty", Optional.empty(), HomeClock.nextGoodStart(NEVER, from));
        expectEq("format 0 minutes", "0m", HomeClock.formatDuration(Duration.ZERO));
        expectEq("format 59 minutes", "59m", HomeClock.formatDuration(Duration.ofMinutes(59)));
        expectEq("format exact hour", "1h", HomeClock.formatDuration(Duration.ofMinutes(60)));
        expectEq("format exact day", "1d", HomeClock.formatDuration(Duration.ofMinutes(1440)));
        expectEq("format 1d 1h 1m", "1d 1h 1m", HomeClock.formatDuration(Duration.ofMinutes(1501)));

        // Milestone 7/8: fake time
        expectEq("fake clock gives the right instant", indy("2026-11-16T10:00").toInstant(), HomeClock.fakeClock("2026-11-16T10:00").instant());

        System.out.println();
        System.out.println((total - failed) + "/" + total + " passed");

        if (failed > 0) {
            System.exit(1);
        }
    }
}