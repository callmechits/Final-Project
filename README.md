# Home Clock 🕰️

A terminal widget that shows Indianapolis and India time side by side and tells me whether it's a good time to call my mom, and if it isn't, when the next good window opens.

## The Problem

My mom lives in India and I live in Indianapolis. We're 10.5 hours apart in winter and 9.5 in summer, so one of us is almost always asleep, in class, or at work when the other one is free. We kept missing each other's calls, and doing the time math in my head every time didn't help.

The aim of this project is to take that guesswork away: check both of our weekly schedules against the current time in each zone and give one clear answer, either **call now** or **call at X**.

## How It Works

1. **Load the schedule.** `schedule.conf` is a plain text file with one busy block per line (`who label start end day`). Each person's times are written in their *own* local time, so Mom's schedule never has to be converted by hand. Any bad line stops the program with an error that names the line number.
2. **Check who's busy.** The current moment is converted into Indianapolis time and India time with `java.time` (which also handles daylight saving). Each person's time is checked against their own windows, including windows that cross midnight like sleep from 22:30 to 06:30.
3. **Give a verdict.** If both are free it prints a green **YES**. If not, it prints a red **NO** with every reason, like `You're in class; Mom is asleep`.
4. **Find the next window.** It steps forward one minute at a time (up to a week, since the schedule repeats weekly) until both people are free for at least 15 minutes straight. It prints the countdown, how long the window lasts, and the start time in both zones. If it's already a good time, it shows when the current window closes instead.
5. **Refresh.** The screen redraws at the start of every minute and re-reads `schedule.conf`, so edits show up without a restart. If an edit breaks the file, the last good schedule stays in use and a warning is shown.

### System Diagram

```mermaid
flowchart TD
    A([Run java src/HomeClock.java]) --> B[/Read schedule.conf/]
    B --> C{Schedule valid?}
    C -- No --> D[/Print error with line number/] --> E([Exit 1])
    C -- Yes --> F[List of Window records]
    F --> G{Fake time given?}
    G -- Yes --> H[Fixed clock at that Indy time]
    G -- No --> I[System clock]
    H --> J
    I --> J[Convert now to Indy time and India time]
    J --> K[Am I busy?]
    J --> L[Is Mom busy?]
    K --> M{Both free?}
    L --> M
    M -- Yes --> N[/Print YES and when the window closes/]
    M -- No --> O[Step forward minute by minute to the next 15+ min free window]
    O --> P[/Print NO, reasons, countdown and start time in both zones/]
    N --> Q{Fake time given?}
    P --> Q
    Q -- Yes --> R([Exit])
    Q -- No --> S[Sleep until the next minute]
    S --> T[Re-read schedule.conf, keep last good copy if broken]
    T --> J
```

The original planning flowchart is in [docs/flowchart.pdf](docs/flowchart.pdf). The diagram above is the updated version that matches the final code. It adds the fake-time mode and the schedule reload, and drops the `homeclock.sh` launcher, which isn't part of the final build.

## Tech Stack

| Area | Choice |
|---|---|
| Language | Java (JDK 17 or newer) |
| Time zones & DST | `java.time` (`ZoneId`, `ZonedDateTime`, `LocalTime`, `Duration`, `Clock`) |
| File reading | `java.nio.file.Files` |
| Terminal output | `System.out.printf` + ANSI escape codes for color and clearing the screen |
| Refresh loop | `Thread.sleep`, timed to wake at the start of each minute |
| Data storage | Plain text `schedule.conf`, one time window per line |
| Tests | Plain Java `main()` test runner, no JUnit |

No external libraries or build tools are needed.

## Setup and Running

### 1. Install Java

You need a JDK, version 17 or newer. Check with:

```bash
java -version
```

If that says "command not found" or shows a version below 17, install one from [Adoptium](https://adoptium.net/) and open a new terminal.

### 2. Clone the repo

```bash
git clone https://github.com/callmechits/Final-Project.git
cd Final-Project
```

### 3. Run it

Run everything below from the repo root. No compile step is needed, since Java can run a single source file directly.

**Live mode** (redraws every minute, press `Ctrl + C` to quit):

```bash
java src/HomeClock.java src/schedule.conf
```

**Fake-time mode** (prints one screen for a chosen Indianapolis time and exits). This is the easiest way to see different results without waiting:

```bash
java src/HomeClock.java src/schedule.conf 2026-11-25T19:30
```

The time format is `yyyy-MM-ddTHH:mm`, in Indianapolis time.

### Example 1: not a good time

Input:

```bash
java src/HomeClock.java src/schedule.conf 2026-11-24T10:00
```

Output (the NO line is red in a real terminal):

```
───────────────────────────────────────────────────
Indianapolis (me)              India (Mom)
Tue 24 Nov  10:00 AM           Tue 24 Nov  08:30 PM
───────────────────────────────────────────────────

NO   You're in class

Next good window starts in 9h 30m, lasts 3h:
  me   Tue 24 Nov  07:30 PM
  Mom  Wed 25 Nov  06:00 AM
```

### Example 2: good time to call

Input:

```bash
java src/HomeClock.java src/schedule.conf 2026-11-25T19:30
```

Output (the YES line is green):

```
───────────────────────────────────────────────────
Indianapolis (me)              India (Mom)
Wed 25 Nov  07:30 PM           Thu 26 Nov  06:00 AM
───────────────────────────────────────────────────

YES  Good time to call

Window closes in 4h 30m:
  me   Thu 26 Nov  12:00 AM
  Mom  Thu 26 Nov  10:30 AM
```

### Example 3: a broken schedule

If a line in the schedule has a bad time like `9:00` instead of `09:00`:

```
Error: src/schedule.conf, line 1: bad time (use HH:mm, 24h)
```

### Running the tests

```bash
javac -d out src/HomeClock.java tests/HomeClockTest.java
java -cp out HomeClockTest
```

This prints one `PASS` or `FAIL` linea per check and ends with `39/39 passed`. The tests cover window boundaries (start inclusive, end exclusive), midnight-crossing windows, `24:00`, skipping too-short gaps, duration formatting, and every config error message.

### Troubleshooting

- **If the divider line shows up as `?????`**: your terminal isn't using UTF-8. Everything else still works. On Windows, run `chcp 65001` first.
- **If you see codes like `[32m` instead of colors**: set `NO_COLOR=1` to turn colors off.
- **`Error: cannot find ...schedule.conf`**: pass the path to the file (`src/schedule.conf`) as the first argument.

## Schedule File Format

`schedule.conf` has one window per line: `who label start end day`. Times are 24-hour and in **each person's own local time**. Blank lines and lines starting with `#` are ignored.

| Field | Values |
|---|---|
| who | `me` or `mom` |
| label | `sleep`, `class`, `work`, `study` (anything else shows as "busy (label)") |
| start, end | `HH:mm`; `24:00` means end of day; if end is before start, the window runs past midnight |
| day | `Monday` / `mon`, a list like `mon,wed,fri`, or `weekday`, `weekend`, `all` |

For a window that crosses midnight, `day` is the day it **starts** on.

```
# who  label  start  end    day
me     class  10:00  14:30  mon,wed,fri
me     sleep  22:30  06:30  weekday
mom    sleep  21:00  24:00  all
mom    work   10:30  13:30  all
```

## Project Structure

```
Final-Project/
├── src/
│   ├── HomeClock.java     # the whole program
│   └── schedule.conf      # my and Mom's weekly schedule
├── tests/
│   └── HomeClockTest.java # boundary and error-case tests
├── docs/                  # Eisenhower Matrix and original flowchart
└── README.md
```

## Design Docs

- [Eisenhower Matrix](docs/Eisenhower%20Matrix.pdf): how features were prioritized (Do / Schedule / Delegate / Delete)
- [Original Flowchart](docs/flowchart.pdf): the planned data and control flow

## Roadmap

### Done (v1.0)

- [✅] Set up the repo and environment
- [✅] Display Indianapolis and India time side by side
- [✅] Load availability windows from `schedule.conf`
- [✅] Check whether each person is free, including windows that cross midnight
- [✅] Give a "good time to call?" verdict with reasons
- [✅] Count down to the next good window, skipping gaps under 15 minutes
- [✅] Refresh live every minute and reload the schedule without a restart
- [✅] Handle config errors with readable messages, add a fake-time mode, and write tests

### Next (v2.0+)

- [ ] A launcher script and a `clock` alias so it starts with one word
- [ ] Separate weekday and weekend schedule files
- [ ] A Windows notification when a good window opens
- [ ] A call log with a streak display (like "last called 3 days ago")
- [ ] Launch on terminal open, and a `cron` job for scheduled checks
