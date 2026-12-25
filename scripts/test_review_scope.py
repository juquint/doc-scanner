import contextlib
import pathlib
import subprocess
import tempfile
import unittest

from review_scope import last_reviewed, outputs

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


class OutputsTest(unittest.TestCase):
    """Runs in a repository of its own with a base commit and one commit of the PR."""

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.enterContext(contextlib.chdir(directory.name))
        self.git("init", "--quiet")
        self.base = self.commit("base")
        self.reviewed = self.commit("change")

    def git(self, *arguments):
        identity = ["-c", "user.name=Test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false"]
        return subprocess.run(["git", *identity, *arguments], check=True, stdout=subprocess.PIPE, text=True).stdout.strip()

    def commit(self, content):
        pathlib.Path("file.txt").write_text(content)
        self.git("add", "file.txt")
        self.git("commit", "--quiet", "-m", content)
        return self.git("rev-parse", "HEAD")

    def assert_whole_pr(self, result):
        self.assertEqual(self.base, result["fixed_point"])
        self.assertEqual(f"git diff {self.base}...HEAD", result["diff"])

    def test_the_first_review_covers_the_whole_pr(self):
        result = outputs(self.base, None)
        self.assert_whole_pr(result)
        self.assertIn("first review", result["scope"])

    def test_a_later_review_covers_only_the_changes_since_the_last_one(self):
        self.commit("fix")
        result = outputs(self.base, self.reviewed)
        self.assertEqual(self.reviewed, result["fixed_point"])
        self.assertEqual(f"git diff {self.reviewed}..HEAD", result["diff"])
        self.assertIn(f"git log {self.reviewed}..HEAD --not {self.base}", result["scope"])

    def test_without_changes_the_whole_pr_is_reviewed_again(self):
        result = outputs(self.base, self.reviewed)
        self.assert_whole_pr(result)
        self.assertNotIn("first review", result["scope"])

    def test_after_a_rebase_the_whole_pr_is_reviewed_again(self):
        self.git("reset", "--quiet", "--hard", self.base)
        self.commit("rebased")
        self.assert_whole_pr(outputs(self.base, self.reviewed))

    def test_a_commit_that_is_gone_counts_as_a_rebase(self):
        self.assert_whole_pr(outputs(self.base, OLD))


if __name__ == "__main__":
    unittest.main()
