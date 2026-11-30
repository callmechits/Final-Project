import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Home Clock: shows Indianapolis and India time side by side and says whether
 * it's a good time to call Mom right now, and if not, when the next good window is.
 *
 * Usage: java HomeClock.java [schedule file] [fake Indy time like 2026-11-25T19:30]
 * With a fake time it prints one screen and exits; otherwise it refreshes every minute.
 */
public class HomeClock {

    // Named zones instead of fixed offsets so Indy's daylight saving switch is handled for me.
    // The gap to India is 9.5h in summer and 10.5h in winter, so hardcoding either one is wrong half the year.
    static final ZoneId INDY = ZoneId.of("America/Indiana/Indianapolis");
    static final ZoneId IST  = ZoneId.of("Asia/Kolkata");

    static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("EEE d MMM  hh:mm a"); // e.g. "Wed 11 Nov  08:30 PM"
    static final int COL = 25;
    static final String RULE = "─".repeat(COL * 2 + 1);    // horizontal line drawn above and below the two clocks

    // Respects the NO_COLOR convention, since some terminals (and redirected output) print escape codes as junk.
    static final boolean COLOR = System.getenv("NO_COLOR") == null;
    static final String GREEN = COLOR ? "\u001B[32m" : "";
    static final String RED   = COLOR ? "\u001B[31m" : "";
    static final String BOLD  = COLOR ? "\u001B[1m"  : "";
    static final String RESET = COLOR ? "\u001B[0m"  : "";

    /**
     * One busy block from schedule.conf. start/end are in that person's OWN local time,
     * which is way easier to write down than converting Mom's schedule to Indy time by hand.
     */
    record Window(String who, String label, LocalTime start, LocalTime end, Set<DayOfWeek> days) {}

    record Verdict(boolean good, String reason) {}


    // Reading schedule.conf

    static final Map<String, DayOfWeek> DAY_SHORT = Map.of(
            "mon", DayOfWeek.MONDAY,
            "tue", DayOfWeek.TUESDAY,
            "wed", DayOfWeek.WEDNESDAY,
            "thu", DayOfWeek.THURSDAY,
            "fri", DayOfWeek.FRIDAY,
            "sat", DayOfWeek.SATURDAY,
            "sun", DayOfWeek.SUNDAY
    );

    // Accepts both "mon" and "Monday" (any case)
    static DayOfWeek parseDay(String name) {
        String key = name.toLowerCase();
        if (DAY_SHORT.containsKey(key)) {
            return DAY_SHORT.get(key);
        }
        try {
            return DayOfWeek.valueOf(key.toUpperCase());
        } catch (IllegalArgumentException e) {
            // Java's own message here is about enum constants, which means nothing to someone editing a config file
            throw new IllegalArgumentException("unknown day " + name);
        }
    }

    // The day field can be a single day, a comma list (mon,wed,fri), or weekday / weekend / all
    static Set<DayOfWeek> parseDays(String text) {
        switch (text.toLowerCase()) {
            case "all"     -> { return EnumSet.allOf(DayOfWeek.class); }
            case "weekday" -> { return EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY); }
            case "weekend" -> { return EnumSet.range(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY); }
        }

        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String name : text.split(",")) {
            days.add(parseDay(name));
        }
        return days;
    }

    // LocalTime has no 24:00, but "sleep 21:00 24:00" reads much more naturally than ending at 23:59
    // (which leaves a fake 1-minute free gap). Storing it as 00:00 works because busyWindow() then treats
    // it as a window that runs up to midnight.
    static LocalTime parseTime(String t) {
        return t.equals("24:00") ? LocalTime.MIDNIGHT : LocalTime.parse(t);
    }

    /**
     * Parses lines of the form: who label start end day.
     * Blank lines and lines starting with '#' are skipped. Every error is rethrown with the
     * line number in front, so a typo in the config points straight at the line to fix.
     */
    static List<Window> parseWindows(List<String> lines) {
        List<Window> windows = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty() || line.startsWith("#")) continue;

            String[] fields = line.split("\\s+");
            if (fields.length != 5) {
                throw new IllegalArgumentException("line " + (i + 1) + ": expected 5 fields "
                        + "(who label start end day), got " + fields.length);
            }
            try {
                String who = fields[0].toLowerCase();
                if (!who.equals("me") && !who.equals("mom")) {
                    throw new IllegalArgumentException("who must be 'me' or 'mom', got '" + fields[0] + "'");
                }
                windows.add(new Window(who, fields[1], parseTime(fields[2]), parseTime(fields[3]), parseDays(fields[4])));
            } catch (DateTimeParseException e) {
                // Caught before IllegalArgumentException on purpose: DateTimeParseException is a subclass of it,
                // and its default message is a long Java-ish sentence instead of a hint about the format.
                throw new IllegalArgumentException("line " + (i + 1) + ": bad time (use HH:mm, 24h)");
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return windows;
    }

    static List<Window> loadWindows(Path file) throws IOException {
        return parseWindows(Files.readAllLines(file));
    }


    // Who is busy right now?

    static ZoneId zoneOf(String who) {
        return who.equals("me") ? INDY : IST;
    }

    static ZonedDateTime localNow(Clock clock, String who) {
        return ZonedDateTime.now(clock.withZone(zoneOf(who)));
    }

    /**
     * Returns the window that keeps `who` busy at their local time, or null if they're free.
     * Start is inclusive and end is exclusive, so back-to-back windows don't overlap.
     *
     * The tricky case is a window that crosses midnight, like Monday sleep 22:30 -> 06:30.
     * At 23:00 Monday it's the "evening half" (today is Monday). But at 02:00 it's already
     * Tuesday, so the "morning half" has to look at YESTERDAY's day to know the window applies.
     * Without that check, my Monday-night sleep would quietly disappear after midnight.
     */
    static Window busyWindow(List<Window> windows, String who, ZonedDateTime local) {
        LocalTime t = local.toLocalTime();
        DayOfWeek today = local.getDayOfWeek();
        DayOfWeek yesterday = today.minus(1);

        for (Window w : windows) {
            if (!w.who().equals(who)) continue;

            if (w.end().isAfter(w.start())) {
                if (w.days().contains(today) && !t.isBefore(w.start()) && t.isBefore(w.end())) {
                    return w;
                }
            } else {
                boolean evening = w.days().contains(today) && !t.isBefore(w.start());
                boolean morning = w.days().contains(yesterday) && t.isBefore(w.end());
                if (evening || morning) {
                    return w;
                }
            }
        }
        return null;
    }

    static boolean isFree(List<Window> windows, String who, ZonedDateTime local) {
        return busyWindow(windows, who, local) == null;
    }

    // Turns a schedule label into a readable reason; unknown labels still show up instead of being dropped
    static String describe(String who, String label) {
        String subject = who.equals("me") ? "You're" : "Mom is";
        String state = switch (label.toLowerCase()) {
            case "sleep" -> "asleep";
            case "class" -> "in class";
            case "work"  -> "at work";
            case "study" -> "studying";
            default      -> "busy (" + label + ")";
        };
        return subject + " " + state;
    }

    // YES if both are free. Otherwise NO, listing every reason (not just the first) so you can tell
    // whether it's worth texting first or just waiting.
    static Verdict verdict(List<Window> windows, Clock clock) {
        List<String> reasons = new ArrayList<>();
        for (String who : new String[] {"me", "mom"}) {
            Window w = busyWindow(windows, who, localNow(clock, who));
            if (w != null) {
                reasons.add(describe(who, w.label()));
            }
        }
        if (reasons.isEmpty()) {
            return new Verdict(true, "Good time to call");
        }
        return new Verdict(false, String.join("; ", reasons));
    }


    // Finding the next good window

    static final int SEARCH_MINUTES = 7 * 24 * 60;   // the schedule repeats weekly, so a week ahead covers every case
    static final int MIN_WINDOW_MINUTES = 15;        // anything shorter isn't really time for a call

    // Both checks use the same instant, converted into each person's zone
    static boolean bothFree(List<Window> windows, Instant t) {
        return isFree(windows, "me", ZonedDateTime.ofInstant(t, INDY))
            && isFree(windows, "mom", ZonedDateTime.ofInstant(t, IST));
    }

    /*
     * I went back and forth between two ways of finding the next window:
     *   1. convert every window into "absolute" time and intersect the intervals, or
     *   2. just step forward one minute at a time and ask "are we both free?".
     * Option 1 is "smarter" but gets messy fast with midnight-crossing windows, two time zones and DST.
     * Option 2 is at most 10,080 checks for a whole week, which runs instantly, and it reuses
     * busyWindow(), so the search can never disagree with the YES/NO verdict. Simple won.
     */

    // First minute after `from` where bothFree() equals wantFree (true = window opens, false = window closes)
    static Optional<Instant> firstMinute(List<Window> windows, Instant from, boolean wantFree) {
        Instant base = from.truncatedTo(ChronoUnit.MINUTES);
        for (int i = 1; i <= SEARCH_MINUTES; i++) {
            Instant t = base.plus(i, ChronoUnit.MINUTES);
            if (bothFree(windows, t) == wantFree) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    // Counts consecutive free minutes starting at t, stopping at `cap` since that's all the caller needs to know
    static int freeRun(List<Window> windows, Instant t, int cap) {
        int n = 0;
        while (n < cap && bothFree(windows, t.plus(n, ChronoUnit.MINUTES))) {
            n++;
        }
        return n;
    }

    // Like firstMinute(..., true) but skips free stretches shorter than MIN_WINDOW_MINUTES.
    // Without this, a schedule line ending at 23:59 makes it announce a 1-minute "window" at 11:59 PM.
    static Optional<Instant> nextGoodStart(List<Window> windows, Instant from) {
        Instant base = from.truncatedTo(ChronoUnit.MINUTES);
        int i = 1;
        while (i <= SEARCH_MINUTES) {
            Instant t = base.plus(i, ChronoUnit.MINUTES);
            if (!bothFree(windows, t)) {
                i++;
                continue;
            }
            int run = freeRun(windows, t, MIN_WINDOW_MINUTES);
            if (run >= MIN_WINDOW_MINUTES) {
                return Optional.of(t);
            }
            i += run;   // the gap was too short, so jump past it instead of rechecking each minute of it
        }
        return Optional.empty();
    }

    // 135 min -> "2h 15m", 1500 min -> "1d 1h". Zero parts are left out, except a plain "0m".
    static String formatDuration(Duration d) {
        long min = d.toMinutes();
        long days = min / 1440;
        long hours = (min % 1440) / 60;
        long mins = min % 60;
        StringBuilder sb = new StringBuilder();
        if (days > 0) {
            sb.append(days).append("d ");
        }
        if (hours > 0) {
            sb.append(hours).append("h ");
        }
        if (mins > 0 || sb.length() == 0) {
            sb.append(mins).append("m");
        }
        return sb.toString().strip();
    }


    // Printing 
    static void showTimes(Clock clock) {
        ZonedDateTime me  = ZonedDateTime.now(clock.withZone(INDY));
        ZonedDateTime mom = ZonedDateTime.now(clock.withZone(IST));
        System.out.println();
        System.out.println(RULE);
        System.out.printf("%-30s %-22s%n", "Indianapolis (me)", "India (Mom)");
        System.out.printf("%-30s %-22s%n", me.format(FMT), mom.format(FMT));
        System.out.println(RULE);
        System.out.println();
    }

    static void showVerdict(Verdict v) {
        if (v.good()) {
            System.out.println(BOLD + GREEN + "YES  " + v.reason() + RESET);
        } else {
            System.out.println(BOLD + RED + "NO   " + v.reason() + RESET);
        }
        System.out.println();
    }

    // Shows one moment in both zones, since "7:30 PM" alone doesn't tell Mom anything
    static void showBoth(Instant t) {
        System.out.printf("  %-4s %s%n", "me", ZonedDateTime.ofInstant(t, INDY).format(FMT));
        System.out.printf("  %-4s %s%n", "Mom", ZonedDateTime.ofInstant(t, IST).format(FMT));
    }

    // If it's a good time now, the useful info is how long it lasts. If not, it's when the next one starts.
    static void showNextWindow(List<Window> windows, Clock clock, Verdict v) {
        Instant now = clock.instant();

        if (v.good()) {
            Optional<Instant> end = firstMinute(windows, now, false);
            if (end.isEmpty()) {
                System.out.println("You are both free for the next 7 days.");
            } else {
                System.out.println("Window closes in " + formatDuration(Duration.between(now, end.get())) + ":");
                showBoth(end.get());
            }
        } else {
            Optional<Instant> start = nextGoodStart(windows, now);
            if (start.isEmpty()) {
                System.out.println("No good window in the next 7 days. Check schedule.conf.");
            } else {
                Optional<Instant> end = firstMinute(windows, start.get(), false);
                String lasts = end.isPresent() ? ", lasts " + formatDuration(Duration.between(start.get(), end.get())) : "";
                System.out.println("Next good window starts in " + formatDuration(Duration.between(now, start.get())) + lasts + ":");
                showBoth(start.get());
            }
        }
        System.out.println();
    }

    static void fullRender(List<Window> windows, Clock clock) {
        showTimes(clock);
        Verdict v = verdict(windows, clock);
        showVerdict(v);
        showNextWindow(windows, clock, v);
    }

    // [3J also wipes the scrollback; without it every refresh piles up above the last one when you scroll
    static void clearScreen() {
        System.out.print("\u001B[H\u001B[2J\u001B[3J");
        System.out.flush();
    }

    // Sleeping a flat 60s drifts, so the clock would end up changing partway through a minute.
    // Waking right on the minute keeps it in sync with the system clock.
    static void sleepToNextMinute() throws InterruptedException {
        long ms = 60_000 - (System.currentTimeMillis() % 60_000);
        Thread.sleep(ms + 100);     // +100ms so it lands just after the boundary and never just before it
    }


    // Startup and errors

    static void fail(String msg) {
        System.err.println(RED + "Error: " + msg + RESET);
        System.exit(1);
    }

    // Turns every way the schedule can go wrong into one readable line instead of a stack trace
    static List<Window> loadOrFail(Path conf) {
        try {
            List<Window> windows = loadWindows(conf);
            if (windows.isEmpty()) {
                fail(conf + " has no schedule lines.");
            }
            return windows;
        } catch (NoSuchFileException e) {
            fail("cannot find " + conf.toAbsolutePath()
                    + "\n       Run from the folder containing schedule.conf, or pass the path to it.");
        } catch (IllegalArgumentException e) {
            fail(conf + ", " + e.getMessage());
        } catch (IOException e) {
            fail("cannot read " + conf + " (" + e.getMessage() + ")");
        }
        return List.of();   // unreachable (fail() exits), but the compiler can't know that
    }

    // A fixed clock lets me (and the tests) check any moment of the week without waiting for it
    static Clock fakeClock(String text) {
        try {
            return Clock.fixed(LocalDateTime.parse(text).atZone(INDY).toInstant(), ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            fail("bad time '" + text + "'. Use yyyy-MM-ddTHH:mm in Indianapolis time, like 2026-11-25T19:30");
            return null;    // unreachable, same reason as above
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Path conf = Path.of(args.length > 0 ? args[0] : "schedule.conf");
        List<Window> windows = loadOrFail(conf);

        if (args.length > 1) {
            fullRender(windows, fakeClock(args[1]));
            return;
        }

        String warning = null;
        while (true) {
            clearScreen();
            fullRender(windows, Clock.systemUTC());
            if (warning != null) {
                System.out.println(RED + warning + RESET);
            }
            System.out.println("Refreshes every minute. Ctrl + C to quit.");
            sleepToNextMinute();

            // Re-read every minute so schedule edits show up without a restart. If the edit broke
            // the file, keep the last good schedule and show a warning instead of crashing mid-use.
            try {
                windows = loadWindows(conf);
                warning = null;
            } catch (IOException | IllegalArgumentException e) {
                warning = "schedule not reloaded: " + e.getMessage();
            }
        }
    }
}
