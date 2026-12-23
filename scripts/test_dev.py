"""Exercise the dev launcher with fake build, backend, and frontend commands."""

import os
from pathlib import Path
import signal
import subprocess
import tempfile
import time
import unittest


class TestDevLauncher(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix="shifting-dev-test-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        (self.root / "bin").mkdir()
        (self.root / "frontend/node_modules").mkdir(parents=True)
        (self.root / "backend/app/target").mkdir(parents=True)
        (self.root / "backend/app/target/shifting-backend.jar").touch()
        source = Path(__file__).resolve().parents[1] / "dev.sh"
        # Keep the real launcher, but put its session token in the test directory and let it find the JDK there.
        (self.root / "dev.sh").write_text(source.read_text().replace(
            'SESSION_DIRECTORY="$HOME/Library/Application Support/Shifting"',
            'SESSION_DIRECTORY="$SHIFTING_TEST_ROOT/data"',
        ).replace("/usr/libexec/java_home", "java_home"))
        self.env = {
            **os.environ,
            "PATH": f"{self.root / 'bin'}:{os.environ['PATH']}",
            "SHIFTING_TEST_ROOT": str(self.root),
            "SHIFTING_DESKTOP_SESSION_TOKEN": "dev-launcher-test",
        }
        self.command("node", "exit 0")
        self.command("java_home", 'echo "$SHIFTING_TEST_ROOT/jdk"')
        self.jdk("25.0.5.1")
        self.command("mvn", '''
echo $$ > "$SHIFTING_TEST_ROOT/build.pid"
sleep "${SHIFTING_TEST_BUILD_DELAY:-0}"
exit "${SHIFTING_TEST_BUILD_STATUS:-0}"
''')
        self.command("java", '''
printf '%s\n' "$@" > "$SHIFTING_TEST_ROOT/java.args"
echo 19527 > "$SHIFTING_BACKEND_PORT_FILE"
echo "test backend started"
exec sleep 120
''', "jdk/bin")
        self.command("curl", "echo Shifting-backend ok")
        self.command("npm", "echo 'test frontend started'")

    def command(self, name, body, folder="bin"):
        path = self.root / folder / name
        path.write_text(f"#!/bin/bash\n{body}\n")
        path.chmod(0o755)

    def jdk(self, version):
        (self.root / "jdk/bin").mkdir(parents=True, exist_ok=True)
        (self.root / "jdk/release").write_text(f'IMPLEMENTOR="Test"\nJAVA_VERSION="{version}"\n')

    def start(self, *arguments, **overrides):
        process = subprocess.Popen(
            ["bash", str(self.root / "dev.sh"), *arguments],
            env={**self.env, **overrides},
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            start_new_session=True,
        )
        self.addCleanup(self.stop, process)
        return process

    @staticmethod
    def stop(process):
        if process.poll() is None:
            process.terminate()
            process.communicate(timeout=15)

    def test_build_longer_than_readiness_timeout(self):
        launcher = self.root / "dev.sh"
        before, function, readiness = launcher.read_text().partition("wait_for_backend() {")
        self.assertEqual(readiness.count("SECONDS + 60"), 1)
        # Keep the build longer than readiness allows without waiting a minute.
        launcher.write_text(before + function + readiness.replace("SECONDS + 60", "SECONDS + 2"))
        process = self.start(SHIFTING_TEST_BUILD_DELAY="3")
        output, _ = process.communicate(timeout=15)
        self.assertEqual(process.returncode, 0, output)
        self.assertIn("[dev] backend ready at http://127.0.0.1:19527", output)
        self.assertIn("test frontend started", output)

    def test_failed_build_does_not_start_backend(self):
        process = self.start(SHIFTING_TEST_BUILD_STATUS="1")
        output, _ = process.communicate(timeout=15)
        self.assertEqual(process.returncode, 1, output)
        self.assertIn("[dev] error: backend build failed", output)
        self.assertNotIn("test backend started", output)
        self.assertNotIn("test frontend started", output)

    def test_a_jdk_that_accepts_broken_certificates_is_named(self):
        for version, old in (("25", True), ("25.0.1", True), ("25.0.5", True), ("25.0.5.1", False), ("25.0.10", False)):
            with self.subTest(version):
                self.jdk(version)
                output, _ = self.start().communicate(timeout=15)
                self.assertIn("test backend started", output)
                self.assertEqual(f"[dev] warning: JDK {version} still accepts" in output, old, output)

    def test_without_a_jdk_25_nothing_is_built(self):
        self.command("java_home", "exit 1")
        process = self.start()
        output, _ = process.communicate(timeout=15)
        self.assertEqual(process.returncode, 1, output)
        self.assertIn("[dev] error: no JDK 25 found", output)
        self.assertFalse((self.root / "build.pid").exists())

    def test_reset_is_forwarded_to_java_without_touching_the_database(self):
        data = self.root / "data"
        data.mkdir()
        database = data / "shifting-fixture.db"
        database.write_text("fixture database")

        process = self.start("--reset-data")
        output, _ = process.communicate(timeout=15)

        self.assertEqual(process.returncode, 0, output)
        self.assertIn("-Dshifting.dev.reset-data=true", (self.root / "java.args").read_text().splitlines())
        self.assertEqual(database.read_text(), "fixture database")

    def test_interrupt_stops_build(self):
        process = self.start(SHIFTING_TEST_BUILD_DELAY="120")
        pid_file = self.root / "build.pid"
        deadline = time.monotonic() + 10
        while not pid_file.exists() and time.monotonic() < deadline:
            time.sleep(0.05)
        self.assertTrue(pid_file.exists(), "Maven did not start")
        build_pid = int(pid_file.read_text())
        process.send_signal(signal.SIGINT)
        output, _ = process.communicate(timeout=15)
        self.assertEqual(process.returncode, 130, output)
        self.assertNotIn("test backend started", output)
        with self.assertRaises(ProcessLookupError):
            os.kill(build_pid, 0)

    def test_backend_gets_time_to_stop(self):
        self.command("java", '''
trap 'for tick in {1..70}; do sleep 0.1; done; touch "$SHIFTING_TEST_ROOT/stopped"; exit' TERM
echo 19527 > "$SHIFTING_BACKEND_PORT_FILE"
sleep 120 & wait
''', "jdk/bin")
        process = self.start()
        output, _ = process.communicate(timeout=30)
        self.assertEqual(process.returncode, 0, output)
        self.assertTrue((self.root / "stopped").exists(), output)

    def test_second_interrupt_ends_a_stuck_backend(self):
        self.command("java", '''
trap '' TERM
echo $$ > "$SHIFTING_TEST_ROOT/java.pid"
echo 19527 > "$SHIFTING_BACKEND_PORT_FILE"
exec sleep 30
''', "jdk/bin")
        process = self.start()
        with process.stdout as lines:
            for line in lines:
                if "shutting down" in line:
                    break
            interrupted = time.monotonic()
            # As a terminal does, to the script and the command it waits for.
            os.killpg(process.pid, signal.SIGINT)
            output = lines.read()
        self.assertLess(time.monotonic() - interrupted, 10)
        self.assertIn("did not honour SIGTERM", output)
        process.wait(timeout=5)
        with self.assertRaises(ProcessLookupError):
            os.kill(int((self.root / "java.pid").read_text()), 0)


if __name__ == "__main__":
    unittest.main()
