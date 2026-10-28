import tempfile
import unittest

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
