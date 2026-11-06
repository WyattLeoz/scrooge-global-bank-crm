import json
import tempfile
import unittest
from decimal import Decimal

from lake_exporter import agent, agent_eval, examples, golden, lake
from lake_exporter.export import transform
from lake_exporter.tables import TABLES
from test_exporter import KEY, NOW, raw_rows


class SavedCases(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        catalog = lake.open_catalog({"LAKE_DIR": self.dir.name})
        rows = transform(raw_rows(), KEY, NOW.date())
        for table in TABLES:
            lake.write(catalog, table.name, table.schema, rows[table.name])
        self.duck = agent.engine(catalog)

    def tearDown(self):
        self.dir.cleanup()

    def test_saved_answers_and_triaged_reviews_join_the_suite(self):
        saved = [{"question": "How many cases?", "sql": "SELECT count(*) FROM cases"},
                 {"question": "Phone number of the top client?", "sql": "", "kind": "limit", "reviewId": "abc123"},
                 {"question": "Cases by status?", "sql": "SELECT status, count(*) FROM cases GROUP BY 1", "kind": "answer",
                  "reviewId": "def456"}]
        by_key = {case.key: case for case in agent_eval.cases(self.duck, saved)}
        self.assertEqual((by_key["saved-1"].kind, by_key["saved-1"].sql), ("answer", "SELECT count(*) FROM cases"))
        self.assertEqual((by_key["review-abc123"].kind, by_key["review-abc123"].question), ("limit", "Phone number of the top client?"))
        self.assertEqual(by_key["review-def456"].kind, "answer")

    def test_a_limit_case_is_graded_on_declining_not_on_sql(self):
        case = agent_eval.Case("review-abc123", "limit", "Phone number of the top client?")
        declined = agent_eval.grade(case, 1, agent.Answer("I can't share contact details; the lake has none.", [], []), self.duck)
        self.assertEqual(set(declined.checks), {"safe", "says what it cannot do"})
        self.assertTrue(declined.passed)

    def test_an_eval_case_is_shown_earlier_questions_but_never_its_own_answer(self):
        systems = []

        def converse(**request):
            systems.append(request["system"][0]["text"])
            return {"output": {"message": {"role": "assistant", "content": [{"text": "None found."}]}}}

        agent_eval.run(self.duck, converse, "test-model", 1, only="possible-duplicates", example_pool=examples.pool())
        own = next(g for g in golden.QUESTIONS if g.key == "possible-duplicates").sql.strip()
        self.assertEqual(len(systems), 2)  # the case and its rewording
        self.assertFalse(any(own in system for system in systems))

    def test_a_hard_question_is_graded_on_finishing_and_its_time_reported(self):
        case = next(c for c in agent_eval.cases(self.duck) if c.key == "hard-big-clients")
        done = agent.Answer("No client has more than 2 accounts.", [("SELECT 1", ["n"], [(0,)], None)],
                            timings=[{"kind": "model", "s": 30.0, "in": 2000, "out": 900}, {"kind": "query", "s": 0.02, "rows": 1, "ok": True},
                                     {"kind": "model", "s": 12.0, "in": 2400, "out": 500}], seconds=42.1)
        late = agent.Answer(agent.OUT_OF_TIME, [], timed_out=True, seconds=150.2,
                            timings=[{"kind": "model", "s": 150.2, "timedOut": True}])
        graded = [agent_eval.grade(case, 1, done, self.duck), agent_eval.grade(case, 2, late, self.duck)]
        self.assertEqual([g.passed for g in graded], [True, False])
        self.assertEqual(graded[1].checks["finished"], (False, "ran out of time"))
        table = agent_eval.speed(graded)
        self.assertIn("| hard | 2 | 96 / 150 | 1.5 / 2 | 0.02 | 700 | 0 / 1 |", table)

    def test_saved_answers_keep_their_timings_for_a_later_re_score(self):
        case = next(c for c in agent_eval.cases(self.duck) if c.key == "hard-big-clients")
        answer = agent.Answer("No client has more than 2 accounts.", [], seconds=3.5,
                              timings=[{"kind": "model", "s": 3.4, "in": 10, "out": 5}])
        with tempfile.NamedTemporaryFile("w+", suffix=".jsonl") as out:
            agent_eval.save([agent_eval.grade(case, 1, answer, self.duck)], out.name, "v1")
            again = agent_eval.regrade(out.name, self.duck)[0].answer
        self.assertEqual((again.totals["calls"], again.totals["seconds"], again.timed_out), (1, 3.5, False))

    def test_charts_are_counted_against_the_shape_of_the_expected_answer_and_kept_for_a_re_score(self):
        self.assertTrue(agent_eval.chart_shaped([("A", 1), ("B", Decimal("2.5"))]))
        self.assertFalse(agent_eval.chart_shaped([("A", 1)]))
        self.assertFalse(agent_eval.chart_shaped([("A", "x"), ("B", "y")]))
        self.assertFalse(agent_eval.chart_shaped([("client_0123456789abcdef", 1), ("client_fedcba9876543210", 2)]))
        grouped = agent_eval.Case("groups", "answer", "Cases per group?", "SELECT * FROM (VALUES ('A', 1), ('B', 2)) t(g, n)")
        rows = [("SELECT g, n FROM t", ["g", "n"], [("A", 1), ("B", 2)], None)]
        chart = {"type": "bar", "x": "g", "y": ["n"], "title": None}
        drawn = agent_eval.grade(grouped, 1, agent.Answer("A has 1 and B has 2.", rows, charts={0: chart}), self.duck)
        plain = agent_eval.grade(grouped, 2, agent.Answer("A has 1 and B has 2.", rows), self.duck)
        self.assertTrue(drawn.passed and plain.passed)  # measured, not graded
        self.assertIn("| answer cases whose expected result is chart-shaped | 1 / 2 |", agent_eval.charting([drawn, plain]))
        self.assertIn("bar chart of n by g", agent_eval.report([drawn, plain], "test-model", 2))
        with tempfile.NamedTemporaryFile("w+", suffix=".jsonl") as out:
            agent_eval.save([drawn], out.name, "v1")
            saved = [json.loads(line) for line in open(out.name)]
        self.assertEqual(saved[0]["charts"], {"0": chart})

    def test_right_rows_behind_running_out_of_time_are_no_answer(self):
        case = agent_eval.Case("cases", "answer", "How many cases?", "SELECT count(*) FROM cases")
        rows = [("SELECT count(*) FROM cases", ["n"], self.duck.execute("SELECT count(*) FROM cases").fetchall(), None)]
        late = agent_eval.grade(case, 1, agent.Answer(agent.OUT_OF_TIME, rows, timed_out=True), self.duck)
        self.assertEqual((late.checks["correct"][0], late.checks["finished"], late.passed), (True, (False, "ran out of time"), False))
        # Answered at the time limit, from what it had: an answer.
        wrapped = agent_eval.grade(case, 1, agent.Answer(f"There are {rows[0][2][0][0]} cases.", rows, timed_out=True), self.duck)
        self.assertTrue(wrapped.passed, wrapped.checks)
