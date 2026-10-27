# Saved lake agent eval data

From one `agent-eval` run (Kimi K3, 2 runs of 13 cases) against a local lake built by `local/run.sh`. The client and agent tokens come from that run's random key, so they match no other lake; nothing here identifies anyone.

| File | What it is |
|---|---|
| `agent-answers.jsonl` | Every answer with the queries it ran and their rows. `agent-regrade` re-scores these with the code checks (it needs the same lake). |
| `rubric-judgements.jsonl` | Nova Pro's verdict on each rubric criterion for each answer (`agent-rubric`). |
| `rubric-labels.jsonl` | 70 reference verdicts to check the judge against (`rubric-calibrate`). Written by Claude, not a person (`labeller: claude-reference`): 40 used to reword three criteria (`split: tune`), 30 labelled afterwards without seeing the judge's verdicts (`split: held-out`). |

Judge agreement with these labels: 29 of 30 held out, 38 of 40 on the tuning set after rewording (34 before). The one held-out miss is concision, the criterion judges are known to be lenient on. A person relabelling these and rerunning `rubric-calibrate` turns this into a human check.
