import contextlib
import pathlib
import subprocess
import tempfile
import unittest

from require_ci import ignored_by_ci, require_ci

REPOSITORY = pathlib.Path(__file__).resolve().parent.parent

CI = 'on:\n  pull_request:\n  push:\n    paths-ignore: ["docs/**", "*.md"]\n'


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


class CiRepositoryTest(unittest.TestCase):
    """Runs in a new repository that holds only ci.yml."""

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = pathlib.Path(directory.name)
        self.enterContext(contextlib.chdir(self.root))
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


class RequireCiTest(CiRepositoryTest):
    def check(self, *answers, wait=False):
        """Each answer is what GitHub returns to one request, newest run first. None is a failed one."""
        answers = list(answers)

        def fetch_runs():
            answer = answers.pop(0) if len(answers) > 1 else answers[0]
            if answer is None:
                raise subprocess.CalledProcessError(1, "gh")
            return answer

        require_ci(fetch_runs, wait, lambda _: None)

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

    def test_stops_when_ci_does_not_have_exactly_one_list(self):
        for text in (CI.replace("paths-ignore", "paths"), CI + CI):
            code = self.commit(".github/workflows/ci.yml", text)
            self.assert_stops("exactly one", [run(code, "success")])

    def test_survives_a_failed_request_but_not_a_lasting_failure(self):
        self.check(None, [run(self.code, "success")])
        self.assert_stops("GitHub did not answer", None)

    def test_stops_waiting_for_a_run_that_never_ends(self):
        self.assert_stops("still running", [run(self.code, None)], wait=True)


class RealWorkflowTest(unittest.TestCase):
    def test_reads_the_list_from_the_real_workflow(self):
        with contextlib.chdir(REPOSITORY):
            self.assertIn("*.md", ignored_by_ci())


if __name__ == "__main__":
    unittest.main()
