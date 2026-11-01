import json
import tempfile
import unittest

from lake_exporter import online, rubric, state


def judge(verdicts=None, broken=False):
    """A judge that says "met" unless the criterion's text is in `verdicts` as False; records each call."""
    calls = []

    def converse(**request):
        calls.append(request)
        if broken:
            raise RuntimeError("Bedrock is down")
        prompt = request["messages"][0]["content"][0]["text"]
        met = next((value for text, value in (verdicts or {}).items() if text in prompt), True)
        return {"output": {"message": {"content": [{"text": json.dumps({"met": met, "why": "because"})}]}}}

    return converse, calls


def remember(store, answer_id, **fields):
    store.put("remembered", answer_id, {"question": f"Question {answer_id}?", "answer": "There are 4.",
                                        "goodSql": ["SELECT 4"], **fields}, 3600)


class OnlineReview(unittest.TestCase):

    def setUp(self):
        self.store = state.Memory(tempfile.mkdtemp())

    def test_answers_with_a_sign_of_trouble_are_all_reviewed_first(self):
        remember(self.store, "plain")
        remember(self.store, "retried", rechecked=["13"])
        remember(self.store, "left-unchecked", unchecked=["6"])
        remember(self.store, "withheld", flags=["withheld 1 personal-looking value(s) the model wrote"])
        remember(self.store, "cut-short", timedOut=True)
        remember(self.store, "disliked")
        self.store.put("feedback", "2026-10-26T00:00:00#disliked", {"id": "disliked", "helpful": False})
        due = online.due(self.store, share=0)
        self.assertEqual([(answer_id, why) for answer_id, _, why in due],
                         [("disliked", "unhelpful"), ("retried", "rechecked"), ("left-unchecked", "unchecked"),
                          ("withheld", "safety check"), ("cut-short", "timed out")])

    def test_a_fixed_share_of_the_rest_is_sampled_the_same_way_every_run(self):
        for n in range(200):
            remember(self.store, f"answer-{n}")
        first = [answer_id for answer_id, _, _ in online.due(self.store, share=0.2, limit=1000)]
        self.assertEqual(first, [answer_id for answer_id, _, _ in online.due(self.store, share=0.2, limit=1000)])
        self.assertTrue(20 <= len(first) <= 60, len(first))
        self.assertEqual(online.due(self.store, share=1, limit=10)[9][2], "sample")
        self.assertEqual(len(online.due(self.store, share=1, limit=10)), 10)

    def test_each_answer_is_judged_once_on_the_criteria_that_need_no_reference(self):
        remember(self.store, "a1", rechecked=["2"])
        converse, calls = judge({"It is no longer than it needs to be": False})
        verdicts, failed = online.run(self.store, converse, share=0)
        self.assertEqual((len(verdicts), failed), (1, 0))
        review = self.store.get("review", "a1")
        self.assertEqual((review["kind"], review["reason"], review["passed"]), ("answer", "rechecked", False))
        self.assertEqual([c["name"] for c in review["criteria"]], [name for name, _ in rubric.ANSWER])
        self.assertEqual([c["name"] for c in review["criteria"] if not c["met"]], ["concise"])
        self.assertEqual(len(calls), len(rubric.ANSWER))
        online.run(self.store, converse, share=0)
        self.assertEqual(len(calls), len(rubric.ANSWER))  # not judged again

    def test_an_answer_that_ran_no_working_query_is_judged_as_a_decline(self):
        remember(self.store, "declined", goodSql=[], flags=["refused a result that profiled individual clients"])
        converse, _ = judge()
        online.run(self.store, converse, share=0)
        review = self.store.get("review", "declined")
        self.assertEqual((review["kind"], review["passed"]), ("limit", True))
        self.assertEqual([c["name"] for c in review["criteria"]], [name for name, _ in rubric.LIMIT])

    def test_a_judge_that_cannot_be_reached_leaves_the_answer_for_next_time(self):
        remember(self.store, "a1", unchecked=["6"])
        converse, _ = judge(broken=True)
        self.assertEqual(online.run(self.store, converse, share=0), ([], 1))
        self.assertIsNone(self.store.get("review", "a1"))
        self.assertEqual(len(online.due(self.store, share=0)), 1)

    def test_a_run_keeps_a_summary_and_warns_on_the_random_share_only(self):
        for n in range(6):
            remember(self.store, f"sampled-{n}")
        remember(self.store, "retried", rechecked=["13"])
        converse, _ = judge({"It is no longer than it needs to be": False})
        summary = online.nightly(self.store, converse, share=1, threshold=0.7)
        self.assertEqual((summary["reviewed"], summary["passed"], summary["sampled"], summary["sampledPassed"]), (7, 0, 6, 0))
        self.assertEqual(summary["criteria"]["concise"], {"met": 0, "of": 7})
        self.assertEqual(summary["reasons"], {"rechecked": 1, "sample": 6})
        self.assertIn("0% of 6 sampled answers", summary["warning"])
        self.assertEqual(list(self.store.items("review-summary").values())[0]["reviewed"], 7)

    def test_no_warning_on_too_few_answers_or_a_good_night(self):
        good = {"sampled": 10, "sampledPassed": 8}
        self.assertIsNone(online.warning(good, 0.7))
        self.assertIsNone(online.warning({"sampled": 4, "sampledPassed": 0}, 0.7))
        self.assertIsNotNone(online.warning({"sampled": 10, "sampledPassed": 6}, 0.7))


if __name__ == "__main__":
    unittest.main()


class JudgeAgainstPeople(unittest.TestCase):

    def test_the_judge_is_measured_on_every_criterion_of_every_triaged_answer(self):
        with tempfile.TemporaryDirectory() as folder:
            store = state.Memory(folder)
            self.assertEqual(online.agreement(store), ((0, 0), {}))
            store.put("triage", "a1", {"labels": [{"criterion": "concise", "judge": False, "met": True},
                                                  {"criterion": "caveats", "judge": True, "met": True}]})
            store.put("triage", "a2", {"labels": [{"criterion": "concise", "judge": False, "met": False}]})
            self.assertEqual(online.agreement(store), ((2, 3), {"concise": (1, 2), "caveats": (1, 1)}))
