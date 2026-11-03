# Usability test kit

A short moderated test of the CRM's main journeys: five tasks, the System Usability Scale (SUS) and a findings template. One session takes about 40 minutes. Five participants usually surface most of the serious problems in a flow.

## Setup

- **Where:** the mock workspace (`VITE_API_MODE=mock npm run dev`, see [frontend setup](setup.md)) needs no AWS and resets on reload, so every participant starts from the same data. Use dev only when the test is about live behaviour (Gmail, Bedrock, sign-in), and say which one you used in the findings.
- **Who:** people who match the users: relationship managers or anyone used to a CRM or banking back office for tasks 1 to 4, and someone with an admin or team-lead background for task 5. Not the developers.
- **Roles:** one facilitator who talks, one note-taker who doesn't. Record the screen only with the participant's written consent; don't record faces.
- **Data:** only the demo data. Participants never type real personal data.

## Facilitator script

1. "We're testing the CRM, not you. There are no wrong answers, and anything that confuses you is useful to us."
2. "Please think aloud: say what you're looking for and what you expect to happen."
3. "I can't help during a task. If you'd give up in real life, tell me and we'll move on."
4. Read each task card aloud, hand it over, and start the clock when they touch the mouse.
5. After each task, ask: "How easy was that, from 1 (very hard) to 7 (very easy)?" (the Single Ease Question).
6. After the last task, hand over the SUS questionnaire, then ask the closing questions.

## Tasks

Each task is written as the participant reads it; the success criteria are for the note-taker only. Stop a task at the time limit and mark it failed.

| # | Signed in as | Task card | Success when | Limit |
| --- | --- | --- | --- | --- |
| 1 | Agent | "A new customer, Mei Ling Wong, born 3 March 1988, wants to open an account. Add her as your client, then record that you checked her identity documents." | The client exists with the right name and date of birth, and her identity review is recorded | 5 min |
| 2 | Agent | "A client emailed to say a card payment was taken twice. Find that request, check what kind of request it is, and send the client a reply." | The dispute case is opened, its category is seen or confirmed, and a reply is sent from the case | 6 min |
| 3 | Agent | "You want card fraud to come before anything else in your queue, then anything due today. Set that up." | Two priority rules are saved in that order, and the Inbox order reflects them | 5 min |
| 4 | Agent | "You promised a client you'd call back next Tuesday about a fixed deposit. Make sure you won't forget, then find where it will remind you." | A note or contact with a remind-me day of next Tuesday is saved, and the participant finds it on Follow-ups or Calendar | 5 min |
| 5 | Admin | "An agent is leaving. Move all their clients to another agent, then find who last changed one of those clients' phone numbers." | The clients are handed over, and the participant finds the audit entry with the phone number before and after | 6 min |

Note for each task: completed (yes, with help, no), time, wrong turns (pages opened or buttons pressed that didn't lead to the goal), errors shown, the ease score, and what they said.

## System Usability Scale

Give this after the last task. Each statement is answered from 1 (strongly disagree) to 5 (strongly agree). Don't change the wording or the order: the alternating positive and negative statements are part of the scale.

1. I think that I would like to use this system frequently.
2. I found the system unnecessarily complex.
3. I thought the system was easy to use.
4. I think that I would need the support of a technical person to be able to use this system.
5. I found the various functions in this system were well integrated.
6. I thought there was too much inconsistency in this system.
7. I would imagine that most people would learn to use this system very quickly.
8. I found the system very cumbersome to use.
9. I felt very confident using the system.
10. I needed to learn a lot of things before I could get going with this system.

**Scoring:** for odd statements, subtract 1 from the answer; for even statements, subtract the answer from 5. Add the ten results and multiply by 2.5, giving 0 to 100. Score each participant, then report the mean and the range. A score of 68 is about average across published studies; above 80 is good. A SUS score is not a percentage, and with five participants treat it as a direction, not a precise measure.

| Participant | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | SUS |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| P1 | | | | | | | | | | | |

## Closing questions

- What was the hardest part, and why?
- Was there anything you expected to find that wasn't there?
- Is there anything you'd worry about doing with a real client's data?

## Findings template

Copy this into a GitHub issue per round. One row per problem, not per participant: merge the same problem seen by several people and count them.

```markdown
## Usability round <n>: <date>, <mock workspace | dev at revision <sha>>

Participants: <count and roles, no names>
SUS: mean <x>, range <min>–<max>

### Task results

| Task | Completed (of 5) | With help | Median time | Median ease (1–7) |
| --- | --- | --- | --- | --- |
| 1 Add a client and record identity review | | | | |
| 2 Answer a dispute email | | | | |
| 3 Set priority rules | | | | |
| 4 Remind me to call back | | | | |
| 5 Hand over clients and check the audit log | | | | |

### Problems

| # | Task | What happened | Seen by (of 5) | Severity | Evidence | Proposed change |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | | | | | Quote or timestamp | |

Severity: 4 blocks the task, 3 major delay or wrong result, 2 minor delay, 1 cosmetic.

### What worked

- <what participants found easy>

### Decisions

| Problem # | Fix now, later or not | Issue |
| --- | --- | --- |
```

Don't put names, emails or recordings in the issue; refer to participants as P1 to P5 and keep consent forms and recordings off the repository.
