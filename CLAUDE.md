# FleetOps – working notes for Claude Code

## Context
- FleetOps is my EECS 3311 final project: a Java 21 / Maven agent that verifies incident reports, plans a rescue mission with AI (Gemini), simulates it and writes a debrief.
- I'm doing Stage 3: KUMA agent evaluation. My professor confirmed Claude Code is allowed instead of Codex.
- Instructions: ../Stage3-Instruction/Stage3-Instruction.pdf
- KUMA template: ../Stage3-Instruction/course-demo (READ-ME-FIRST.txt, KUMA-Guide.pdf, java-example/)
- Use pdftotext to read the PDFs.

## How I want to work
- Explain and plan first. Don't write or change code until I say so.
- Only build what I ask for. No extra features.
- Never commit or push. I make all commits myself; suggest a conventional-commit message (feat:, fix:, test:, docs:) when a change is done.
- Text the user sees should be plain and non-technical.
- The README reads as a normal GitHub project: no mention of the course.

## Secrets
- Never read, print or copy the values in .env, or any API key. Refer to keys only by variable name (LLM_API_KEY, KUMA_API_KEY).

## KUMA rules (from the guide)
- `java -jar my-agent.jar --eval-session`: one JSON line in, one JSON line out per input, same id.
- stdout carries only those JSON lines; all logs and diagnostics go to stderr.
- One session per Case: state is kept across all inputs until EOF, then closed cleanly. Exit nonzero on agent failure.
- Each input must finish within 120 seconds.
- In Docker: Java 21 image, DB_URL=memory, AI settings passed with -e (LLM_PROVIDER, LLM_API_KEY, LLM_MODEL, LLM_FALLBACK_MODELS).
- Never claim telemetry export succeeded unless it was checked.

## Build and run
- Build: mvn clean package → target/fleetops.jar
- Offline AI for quick checks: LLM_PROVIDER=mock
