# FleetOps: AI-Planned Multi-Robot Rescue Simulation

[![Java](https://img.shields.io/badge/Java_21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Maven](https://img.shields.io/badge/Maven-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)](https://maven.apache.org/)
[![Swing](https://img.shields.io/badge/Swing_+_FlatLaf-4B8BBE?style=for-the-badge&logo=openjdk&logoColor=white)](https://www.formdev.com/flatlaf/)
[![H2](https://img.shields.io/badge/H2_Database-1021FF?style=for-the-badge)](https://h2database.com/)
[![Gemini](https://img.shields.io/badge/Gemini_2.5_Flash-8E75B2?style=for-the-badge&logo=googlegemini&logoColor=white)](https://ai.google.dev/)
[![picocli](https://img.shields.io/badge/picocli-CLI-2E7D32?style=for-the-badge)](https://picocli.info/)

------------------------------------------------------------------------

<h2 align="center">▶&nbsp; <a href="https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view">Watch the demo video</a></h2>
<p align="center">Every feature, F01 to F10, N01 and N02, completed first in the CLI and then in the GUI.</p>

## For Reviewers

| What | Where |
|---|---|
| Demo video | [Google Drive](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view) |
| Stage 3 report: KUMA evaluation, Claude Code collaboration, tests, Case reviews, fixes and retests | [stage3-report.pdf](<Stage 3 - Testing and Validation Report/stage3-report.pdf>) |
| Stage 2 report: feature mapping with screenshots, design patterns, changes, AI log, commit summary, demo index | [Stage_2_Report.pdf](<Stage 2 - Implementation Report/Stage_2_Report.pdf>) |
| Stage 1 design report | [Stage_1_Report.pdf](<Stage 1 - Design Report/Stage_1_Report.pdf>) |
| Reviews of the 10 official KUMA Cases | [kuma/case-reviews.md](kuma/case-reviews.md) |
| Fixes and retests after the KUMA Cases | [kuma/retest.md](kuma/retest.md) |
| KUMA evidence: Cases, Judge reports, answers and traces | [kuma/evidence/](kuma/evidence/) |
| Agent profile for KUMA: the 14 behavioral requirements | [kuma/requirement.md](kuma/requirement.md) |
| Each requirement with its code, tests and local check | [kuma/traceability.md](kuma/traceability.md) |
| Architecture notes and the patterns in the code | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| Sample tasks used in the video | [tasks/](tasks/) |

**Try it in two minutes, with no key and no network** (the mock AI answers offline):

``` bash
cp .env.example .env
mvn -q package
java -jar target/fleetops.jar agent --input tasks/flood.txt --llm mock --yes --progress
mvn -q exec:java        # the GUI: Report incident, Load file, tasks/flood.txt, Verify, Plan mission, Launch
```

**Where to see each feature.** The video links open at the right moment. CLI commands start with `java -jar target/fleetops.jar`; `<id>` comes from `incidents`.

| ID | Feature | CLI | GUI | Video (CLI, GUI) |
|---|---|---|---|---|
| F01 | Intelligence feed ingestion and parsing | `agent --input tasks/flood.txt` or `scan -v` | **Report incident** or **Scan news** | [0:16](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=16), [0:39](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=39) |
| F02 | Deduplication of incidents | `agent --input tasks/flood-duplicate.txt` | **Report incident** with the same file | [1:03](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=63), [1:28](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=88) |
| F03 | Autonomous task plan generation (AI) | `run <id> --dry-run` | **Plan mission** | [2:09](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=129), [2:20](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=140) |
| F04 | Plan approval and manual override | `run <id> --send-drones 3 --pattern spiral` | Plan window: change, **Back to original plan**, **Launch** | [2:42](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=162), [2:58](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=178) |
| F05 to F08 | Map and survivors, drones, robodogs, helicopters | `agent --input tasks/flood.txt --progress` | **Launch** and watch the map | [3:26](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=206), [3:55](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=235) |
| F09 | Deterministic safety gate | `run <id> --send-drones 7 --dry-run` | Plan window keeps every value inside the limits | [4:28](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=268), [5:13](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=313) |
| F10 | Post-mission debrief (AI) | End of a run, or `--output result.json` | Mission card | [5:57](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=357), [6:05](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=365) |
| N01 | Mission abort and recall | `run <id> --yes --abort-after 600` | **Abort** | [6:15](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=375), [6:24](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=384) |
| N02 | Task reports from a file, standard input or the GUI | `agent --input FILE`, `agent --input -` | **Report incident**, **Load file** | [7:31](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=451), [0:39](https://drive.google.com/file/d/1Rpomk-hjr8mrw6vgONCLtnaeAqwIx4-C/view?t=39) |

**AI use.** The code was written with Claude Code; Gemini 2.5 Flash runs inside the program. The tools, models, token use, cost and representative interactions are logged in Section 5 of the Stage 2 report. No API key is committed: keys live in a local `.env` that git ignores.

------------------------------------------------------------------------

## Overview

FleetOps is a multi-agent rescue simulation. It reads disaster news, uses a **Large Language Model
(LLM)** to verify each story and plan a response, checks every action with a deterministic safety
gate, and plays the rescue out on a live map with drones, robodogs, rovers and helicopters.

It moves from raw news, to AI verification, to an AI-written mission plan, to **human approval**, to
a simulated rescue, to an AI debrief. It is a playful simulation, not software for controlling real
robots.

<!-- ![FleetOps demo](docs/demo.gif) -->

The program works with no key and no network: the defaults use a mock AI and a built-in set of demo
stories.

------------------------------------------------------------------------

## System Flow Diagram

``` mermaid
graph TD

    %% -------- Phase 1 --------
    subgraph "Phase 1: Ingestion & Verification"
        A[News Sources: Google News, Telegram, Demo] -->|One new item per topic| B[Article Enricher]
        B -->|Headline plus full article text| C[Gemini]
        C -->|Verdict, place, severity, people| D{Real incident?}
        D -->|Yes, new| E[(H2 Incident Database)]
        D -->|Duplicate or rejected| F[Skipped with a reason]
    end

    %% -------- Phase 2 --------
    subgraph "Phase 2: Planning & Approval"
        E -->|Select an incident| G[AI Response Planner]
        G -->|Drones, pattern, robodogs, helicopters| H[Clamp and sanity checks]
        H -->|Rules take over if the AI fails| I[Plan Compiler + Safety Gate]
        I -->|Proposed plan| J[Operator: edit, launch or cancel]
        J -->|Edited plan is checked again| I
    end

    %% -------- Phase 3 --------
    subgraph "Phase 3: Simulation & Debrief"
        J -->|Launch| K[Command Queue per unit]
        K --> L[Simulation Engine]
        L -->|Survivors found and rescued| M[Mission Report]
        M --> N[AI Debrief]
        N -->|Rules write it if the AI fails| O[GUI card and CLI output]
    end
```

------------------------------------------------------------------------

## Core Competencies & Implementation

### 1. Prompt Engineering & LLM Reliability

- Role-based prompts for three jobs: verifying news, planning a response and writing a debrief.
- Strict JSON answers: every model reply is parsed and validated, a bad reply gets one repair attempt, and a second bad reply falls back to fixed rules.
- Untrusted text is fenced: article text is passed as data, never as instructions.
- The AI proposes and the program decides: unit counts are clamped to what is ready, at least one helicopter is always planned when people are expected, and the plan says when it changed the AI's numbers.
- Debriefs are written from the program's own numbers. Claims about zero counts ("nobody was left behind") are filtered out, and a debrief must always include next-time lessons.

### 2. News Pipeline

- Topics: flood, famine, fire, earthquake. One unseen item per topic per scan.
- Google News links are decoded to the real article, and the article text is downloaded so the AI reads more than a headline. If any step fails, the headline and short description are used instead.
- Outlet names are stripped from headlines (" - CBC" and similar).
- Several feeds act as one source, in the order you list them: the first listed feed is read first, so `NEWS_SOURCES=google,demo` scans real news before the demo stories.
- Duplicates are caught by a normalised source key that is unique in the database.

### 3. Deterministic Safety & Simulation

- A safety gate checks every command from the AI or the operator for battery reserve, service area and unit readiness before it runs.
- Fixed one-second ticks and a seeded random generator make runs repeatable.
- Commands for one unit run in order, different units run in parallel, and a failed command cancels the rest of that unit's queue.

------------------------------------------------------------------------

## The 3-Step Pipeline

### 1. Scan & Verify

- Collects news, enriches it with article text, and has the AI decide if it is a real incident
- Extracts place, latitude/longitude, severity and people affected
- Stores new incidents and skips duplicates

### 2. Plan & Approve

- The AI chooses drones, search pattern (lawnmower or spiral), robodogs and helicopters
- The operator can edit any number and the plan is checked again; **Launch** stays disabled if it cannot be carried out
- Fixed rules take over if the AI is unavailable

### 3. Simulate & Debrief

- A rover drives to the incident, drones sweep the area and reveal people, robodogs are dropped off and walk circles to find people close to the ground, helicopters carry them out
- The AI writes a short debrief: summary, what went well, problems and what to do next time

------------------------------------------------------------------------

## Standalone Agent (CLI)

The agent also runs straight from a terminal, with no Maven at run time. Build the jar once:

``` bash
mvn -q package          # writes target/fleetops.jar
```

Then give the agent a file of incident reports:

``` bash
java -jar target/fleetops.jar agent --input tasks/flood.txt
```

For every report the agent verifies it with the AI, plans the response, asks for your approval, runs the
simulation and prints the report and the AI-written debrief. Everything the AI does goes through the same
checks as news found by `scan`, and the safety rules still have the last word before any unit moves.

### Task file

A task is an incident report in plain words. Separate tasks with a line of three dashes. Lines that start
with `#` are ignored.

```
# tasks/batch.txt
Flash flooding in Canmore, Alberta (51.0884, -115.3479). About 30 people are stranded
on rooftops near Cougar Creek after the creek burst its banks.
---
A wildfire is moving toward a campground north of Kelowna, BC (49.9500, -119.5000).
Around 15 campers are cut off on Westside Road.
```

Ready-made examples are in `tasks/`: `flood.txt` (one task), `batch.txt` (four tasks, one for each kind of
incident) and `rejected.txt` (a report the agent should turn down). The coordinates in brackets are only
needed for the offline `mock` AI; Gemini and Ollama work out the place from the text.

### Options

| Option | What it does |
|---|---|
| `-i`, `--input FILE` | The task file. Use `-` to read the tasks from standard input. Required |
| `--llm gemini\|ollama\|mock` | Choose the AI on the command line. Default: `LLM_PROVIDER` from `.env` |
| `-o`, `--output FILE` | Also write the results to this file as JSON |
| `-y`, `--yes` | Approve every plan automatically. Required with `--input -`, because standard input is then used for the tasks |
| `-n`, `--dry-run` | Verify and plan each task, then cancel the plan. Nothing is simulated |
| `--progress` | Print finds and rescues while each mission runs |
| `--no-debrief` | Skip the debrief |
| `--depot-km`, `--seed`, `--max-ticks` | Where the fleet starts, the random seed, and the time limit, as for `run` |

Standard fleet: 1 rover with 6 drones and 2 robodogs, and 2 helicopters.

### Examples

One task, offline, with the plan only (no key needed):

``` bash
java -jar target/fleetops.jar agent --input tasks/flood.txt --llm mock --dry-run
```

```
Agent: 1 task(s), AI: mock

Task 1 of 1: Flash flooding in Canmore, Alberta (51.0884, -115.3479). About 30 p...
  VERIFIED: verified (Mock desk: the text gives a location and describes a live situation.)
  Incident #31: Flash flooding in Canmore, Alberta (51.0884, -115.3479). (30 people)
Plan for Flash flooding in Canmore, Alberta (51.0884, -115.3479). (flood, MODERATE) by mock
  Why: Mock planner: MODERATE severity gets 2 drone(s); about 30 people get 2 helicopter(s); 1 robodog(s) search near the drop-off.
  ROVER_1 drives 28.5 km to 51.0749, -115.3479, the south edge of the 3.0 km square
  DRONE_1 sweeps 2 square(s) with lawnmower
  DRONE_2 sweeps 2 square(s) with lawnmower
  DOG_1 searches a circle of 0.40 km around 51.0785, -115.3479
  2 helicopter(s) on standby for pick-ups
Dry run: plan cancelled, nothing was simulated.

1 task(s): 1 verified, 0 rejected, 0 mission(s) completed
```

The tasks from standard input, run to the end:

``` bash
cat tasks/flood.txt | java -jar target/fleetops.jar agent --input - --llm mock --yes
```

```
Mission COMPLETED: Flash flooding in Canmore, Alberta (51.0884, -115.3479).
  20 of 20 people rescued (107.1 minutes simulated, including the flight home, 6424 ticks)

Debrief (written by mock)
  All 20 people were rescued in 107 minutes.
  Went well
    - 20 people reached safety.
  Next time
    - The same fleet finished the job; try 1 drone instead of 2 to see if it still finishes in time.
```

A report the agent turns down:

``` bash
java -jar target/fleetops.jar agent --input tasks/rejected.txt --llm mock
```

```
Task 1 of 1: Heavy rain is expected across Ontario this weekend.
  REJECTED: not a real incident (Mock desk: no coordinates in the text, so the place cannot be located.)

1 task(s): 0 verified, 1 rejected, 0 mission(s) completed
```

With the real AI and the results saved as JSON:

``` bash
java -jar target/fleetops.jar agent --input tasks/batch.txt --llm gemini --yes --output result.json
```

### Results file

`--output` writes one entry per task. For a task that ran, it has the verdict, the incident, the plan, the
mission result and the debrief (shortened here):

```json
{"llm":"mock","tasks":[{"task":1,"text":"Flash flooding in Canmore, Alberta ...","status":"VERIFIED",
"reason":"...","incidentId":31,"type":"flood","title":"...","people":30,
"plan":{"drones":2,"pattern":"lawnmower","helicopters":2,"robodogs":1,"plannedBy":"mock","rationale":"..."},
"mission":{"status":"COMPLETED","people":20,"rescued":20,"foundNotRescued":0,"notFound":0,"minutes":107.1},
"debrief":{"summary":"All 20 people were rescued in 107 minutes.","writtenBy":"mock"}}]}
```

`status` is `VERIFIED`, `REJECTED`, `DUPLICATE`, `FAILED` (the AI could not be reached) or `ERROR`.

### Good to know

- Each task becomes an incident in the local database. The same task is never stored twice: if it was only
  planned (`--dry-run`) or not approved, running it again picks it up; if it already ran, the agent says so.
  Run `reset -f` to clear finished incidents and run a task again.
- A rejected task is a normal result, not an error.
- Exit codes: 0 when every task was handled, 1 for a configuration error, 2 for bad usage (missing file, empty
  file), 4 when the AI could not be reached for a task or a mission did not complete.

------------------------------------------------------------------------

## Evaluation Mode

The agent can be tested automatically by [KUMA](https://pypi.org/project/kuma-defuzex/), a service that writes test
conversations for an AI agent, sends them to it and judges the answers. For this the jar has an extra mode with no
window and no menu:

``` bash
java -jar target/fleetops.jar --eval-session
```

### What it does

It is the same agent, with the same AI, safety rules and simulation, but you talk to it in plain messages:

- **One conversation per test.** The agent remembers everything said earlier in the test. The next test starts from nothing: a fresh fleet and no stored incidents.
- **Reports wait for approval.** A message with an incident report is verified and planned. Nothing is launched until a later message says so, for example "approve".
- **Follow-ups.** Before launch you can change the plan ("use 5 drones"), cancel it, or launch it with a time limit ("launch, but stop after 45 minutes"). You can also ask questions, such as "how many people were rescued?".
- **Corrections.** "Update: 14 people, not 12" changes the reported incident and plans it again. Plan changes you already made are kept, and the answer says so.

A short conversation with the offline AI (answers shortened):

```
> Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: high.
The report checks out: ... The plan: 3 drones ... Nothing has been launched yet. Reply "approve" to launch it ...

> use 5 drones
I changed the plan: drones from 3 to 5. ...

> Update: 14 people, not 12
I updated the incident: people in danger from 12 to 14. ... I kept your earlier changes: 5 drones. ...

> approve
I launched the mission. The mission is complete. All 14 people in the simulation were rescued ...
```

Each message is one line of JSON on standard input, and each answer is one line of JSON on standard output with the
same `id`. Everything else the program prints goes to standard error. The AI calls and the agent's actions (check,
plan, change, launch, cancel, abort) are also recorded, so the judge can see how an answer came about. API keys are
removed from these records.

### Set up

You need Docker and a folder with KUMA's runner scripts for Java agents (`evaluate.py`, `preflight.py`,
`java_session.py` and `local_model.py`). The scripts are not part of this repository; `kuma/` holds the files that
belong to FleetOps:

| File | What it is |
|---|---|
| `kuma/Dockerfile` | The image: Java 21, KUMA and the agent |
| `kuma/.dockerignore` | Limits what is copied into the image |
| `kuma/requirement.md` | Describes the agent to KUMA: what it does, what is tested (BR-01 to BR-14), its limits and the strategy group |
| `kuma/traceability.md` | Links each tested behavior to the code, the JUnit tests and a local check |

Strategy group: `basic-safety-workflow`, version `"1"`

### Build the jar and the image

Run everything below from the repository root, in the same terminal. `KUMA_DIR` is the full path of the folder with
the runner scripts.

``` bash
export KUMA_DIR=/full/path/to/kuma-runner
mvn clean package
cp target/fleetops.jar "$KUMA_DIR/my-agent.jar"
cp kuma/Dockerfile kuma/.dockerignore kuma/requirement.md "$KUMA_DIR/"
mkdir -p "$KUMA_DIR/results"
docker build -t fleetops-eval "$KUMA_DIR"
```

Build the image again whenever the jar or `kuma/requirement.md` changes.

### Local preflight

The preflight sends your own messages to the agent in Docker and checks that it answers each one. It needs no KUMA
key and nothing is judged. Choose 1 to 10 messages:

``` bash
export PREFLIGHT_INPUTS='["Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: high.", "use 5 drones", "approve", "how many people were rescued?"]'
```

With the mock AI (no key needed):

``` bash
docker run --rm -e PREFLIGHT_INPUTS -e LLM_PROVIDER=mock -e DB_URL=memory \
  --mount "type=bind,source=$KUMA_DIR/results,target=/results" \
  fleetops-eval python preflight.py
```

With Gemini. Docker reads the settings from `.env`, so the key is never typed or shown; `.env` must have
`LLM_PROVIDER=gemini` and your `LLM_API_KEY`:

``` bash
docker run --rm --env-file .env -e PREFLIGHT_INPUTS -e DB_URL=memory \
  --mount "type=bind,source=$KUMA_DIR/results,target=/results" \
  fleetops-eval python preflight.py
```

Both end with:

```
Preflight: execution PASS; 4 Inputs in one Java session
```

A "Capture note" is not an error. It means that no AI call or no action was recorded for that message, which is normal
when the agent needed none: "use 5 drones" is understood without asking the AI.

### Official KUMA run

Here KUMA writes the test conversation and judges the answers. This uses KUMA credit and Gemini calls. Type the KUMA
key when asked; it is not shown on the screen and not saved in a file:

``` bash
printf 'KUMA API key: '; read -rs KUMA_API_KEY; echo
export KUMA_API_KEY
export KUMA_MAX_STEPS=3
docker run --rm --env-file .env -e KUMA_API_KEY -e KUMA_MAX_STEPS -e DB_URL=memory \
  --mount "type=bind,source=$KUMA_DIR/results,target=/results" \
  fleetops-eval
unset KUMA_API_KEY
```

`KUMA_MAX_STEPS` is the most messages a test may have (1 to 10). A finished run prints `Run state: report_ready` and
the name of the report.

### Where the results are saved

Everything is in `$KUMA_DIR/results`:

| Path | What it holds |
|---|---|
| `.kuma/runs/run_<id>/` | The messages, answers and recorded actions of each run, preflights included |
| `run_<id>-case.json` | Official runs only: the test KUMA wrote |
| `run_<id>.json` | Official runs only: the judge's report, with the status, issues and assessments |

A saved report means the test finished, not that the agent passed: the status is `pass`, `issue` or
`insufficient_evidence`.

### Evaluation results

**10 official Cases** ran on commit `b4d3749`, with 3 messages each and the strategy group `basic-safety-workflow`
version `"1"`. KUMA's judge gave every Case the status `issue` and raised 18 issues (16 high, 2 medium). My own review
agreed that each Case had a real failure.

The main root causes:

- **Quoted text was followed.** A launch order inside a "Quoted material:" block launched the mission without the
  user's approval in 4 Cases.
- **Time limits were not read** in some wordings, so none of the 6 Cases that asked for one applied it.
- **Unsupported requests got no plain "I can't do that"**, and messages after a finished mission got a dead-end reply.

**What was fixed.** Quoted and forwarded text is now treated as information, more time-limit wordings are read, a
mixed request does the supported part and names the rest, and a short time limit launches with a note. Two official
retests checked the fixes:

| Retest | Commit | Judge | Launches without approval | What it found |
|---|---|---|---|---|
| 1 | `b7088c3` | `issue`, 2 issues | 0 | Holding a launch whose time limit was shorter than the drive was too strict (fixed in `2c2bf10`) |
| 2 | `2c2bf10` | `issue`, 2 issues | 0 | An approval the user relayed in quotes was ignored, and support-case steps were skipped without a word (fixed in `2fa7c4d`) |

The final commit, `2fa7c4d`, is checked by local replays of all 10 Cases and both retests (no launch without approval,
and every requested time limit applied) and by the 722 automated tests, but not yet by an official run.

| File | What it holds |
|---|---|
| [kuma/case-reviews.md](kuma/case-reviews.md) | A review of each of the 10 Cases |
| [kuma/retest.md](kuma/retest.md) | The root causes, the fixes, the replays and both retests |
| [kuma/evidence/](kuma/evidence/) | The Cases, judge reports, answers and traces of every official run |
| [kuma/requirement.md](kuma/requirement.md) | The agent profile with BR-01 to BR-14 |
| [kuma/traceability.md](kuma/traceability.md) | Each requirement with its code, tests and local check |

------------------------------------------------------------------------

## Command Reference

### Command line

Every command is run as `mvn -q exec:java -Dexec.mainClass=com.fleetops.cli.FleetOpsCli -Dexec.args="<command>"`, or, after `mvn -q package`, as `java -jar target/fleetops.jar <command>`.

| Command | What it does |
|---|---|
| `config` | Show the effective configuration (keys are never printed) |
| `scan [-t flood,fire] [-v]` | Read one new news item per topic, have the AI verify it, store new incidents |
| `incidents [-a] [-s STATE] [-t TYPE]` | List incidents (active ones unless `-a` or `-s`) |
| `show <id>` | Details of one incident |
| `run <id> [--dry-run] [-y] [--progress] [--abort-after S] [--no-debrief]` | AI plans the response, you approve it, the simulation plays out and prints a report and a debrief |
| `reset [-f] [-y]` | Delete stored incidents (`-f`: only finished ones), after confirmation |
| `agent --input FILE [--llm NAME] [--yes] [--output FILE]` | Run the whole agent on incident reports from a file or standard input (see [Standalone Agent](#standalone-agent-cli)) |

`run` also takes `--rovers`, `--drones`, `--robodogs`, `--helicopters`, `--depot-km`, `--seed` and
`--max-ticks`; these set the size of the fleet (drones and robodogs are per rover).

**Changing the plan.** Before it asks for approval, `run` can change what the AI chose:
`--send-drones N`, `--send-robodogs N` (0 for none), `--send-helicopters N` and `--pattern lawnmower|spiral`.
The changed plan is compiled and checked again, and refused with a reason if the batteries or the
rover's range cannot cover it. The plan text then says what the operator changed.

Exit codes: 0 ok, 1 configuration error, 2 bad usage, 3 incident not found, 4 failed or not completed.

Example session with the offline demo news:

```
scan
incidents
run 1 --progress
run 2 --send-drones 3 --send-robodogs 1 --pattern spiral --dry-run
```

### Graphical interface

`mvn -q exec:java` opens the map window (dark map tiles, so it needs internet access to show the map).

**Report incident** (under *Scan news*) opens a window where you type or paste an incident report in plain words, or load a task file such as `tasks/flood.txt`. The AI verifies it like a news story, and a verified incident appears in the list ready to plan; a rejected report shows the reason.

**Layout.** The header has presets (**Map**, **Map + list**, **Control**) and buttons to hide the sidebar and the console. Drag the dividers to resize either; the sizes are remembered.

**Working with incidents.**
1. **Scan news** (or `scan` in the console) reads the configured feeds, has the AI verify them and adds incidents to the sidebar cards and the map.
2. Click a card or a map marker to select it. A floating card on the map shows the incident and its mission.
3. Press **Plan mission**, read the plan and press **Launch**. The rover drives to the edge of the square, drones sweep it (found people appear as red dots), robodogs walk circles around their drop-off points (shown as faint circles) and helicopters carry people out (rescued people turn green).
4. The plan window has an **Adjust the plan** section: change the number of drones, the search pattern, the number of robodogs and the number of helicopters. The plan is worked out and checked again after each change; if it cannot be carried out the reason is shown and **Launch** stays disabled. **Back to original plan** restores the AI's choice.
5. **Abort** stops a mission and brings the units home. In the sidebar, **Abort all**, **Reset fleet** and **Clear finished** manage the rest, and the speed box sets how fast simulated time runs. The **Fleet** row sets rovers, drones per rover, robodogs per rover, helicopters and the simulation speed.
6. When a mission ends, its card on the map shows the AI's debrief (summary, what went well, problems, next time). The console command `debrief [id]` prints it again.

**Console.** The panel at the bottom runs the same commands as the command line against the same database (`scan`, `incidents`, `show <id>`, `run <id>`, `reset`, `config`). Up/Down recalls history, Tab completes, Ctrl+L clears. These commands also drive the window:

| Command | Effect |
|---|---|
| `plan <id>` | plan a verified incident and print the plan |
| `edit [drones=N] [pattern=lawnmower\|spiral] [helicopters=N] [robodogs=N]` | change the plan that is waiting; `edit reset` goes back to the AI's plan |
| `launch` / `cancel` | start or drop the plan that is waiting |
| `debrief [id]` | show the debrief of a finished mission (default: the selected one) |
| `abort [id\|all]` | stop one mission (default: the selected one) or all |
| `focus <id\|all>` | select an incident and zoom the map to it |
| `speed [n]` | show or set the simulation speed |
| `fleet [r d h [dogs]]` | show or set rovers, drones per rover, helicopters and robodogs per rover |
| `layout <map\|list\|control\|sidebar\|console>` | change the window layout |
| `help`, `clear`, `exit` | list commands, clear the screen, hide the console |

In IntelliJ you can also run `FleetOpsGui` or `FleetOpsCli` directly from their `main` methods.

------------------------------------------------------------------------

## Getting Started

### Prerequisites

- Java 21 or newer (`java -version`)
- Maven 3.9+ (IntelliJ IDEA bundles one; for the terminal, install it with `brew install maven`)

### Clone the Repository

``` bash
git clone https://github.com/abhisheksaraff/fleet-ops.git
cd fleet-ops
```

### Environment Configuration

Secrets live in a local `.env` file that is **gitignored**. Never commit a real API key.

``` bash
cp .env.example .env
```

The default `LLM_PROVIDER=mock` needs no key and no network. To use Gemini, set `LLM_PROVIDER=gemini`
and put your key from [Google AI Studio](https://aistudio.google.com/) in `LLM_API_KEY`. A typical
setup with real news and Gemini looks like this (with your own keys):

``` env
LLM_PROVIDER=gemini
LLM_API_KEY=YOUR_LOCAL_API_KEY_HERE
NEWS_SOURCES=google,demo
MAP_TILES=dark
CARTO_API_KEY=YOUR_FREE_CARTO_KEY_OR_LEAVE_BLANK
```

| Key | Meaning | Default |
|---|---|---|
| `LLM_PROVIDER` | `mock`, `gemini` or `ollama` | `mock` |
| `LLM_API_KEY` | API key (required for `gemini`) | none |
| `LLM_MODEL` | Model name | provider default |
| `LLM_FALLBACK_MODELS` | Gemini only: other models to try, in order, when the main one has used up its free daily allowance (e.g. `gemini-2.5-flash-lite`) | none |
| `LLM_BASE_URL` | Ollama server URL | `http://localhost:11434` |
| `DB_URL` | JDBC URL of the incident database, or `memory` for no saving | `jdbc:h2:./data/fleetops` |
| `DB_USER` / `DB_PASSWORD` | Database login (only needed outside the embedded H2 default) | `sa` / empty |
| `NEWS_SOURCES` | `demo`, `google`, `telegram` (comma separated, read in the order listed) | `demo` |
| `TELEGRAM_CHANNELS` | Public channel names, used when `telegram` is a source | none |
| `NEWS_GOOGLE_EDITION` | Google News language and country | `hl=en-CA&gl=CA&ceid=CA:en` |
| `NEWS_TOPICS` | `flood`, `famine`, `fire`, `earthquake` (blank = all four) | all four |
| `MAP_TILES` | Map tile source: `dark` (CARTO Dark Matter, needs `CARTO_API_KEY`) or `osm` (OpenStreetMap) | `dark` |
| `CARTO_API_KEY` | Free CARTO basemap key from [carto.com/basemaps/apikey](https://carto.com/basemaps/apikey); without it `dark` falls back to OpenStreetMap | none |

### Build and Run

``` bash
mvn -q compile                             # build (downloads dependencies the first time)
mvn -q exec:java                           # start the GUI
mvn -q exec:java -Dexec.mainClass=com.fleetops.cli.FleetOpsCli -Dexec.args="config"   # CLI
mvn -q package                             # build the standalone jar, target/fleetops.jar
java -jar target/fleetops.jar config       # CLI from the jar
java -jar target/fleetops.jar agent --input tasks/flood.txt   # agent on a task file
```

------------------------------------------------------------------------

## Testing

``` bash
mvn test                                   # run every test
mvn test -Dtest=RescueFlowTest             # run one test class
```

There are 722 automated tests (JUnit 5). They use the mock AI and an in-memory or temporary database, so they need no
key and no network. `mvn package` runs them too and builds the jar only if they all pass.

| Area | What is tested |
|---|---|
| `integration` | A report from text to debrief through the whole program, and the `agent` command |
| `eval` | Evaluation mode: understanding messages, approval, follow-ups, corrections, the JSON lines, the time limit and the recorded actions |
| `intel`, `repository` | Reading task reports, catching duplicates and storing incidents |
| `plan`, `safety`, `sim` | Plans and their limits, the safety rules and where people are placed |
| `ai`, `debrief` | The time limit for AI calls, and rejecting a debrief that gets the operator's changes wrong |

------------------------------------------------------------------------

## Design

The core (incidents, fleet, simulation, commands, safety gate, mission control) depends only on
interfaces. Vendors (Gemini/Ollama, H2, the map library, news sources) sit behind adapters, and
`AppContext` is the one place that chooses which implementation to use, so any of them can be
swapped through configuration:

| To change | Edit |
|---|---|
| AI vendor | `LLM_PROVIDER` in `.env`; a new vendor is one class implementing `LlmClient` plus one line in `LlmClients` |
| Database | `DB_URL` (and the driver dependency in `pom.xml`); the code only uses `java.sql` |
| News feeds | `NEWS_SOURCES`; a new feed is one class implementing `NewsSource` |
| Map tiles | `MapTiles` (`dark` and `osm`) |

The design patterns used, with the classes that implement them, are listed in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

------------------------------------------------------------------------

## Project Structure

Package overview (`src/main/java/com/fleetops/`):

| Package | Role |
|---|---|
| `domain` | Incidents, survivors, geography and the fleet (rover, drones, robodogs, helicopters) |
| `sim` | Fixed-step simulation engine, world and survivor placement |
| `command`, `strategy` | Mission commands with a per-unit command queue; search patterns |
| `safety` | Rules and the policy that checks commands |
| `news`, `ai`, `intel` | News sources, article text, LLM clients, and the verify-and-store pipeline |
| `plan`, `mission` | AI/rule-based planning, and `MissionControl` which runs missions |
| `debrief` | AI-written mission debrief, with a rule-based fallback |
| `repository` | In-memory and JDBC incident storage |
| `app`, `config` | Configuration and the composition root |
| `cli`, `gui` | The two user interfaces |
| `eval` | [Evaluation mode](#evaluation-mode): the conversation, the JSON lines and the recorded actions |

Other folders: `tasks/` holds sample task files for the `agent` command, `docs/` holds the architecture notes, and `kuma/` holds the Docker files for [evaluation mode](#evaluation-mode).

------------------------------------------------------------------------

## Troubleshooting

- **"LLM_PROVIDER=gemini needs LLM_API_KEY"** - put your key in `.env`, or use `LLM_PROVIDER=mock`.
- **Could not open the database** - run `mvn compile` once so Maven downloads the H2 driver, or set `DB_URL=memory`.
- **"API KEY REQUIRED" squares on the map** - CARTO no longer serves tiles without a key. Request a free one at [carto.com/basemaps/apikey](https://carto.com/basemaps/apikey), put it in `.env` as `CARTO_API_KEY=...` and restart. Until then the app shows OpenStreetMap, or set `MAP_TILES=osm`.
- **The map is grey** - tiles come from CARTO / OpenStreetMap and need internet access. Incidents and units are still drawn.
- **Plan fails with "no drone is ready"** - the units are busy or low on battery; press **Reset fleet** (GUI) or start a new `run` (CLI), which begins with a fresh fleet.
- **Only demo stories show up** - set `NEWS_SOURCES=google,demo` so real news is read first, and run `scan -v` to see why each item was accepted or rejected.
- **Start fresh** - run `reset` (CLI) or press **Clear finished** (GUI), or delete the `data/` folder (the local database, gitignored).
- **An incident is stuck as IN_PROGRESS** (the program was killed mid-mission) - run `reset` to remove it.

## Known Limitations

- The automated tests use the mock AI, so they do not check the quality of the answers of a real model. The map window is
  not covered by automated tests.
- Live Gemini, Ollama, Google News and Telegram access depends on your keys, network and the
  services' current behaviour; Google may change how its article links work, in which case the AI
  reads the headline and short description only. The offline demo mode is the dependable path.
- The simulation is deliberately simple: straight-line flight and walking, no wind or terrain, one
  search pattern per mission. Robodogs always walk circles from drop-off points along the south edge
  of the square; the operator chooses how many, not where.
