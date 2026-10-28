import unittest

from lake_exporter import examples, golden

DUPLICATES = next(g for g in golden.QUESTIONS if g.key == "possible-duplicates")
CLOSE_TIMES = next(g for g in golden.QUESTIONS if g.key == "close-times")


class SimilarQuestions(unittest.TestCase):

    def test_a_rewording_finds_the_question_it_rewords(self):
        found = examples.similar("any clients double charged? same amount withdrawn twice, 10 mins apart", examples.pool())
        self.assertEqual(found[0], (DUPLICATES.question, DUPLICATES.sql.strip()))
        # close and closed, category and categories meet
        self.assertEqual(examples.similar("how long do we take to close cases? by category", examples.pool())[0][0],
                         CLOSE_TIMES.question)

    def test_questions_that_only_share_a_word_or_two_of_the_domain_stay_apart(self):
        self.assertEqual(examples.similar("Which merchants are most of the disputed transactions with?", examples.pool()), [])
        self.assertEqual(examples.similar("How many cases are there?", examples.pool()), [])

    def test_never_the_question_itself_nor_an_example_holding_the_expected_sql(self):
        pool = examples.pool()
        self.assertNotIn(DUPLICATES.question, [q for q, _ in examples.similar(DUPLICATES.question, pool)])
        reworded = "any clients double charged? same amount withdrawn twice, 10 mins apart"
        self.assertEqual(examples.similar(reworded, pool, exclude_sql="  " + DUPLICATES.sql.replace("\n", " \n ")), [])

    def test_saved_tests_join_the_pool_but_declines_and_empty_sql_do_not(self):
        saved = [{"question": "Open disputes per agent this week", "sql": "SELECT agent, count(*) FROM cases GROUP BY 1"},
                 {"question": "Phone number of the top client?", "sql": "", "kind": "limit"},
                 {"question": "Open disputes per agent today", "sql": " "}]
        pool = examples.pool(saved)
        self.assertEqual(len(pool), len(golden.QUESTIONS) + 1)
        self.assertEqual(examples.similar("open disputes per agent this month", pool)[0][0], "Open disputes per agent this week")

    def test_the_same_sql_saved_twice_is_shown_once_and_at_most_three_in_all(self):
        pool = [{"question": f"open disputes per agent {n}", "sql": "SELECT 1" if n < 2 else f"SELECT {n}"} for n in range(6)]
        found = examples.similar("open disputes per agent", pool)
        self.assertEqual(len(found), 3)
        self.assertEqual(len({sql for _, sql in found}), 3)
