import contextlib
import pathlib
import subprocess
import tempfile
import unittest

from require_ci import require_ci

CI = 'on:\n  pull_request:\n    paths-ignore: ["docs/**", "*.md"]\n  push:\n    paths-ignore: ["docs/**", "*.md"]\n'


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout.strip()


def run(commit, conclusion):
    """A run as GitHub's API returns it, reduced to the fields that matter here."""
    return {
        "head_sha": commit,
        "status": "completed" if conclusion else "in_progress",
        "conclusion": conclusion,
        "html_url": "https://github.com/o/r/actions/runs/1",
    }


class RequireCiTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.enterContext(contextlib.chdir(directory.name))
        git("init", "-q")
        git("config", "user.name", "Test")
        git("config", "user.email", "test@example.com")
        git("config", "commit.gpgsign", "false")
        self.code = self.commit(".github/workflows/ci.yml", CI)

    def commit(self, name, text="changed"):
        path = pathlib.Path(name)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        git("add", "-A")
        git("commit", "-q", "-m", name)
        return git("rev-parse", "HEAD")

    def check(self, *answers, wait=False):
        """Each answer is what GitHub returns to one request, newest run first."""
        answers = list(answers)
        require_ci(lambda: answers.pop(0) if len(answers) > 1 else answers[0], wait, lambda _: None)

    def assert_stops(self, message, *answers, wait=False):
        with self.assertRaisesRegex(SystemExit, message):
            self.check(*answers, wait=wait)

    def test_accepts_a_passed_run_of_the_same_commit(self):
        self.check([run(self.code, "success")])

    def test_accepts_the_run_before_changes_that_ci_ignores(self):
        self.commit("docs/deep/page.txt")
        self.commit("CHANGELOG.md")
        self.check([run(self.code, "success")])

    def test_stops_when_code_changed_since_the_last_run(self):
        self.commit("app/notes.md")
        self.assert_stops("has not run", [run(self.code, "success")])

    def test_stops_when_the_latest_run_failed(self):
        older = self.code
        latest = self.commit("README.md")
        self.assert_stops("did not pass", [run(latest, "failure"), run(older, "success")])

    def test_ignores_runs_of_commits_that_are_not_checked_out(self):
        self.check([run("0" * 40, "failure"), run(self.code, "success")])

    def test_finds_a_run_that_github_creates_a_moment_later(self):
        self.check([], [run(self.code, "success")])

    def test_waits_for_the_result_only_when_asked(self):
        running, failed = [run(self.code, None)], [run(self.code, "failure")]
        self.check(running, failed)
        self.assert_stops("did not pass", running, failed, wait=True)
        self.check(running, [run(self.code, "success")], wait=True)

    def test_stops_when_the_two_lists_in_ci_differ(self):
        code = self.commit(".github/workflows/ci.yml", CI.replace('"docs/**", ', "", 1))
        self.assert_stops("same one-line", [run(code, "success")])


if __name__ == "__main__":
    unittest.main()
