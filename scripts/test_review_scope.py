import unittest

from review_scope import last_reviewed, scope

OLD = "a" * 40
NEW = "b" * 40


def comment(body, login="github-actions[bot]"):
    return {"body": body, "user": {"login": login}}


class LastReviewedTest(unittest.TestCase):
    def test_no_review_yet(self):
        self.assertIsNone(last_reviewed([comment("Looks good", login="someone")]))

    def test_the_newest_review_counts(self):
        comments = [comment(f"# Review of {OLD}\n\nText"), comment(f"# Review of {NEW}\n\nText")]
        self.assertEqual(NEW, last_reviewed(comments))

    def test_an_incomplete_review_does_not_count(self):
        comments = [comment(f"# Review of {OLD}\n\nText"), comment(f"# Incomplete review of {NEW}\n\nText")]
        self.assertEqual(OLD, last_reviewed(comments))

    def test_a_comment_by_someone_else_does_not_count(self):
        self.assertIsNone(last_reviewed([comment(f"# Review of {NEW}\n\nText", login="someone")]))


class ScopeTest(unittest.TestCase):
    def test_the_first_review_covers_the_whole_pr(self):
        self.assertIn("whole diff", scope(None, lambda commit: True))

    def test_a_later_review_covers_the_changes_since_the_last_one(self):
        self.assertIn(f"git diff {OLD}..HEAD", scope(OLD, lambda commit: True))

    def test_without_changes_or_after_a_rebase_the_whole_pr_is_reviewed_again(self):
        self.assertIn("whole diff", scope(OLD, lambda commit: False))


if __name__ == "__main__":
    unittest.main()
