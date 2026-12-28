import subprocess
import unittest

from require_published import require_published
from test_require_ci import CiRepositoryTest, git


def release(tag, draft):
    """A release as GitHub's API returns it, reduced to the fields that matter here."""
    return {"tag_name": tag, "draft": draft}


class RequirePublishedTest(CiRepositoryTest):
    def setUp(self):
        super().setUp()
        git("tag", "v1.0.0")
        git("tag", "v1.1.0")

    def test_accepts_published_releases(self):
        require_published(lambda: [release("v1.1.0", False), release("v1.0.0", False)])

    def test_accepts_the_draft_of_a_release_that_was_never_pushed(self):
        require_published(lambda: [release("v1.2.0", True), release("v1.1.0", False)])

    def test_names_a_draft_whose_tag_was_pushed(self):
        with self.assertRaisesRegex(SystemExit, "v1.1.0 .*still a draft.*Publish"):
            require_published(lambda: [release("v1.1.0", True), release("v1.0.0", False)])

    def test_ignores_a_draft_left_over_beside_the_published_release(self):
        require_published(lambda: [release("v1.1.0", True), release("v1.1.0", False)])

    def test_stops_when_github_does_not_answer(self):
        def fail():
            raise subprocess.CalledProcessError(1, "gh")

        with self.assertRaisesRegex(SystemExit, "GitHub did not answer"):
            require_published(fail)


if __name__ == "__main__":
    unittest.main()
