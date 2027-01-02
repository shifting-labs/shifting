"""Keep shared inputs covered when selecting pull request checks."""

import io
import json
import subprocess
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch

from ci_jobs import ALL, BACKEND, MAC, checks, pull_request_checks, write_outputs


class TestCiJobs(unittest.TestCase):
    def test_frontend_source_keeps_all_browser_suites_without_packaging(self):
        for path in ("frontend/src/agents/events.ts", "frontend/src/main.ts", "frontend/src/css/agents.css",
                     "frontend/plugins/jira/src/ipc.ts", "frontend/packages/ui/src/Composer.tsx"):
            with self.subTest(path=path):
                self.assertEqual(checks(path), {"frontend"})
        for path in ("frontend/src/updates/delta.ts", "frontend/src/css/fonts/font.woff2",
                     "frontend/plugins/jira/package.json", "frontend/forge.config.ts"):
            with self.subTest(path=path):
                self.assertEqual(checks(path), {"frontend", "package"})

    def test_a_mac_runs_only_what_linux_cannot_show(self):
        for path in ("frontend/src/ide/entry.tsx", "frontend/src/artifactView.ts", "frontend/src/usedLastBrowser.mac.test.ts"):
            with self.subTest(path=path):
                self.assertEqual(checks(path), {"frontend", "mac"})
        for path in ("frontend/src/ide/runtimeManifest.json", "frontend/package-lock.json"):
            with self.subTest(path=path):
                self.assertEqual(checks(path), {"frontend", "mac", "package"})
        package = "java/io/github/shiftinglabs/shifting/app"
        self.assertEqual(checks(f"backend/app-base/src/test/{package}/process/TestProcess.java"), BACKEND | {"mac"})
        self.assertEqual(checks(f"backend/app-git/src/test/{package}/git/command/TestGitCommandRunner.java"), BACKEND | {"mac"})
        self.assertEqual(checks(f"backend/app-base/src/test/{package}/slack/TestSlack.java"), BACKEND)

    def test_every_source_that_needs_a_mac_still_exists(self):
        root = Path(__file__).resolve().parents[1]
        files = subprocess.check_output(["git", "ls-files"], cwd=root, text=True).splitlines()
        named = {match.group() for match in map(MAC.search, files) if match}
        for part in ("package-lock.json", "forge.dmg", "forge.signing", "artifact", "browserTabs", "ide/", "parts.ts", "taskBrowser/", "electronFixtureLifecycle",
                     "app/git/command/", "app/power/", "app/process/", "app/utils/"):
            with self.subTest(part=part):
                self.assertTrue(any(match.endswith(part) for match in named))

    def test_backend_selects_consumers_and_keeps_shared_builds_broad(self):
        for module in ("app-review", "app-delivery", "app-work"):
            with self.subTest(module=module):
                self.assertEqual(checks(f"backend/{module}/src/test/java/TestFeature.java"), {"services", "app"})
                self.assertEqual(checks(f"backend/{module}/src/main/java/Feature.java"), {"services", "app"})
        self.assertEqual(checks("backend/app/src/test/java/TestApp.java"), {"app"})
        self.assertEqual(checks("backend/app/src/main/resources/agent-skills/example.md"), {"app"})
        self.assertEqual(checks("backend/app-github/src/main/java/Client.java"), BACKEND)
        self.assertEqual(checks("backend/new-module/src/test/java/TestModule.java"), BACKEND)
        self.assertEqual(checks("backend/app-work/pom.xml"), BACKEND | {"package"})
        self.assertEqual(checks("backend/pom.xml"), BACKEND | {"package"})
        self.assertEqual(checks("remote/protocol/pom.xml"), {"base"})
        self.assertEqual(checks("remote/server/src/main/java/Server.java"), {"base"})

    def test_maven_dependencies_cover_their_consumers(self):
        # If a dependency crosses a CI group boundary, changing it must still test the consumer.
        root = Path(__file__).resolve().parents[1]
        backend = root / "backend"
        parent = ET.parse(backend / "pom.xml")
        projects = {}
        for module in parent.findall("{*}modules/{*}module"):
            directory = (backend / module.text).resolve()
            pom = ET.parse(directory / "pom.xml")
            path = directory.relative_to(root).as_posix()
            projects[pom.findtext("{*}artifactId")] = (pom, checks(f"{path}/src/main/java/Example.java"))

        for name, (pom, required) in projects.items():
            for dependency in pom.findall("{*}dependencies/{*}dependency"):
                artifact = dependency.findtext("{*}artifactId")
                if artifact in projects and dependency.findtext("{*}groupId") == parent.findtext("{*}groupId"):
                    with self.subTest(consumer=name, dependency=artifact):
                        self.assertLessEqual(required, projects[artifact][1])

    def test_shared_inputs(self):
        cases = {
            "dev.sh": {"frontend", "scripts"},
            "scripts/prepare-macos-signing.sh": {"frontend", "scripts"},
            "services/jira-auth/broker.mjs": {"scripts"},
            "backend/plugins/jira/src/test/resources/jira/rich-description.md": BACKEND | {"frontend"},
            "remote/protocol/examples/message.json": {"base", "frontend"},
            "website/cloud/index.html": {"base"},
            "apple/Packages/ShiftingSync/Tests/ShiftingSyncTests/Fixtures/pairing-claim.json": {"app"},
            "apple/ShiftingMacHelper/Helper.swift": {"package"},
            "remote/apple/ShiftingRemote/Package.resolved": {"package"},
        }
        for path, jobs in cases.items():
            with self.subTest(path=path):
                self.assertEqual(checks(path), jobs)

    def test_independent_changes_need_no_desktop_jobs(self):
        for path in ("README.md", "docs/design.md", "website/dist/index.html", "apple/Shifting/Work/Work.swift"):
            with self.subTest(path=path):
                self.assertEqual(checks(path), set())

    def test_workflow_and_unrecognized_inputs_run_everything(self):
        for path in (".github/workflows/ci.yml", "scripts/ci_jobs.py", ".nvmrc-new"):
            with self.subTest(path=path):
                self.assertEqual(checks(path), ALL)

    @patch("ci_jobs.subprocess.check_output")
    def test_combines_both_sides_of_moves_and_does_not_split_on_newlines(self, diff):
        diff.return_value = b"frontend/src/old.ts\0backend/app/src/test/new.ts\0docs/line\nbreak.md\0"
        self.assertEqual(pull_request_checks(), {"app", "frontend"})
        self.assertIn("--no-renames", diff.call_args.args[0])
        self.assertIn("-z", diff.call_args.args[0])

    def test_workflow_gets_only_the_requested_matrix_groups(self):
        output = io.StringIO()
        write_outputs(checks("frontend/src/agents/events.ts"), output)
        self.assertEqual(output.getvalue(), "backend=\nfrontend=true\nmac=false\npackage=false\nscripts=false\n")
        output = io.StringIO()
        write_outputs(checks("backend/app-work/src/test/java/Work.java") | checks("website/cloud/index.html"), output)
        fields = dict(line.split("=", 1) for line in output.getvalue().splitlines())
        self.assertCountEqual(json.loads(fields["backend"]), BACKEND)
        self.assertEqual(fields["package"], "false")


if __name__ == "__main__":
    unittest.main()
