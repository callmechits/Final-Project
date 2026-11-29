# Home Clock 🕰️

A terminal widget that shows Indianapolis and India time side by side and tells me whether it's a good time to call my mom, and if not, when the next good window opens.

## Project Goal

My mom lives in India and I live in Indianapolis. The 10.5 hour time difference means one of us is usually asleep, in class, or at work when the other is free, so we miss a lot of calls from each other. This project will check both of our schedules against the current time in each zone and give a clear answer: **call now** or **call at X**.

## Features (v1.0)

- Current Indianapolis and India time side by side, each in its own zone with automatic daylight-saving handling.
- A weekly availability schedule for both of us in a plain-text file: per-day windows, windows that cross midnight, and `weekday` / `weekend` / `all` shortcuts.
- A green **YES** or red **NO** verdict with the reason, e.g. `You're in class; Mom is asleep`.
- Next good window: a countdown, the start time in both zones, and how long it lasts. Free stretches shorter than 15 minutes are ignored.
- Live display that refreshes every minute and re-reads the schedule, so edits apply without a restart.
- Clear error messages for a missing or malformed schedule file.

## Usage

Requires JDK 17 or 21.

```bash
./homeclock.sh                           # Git Bash / WSL / Linux / macOS
.\homeclock.ps1                          # Windows PowerShell
java src/HomeClock.java schedule.conf    # directly, from the repo root
```

Testing at a fake Indianapolis time (prints one screen and exits):

```bash
java src/HomeClock.java schedule.conf 2026-11-25T19:30
```

## Future Plans (v2.0+)

- Separate weekday and weekend schedules.
- A Windows notification when a good window opens.
- A call log with a streak display (like "last called 3 days ago").
- Launch on terminal open, and a `cron` job for scheduled checks.

## Tests

```bash
javac -d out src/HomeClock.java tests/HomeClockTest.java
java -cp out HomeClockTest
```

## Tech Stack

| Area | Choice |
|---|---|
| Language | Java (JDK 21) for the core logic; Bash for the launcher |
| Time zones & DST | `java.time` (`ZoneId`, `ZonedDateTime`, `LocalTime`, `Duration`) |
| File reading | `java.nio.file.Files` |
| Terminal output | `System.out.printf` + ANSI escape codes for color |
| Refresh loop | `Thread.sleep` (once per minute) |
| Data storage | Plain-text `schedule.conf`, one time window per line |

No external libraries were used for the MVP.

### Schedule file format

`schedule.conf` has one window per line: `who label start end day`. Times are 24-hour and in **each person's own local time**. Blank lines and lines starting with `#` are ignored.

| Field | Values |
|---|---|
| who | `me` or `mom` |
| label | `sleep`, `class`, `work`, `study` (anything else shows as "busy (label)") |
| start, end | `HH:mm`; `24:00` means end of day; if end is before start, the window runs past midnight |
| day | `Monday` / `mon`, a list like `mon,wed,fri`, or `weekday`, `weekend`, `all` |

For a window that crosses midnight, `day` is the day it **starts** on.

## Design Docs

- [Eisenhower Matrix](docs/Eisenhower%20Matrix.pdf): (Do / Schedule / Delegate / Delete)
- [System Flowchart](docs/flowchart.pdf): how data and control flow through the program

## Project Structure

```
Final-Project/
├── src/         # Java source (HomeClock.java and supporting classes)
├── tests/       # Tests using a fixed Clock
├── docs/        # Eisenhower Matrix and flowchart
├── README.md
```

## Build Milestones

- [✅] 1. Set up repo and environment
- [✅] 2. Display both times side by side
- [✅] 3. Load availability windows from `schedule.conf`
- [✅] 4. Check whether each person is free (including windows that cross midnight)
- [✅] 5. Give the "good time to call?" verdict with a reason
- [✅] 6. Count down to the next good window
- [✅] 7. Refresh live and add the launcher
- [✅] 8. Polish, handle config errors, and document (v1.0)
