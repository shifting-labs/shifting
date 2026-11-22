from contextlib import closing
import json
import logging
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest import mock

from streamlit import config
from streamlit.testing.v1 import AppTest

import dashboard
import replays

PAGE = Path(__file__).with_name("pages") / "Replays.py"
# As in test_dashboard: outside a running page Streamlit warns on every start that there is no page.
logging.getLogger("streamlit.runtime.scriptrunner_utils.script_run_context").addFilter(lambda record: "missing ScriptRunContext" not in record.getMessage())

COMMENTS = [{"id": "c1", "author": "maintainer", "path": "src/Main.java", "side": "RIGHT", "line": 12, "startLine": None, "onReplayedHead": True,
             "body": "Please check the null case.", "url": "https://github.com/owner/repo/pull/7#discussion_r1", "at": "2026-11-01T00:00:00Z"},
            {"id": "c2", "author": "maintainer", "path": "src/Main.java", "side": "RIGHT", "line": 40, "startLine": None, "onReplayedHead": True,
             "body": "Rename this.", "url": "https://github.com/owner/repo/pull/7#discussion_r2", "at": "2026-11-01T00:00:00Z"}]
STORED = {"replays": [
    {"id": "replay-2", "number": 7, "title": "Add a cache", "url": "https://github.com/owner/repo/pull/7", "comments": COMMENTS, "marks": {},
     "sides": [{"memory": True, "reviewId": "review-3"}], "createdAt": "2026-11-03T00:00:00Z"},
    {"id": "replay-1", "number": 7, "title": "Add a cache", "url": "https://github.com/owner/repo/pull/7", "comments": COMMENTS, "marks": {"c2:without": True},
     "sides": [{"memory": True, "reviewId": "review-1"}, {"memory": False, "reviewId": "review-2"}], "createdAt": "2026-11-02T00:00:00Z"}]}


def steps(*selected):
    return json.dumps([{"number": 1, "kind": "INVESTIGATE", "investigation": {}, "validation": None},
                       {"number": 2, "kind": "VALIDATE", "investigation": None, "validation": {"selectedFindingIds": list(selected)}}])


def anchor(start, end):
    return json.dumps({"path": "src/Main.java", "side": "RIGHT", "startLine": start, "endLine": end})


class Database(unittest.TestCase):
    """Two replays of one pull request: two finished reviews at one setup, and one still running at another."""

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.folder = Path(directory.name).resolve()
        self.database = self.folder / "bytequay-055.db"
        connection = sqlite3.connect(self.database)
        connection.executescript("""
            CREATE TABLE app_settings (setting_key TEXT, setting_value TEXT);
            CREATE TABLE agent_review (id TEXT, task_id TEXT, replay_id TEXT);
            CREATE TABLE agent_review_run (review_id TEXT, ordinal INTEGER, state TEXT, created_at TEXT, ended_at TEXT, steps_json TEXT, turn_ids_json TEXT);
            CREATE TABLE agent_turn (id TEXT, task_id TEXT, requested_model TEXT, model TEXT, effort TEXT, elapsed_millis INTEGER, output_tokens INTEGER,
                                     tool_calls INTEGER, cost NUMERIC);
            CREATE TABLE agent_review_finding (id TEXT, review_id TEXT, ordinal INTEGER, state TEXT, origin TEXT, severity TEXT, title TEXT, anchor_json TEXT);
            INSERT INTO agent_review VALUES ('review-1', 'task-1', 'replay-1'), ('review-2', 'task-2', 'replay-1'), ('review-3', 'task-3', 'replay-2'),
                                            ('review-4', 'task-4', NULL);
            INSERT INTO agent_turn VALUES ('t1', 'task-1', 'opus', NULL, 'Extra', 600000, 1000, 10, 2.5), ('t2', 'task-1', 'opus', NULL, 'Extra', 300000, 500, 5, 1.5),
                                          ('t3', 'task-2', 'opus', NULL, 'Extra', 1200000, 3000, 20, 3.0), ('t4', 'task-2', 'opus', NULL, 'Extra', 600000, 1000, 10, 1.0),
                                          ('t5', 'task-3', 'gpt-6.1-sol', NULL, 'high', 0, 700, NULL, NULL);
            INSERT INTO agent_review_finding VALUES ('f1', 'review-1', 1, 'OPEN', 'AUTOMATIC', 'Low', 'Null *input* fails', '""" + anchor(10, 11) + """'),
                                                    ('f2', 'review-1', 2, 'OPEN', 'AUTOMATIC', NULL, 'Nit: left out', '""" + anchor(40, 40) + """'),
                                                    ('f3', 'review-1', 3, 'WITHDRAWN', 'AUTOMATIC', NULL, 'Withdrawn', '""" + anchor(40, 40) + """'),
                                                    ('f4', 'review-2', 1, 'OPEN', 'AUTOMATIC', NULL, 'About the whole change', NULL);
        """)
        connection.executemany("INSERT INTO agent_review_run VALUES (?, ?, ?, ?, ?, ?, ?)", [
            ("review-1", 1, "STOPPED", "2026-11-02T00:00:00Z", "2026-11-02T00:01:00Z", steps(), '["t1"]'),
            ("review-1", 2, "ACCEPTED", "2026-11-02T01:00:00Z", "2026-11-02T01:15:30.000000000Z", steps("f1", "f3"), '["t1", "t2"]'),
            ("review-2", 1, "ACCEPTED", "2026-11-02T01:00:00Z", "2026-11-02T01:30:00Z", steps("f4"), '["t3", "t4"]'),
            ("review-3", 1, "RUNNING", "2026-11-03T00:00:00Z", None, None, '["t5"]')])
        connection.execute("INSERT INTO app_settings VALUES ('workspace.reviewReplays.w1', ?), ('workspace.other', '{}')", (json.dumps(STORED),))
        connection.commit()
        connection.close()


class TestReplays(Database):
    def test_each_review_has_its_setup_time_selected_findings_and_raised_comments(self):
        made = replays.runs(self.database)
        self.assertEqual([(row["review"], row["setup"], row["state"], row["memory"]) for row in made],
                         [("review-3", "gpt-6.1-sol high", "RUNNING", True), ("review-1", "opus Extra", "ACCEPTED", True), ("review-2", "opus Extra", "ACCEPTED", False)])
        running, first, second = made
        self.assertEqual((first["minutes"], first["investigate"], first["check"], first["outputTokens"], first["tools"], first["cost"]), (15.5, 10.0, 5.0, 1500, 15, 4.0))
        self.assertEqual(first["findings"], [{"severity": "Low", "title": "Null *input* fails"}])  # f2 was not selected, f3 was withdrawn
        self.assertEqual([comment["raised"] for comment in first["comments"]], [True, False])  # lines 10 to 11 are within three of line 12
        self.assertEqual([comment["raised"] for comment in second["comments"]], [False, True])  # no lines to match, but the user marked c2 raised
        self.assertEqual((running["minutes"], running["check"], running["cost"], running["findings"]), (None, None, None, []))

    def test_setups_average_their_finished_reviews(self):
        made = replays.by_setup(replays.runs(self.database))
        self.assertEqual(made, [{"setup": "opus Extra", "reviews": 2, "pull requests": 1, "minutes": 22.75, "investigate": 15.0, "check": 7.5, "output tokens": 2750,
                                 "tool calls": 22.5, "cost": 4.0, "findings": 2, "comments raised": "2 of 4"}])


class TestPage(Database):
    def setUp(self):
        super().setUp()
        arguments = mock.patch.object(sys, "argv", ["dashboard.py", str(self.folder), "--database", str(self.database)])
        arguments.start()
        self.addCleanup(arguments.stop)
        config.set_option("server.address", dashboard.HOST)
        self.addCleanup(config.set_option, "server.address", None)

    def test_setups_reviews_and_comments_are_shown_side_by_side(self):
        page = AppTest.from_file(str(PAGE), default_timeout=30).run()
        self.assertEqual(list(page.exception), [])
        setups, reviews, comments = (table.value for table in page.dataframe)
        self.assertEqual(setups["setup"].tolist(), ["opus Extra"])
        self.assertEqual(reviews["state"].tolist(), ["running", "accepted", "accepted"])
        self.assertEqual(reviews["comments raised"].tolist(), ["none", "1", "2"])
        self.assertEqual(comments.values.tolist(), [[1, "Main.java:12", "Please check the null case."], [2, "Main.java:40", "Rename this."]])
        self.assertIn(r"- Null \*input\* fails (Low)", [text.value for text in page.markdown])

    def test_no_replay_says_where_to_start_one(self):
        with closing(sqlite3.connect(self.database)) as connection, connection:
            connection.execute("DELETE FROM app_settings")
        page = AppTest.from_file(str(PAGE), default_timeout=30).run()
        self.assertEqual([note.value for note in page.info], ["No replay yet. Start one on ByteQuay's Memory page, under Replays."])


if __name__ == "__main__":
    unittest.main()
