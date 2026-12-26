import pathlib
import unittest

from ci_scope import has_code
from test_require_ci import CiRepositoryTest, git


class CiScopeTest(CiRepositoryTest):
    def merge(self, *names):
        """Merges a branch that changes these files."""
        git("checkout", "-q", "-b", "change")
        for name in names:
            self.commit(name)
        self.merge_current_branch()

    def merge_current_branch(self):
        """Merges the branch into the one before it, as GitHub does to test a PR."""
        git("checkout", "-q", "-")
        self.commit("app/changed-on-main.kt")
        git("merge", "-q", "--no-ff", "-m", "merge", "change")

    def test_a_pr_with_only_ignored_files_has_no_code(self):
        self.merge("docs/deep/page.txt", "README.md")
        self.assertFalse(has_code("pull_request"))

    def test_a_pr_with_any_other_file_has_code(self):
        self.merge("README.md", "app/notes.md")
        self.assertTrue(has_code("pull_request"))

    def test_moving_code_into_an_ignored_folder_counts_as_code(self):
        self.commit("app/tool.py")
        git("checkout", "-q", "-b", "change")
        pathlib.Path("docs").mkdir()
        git("mv", "app/tool.py", "docs/tool.py")
        git("commit", "-q", "-m", "move")
        self.merge_current_branch()
        self.assertTrue(has_code("pull_request"))

    def test_a_push_always_has_code(self):
        self.merge("README.md")
        self.assertTrue(has_code("push"))

    def test_has_code_when_the_target_branch_is_unknown(self):
        self.assertTrue(has_code("pull_request"))


if __name__ == "__main__":
    unittest.main()
