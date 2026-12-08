"""Check native companion framing with a CloudKit-disabled build and synthetic data."""

import base64
import json
from pathlib import Path
import plistlib
import subprocess
import sys
from uuid import UUID


app = Path(sys.argv[1])
with (app / "Contents/Info.plist").open("rb") as source:
    info = plistlib.load(source)
assert info.get("ShiftingCloudKitEnabled") == "NO", "Use a CloudKit-disabled build"
executable = app / "Contents/MacOS/ShiftingMacHelper"
frame_bytes = 512 * 1024
control_bytes = 64 * 1024
request_id = "aaaaaaaa-0000-4000-8000-000000000001"
sentinel = "SYNTHETIC_CONTENT_MUST_NOT_APPEAR_IN_OUTPUT"


def encoded(value):
    return json.dumps(value, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def request(operation, payload=None):
    value = {"id": request_id, "operation": operation}
    if payload is not None:
        value["payload"] = payload
    return encoded(value)


def padded(value, size):
    assert len(value) <= size
    return value + b" " * (size - len(value))


state = {
    "version": 1, "enabled": False, "macID": None, "accountScope": None,
    "macName": None, "macPublicKey": None, "revision": 0,
    "invitation": None, "pendingClaim": None, "grants": [],
}
task = {
    "id": "task", "workspaceID": "workspace", "title": "Synthetic work",
    "repository": "example/project", "kind": "TASK", "targetID": "task",
    "status": "RUNNING", "startedAt": 2_000_000_000_000,
    "expiresAt": None, "pullRequestNumber": None, "agent": "Codex",
}
snapshot = {"version": 1, "tasks": [task], "truncated": False, "attention": [], "attentionTruncated": False}
attention = {"id": request_id, "kind": "decision", "workspaceID": "workspace", "taskID": request_id,
    "turnID": request_id, "decisionID": request_id, "title": "Decision needed", "occurredAt": 2_000_000_000_000,
    "revision": 0, "status": "pending", "expiresAt": 2_000_000_300_000 + 7 * 86_400_000, "deadline": 2_000_000_300_000, "ask": "approval"}
source_revision = {"epoch": request_id, "revision": 1}
check = request("checkConnection")
sync = request("synchronize", {"state": state, "snapshot": snapshot, "source": source_revision})
large_snapshot = {"version": 1, "truncated": False, "attention": [], "attentionTruncated": False, "tasks": [
    {**task, "id": f"task-{index}", "targetID": f"task-{index}", "title": "x" * 1500}
    for index in range(60)
]}
large_sync = request("synchronize", {"state": state, "snapshot": large_snapshot, "source": source_revision})
assert control_bytes < len(large_sync) < 240 * 1024
receipt = {
    "version": 1, "requestID": request_id, "grantID": request_id,
    "phoneID": request_id, "macID": request_id, "accountScope": "a" * 64,
    "wireHash": "b" * 64, "requestExpiresAt": 2_000_000_300_000,
    "revision": 1, "status": "accepted", "protectedOutcome": True,
    "message": "Accepted by the fixture Mac", "acceptedAt": 2_000_000_000_000,
    "updatedAt": 2_000_000_000_000, "expiresAt": 2_002_592_000_000,
    "result": None,
}
publish = request("publishReceipts", {"state": state, "receipts": [receipt]})
fixture = Path(__file__).resolve().parents[1] / "Packages/ShiftingSync/Tests/ShiftingSyncTests/Fixtures/remote-request.json"
read_interest = {
    "version": 1, "requestID": request_id.upper(), "grantID": request_id.upper(),
    "phoneID": request_id.upper(), "destinationMacID": request_id.upper(),
    "accountScope": "a" * 64, "createdAt": 2_000_000_000_000,
    "expiresAt": 2_000_000_300_000, "query": {"kind": "catalog"},
}
read_signed = {
    "payload": base64.b64encode(json.dumps(read_interest, sort_keys=True, separators=(",", ":")).encode()).decode(),
    "signature": json.loads(fixture.read_text())["signature"],
}
# The signature is syntactically valid DER but belongs to another purpose.
# A disabled build must return before verification or any CloudKit/Keychain use.
read_payload = {"state": state, "source": source_revision, "request": read_signed, "status": "ok", "data": base64.b64encode(b'{"version":1}').decode()}
read_publish = request("publishReadResult", read_payload)
source_marker = {
    "version": 1, "macID": request_id, "accountScope": "a" * 64,
    "deletionID": request_id, "source": source_revision, "kind": "task", "sourceID": request_id,
    "workspaceID": "workspace", "deletedAt": 2_000_000_000_000,
    "issuedAt": 2_000_000_000_000, "expiresAt": 2_000_000_000_000 + 30 * 86_400_000,
}
source_feed = {
    "version": 1, "macID": request_id, "accountScope": "a" * 64,
    "current": source_revision, "pending": [source_marker], "checkpoint": None,
}
checkpoint_feed = {**source_feed, "pending": [], "checkpoint": {
    "version": 1, "macID": request_id, "accountScope": "a" * 64,
    "source": source_revision, "recent": [{"deletionID": request_id, "revision": 1}],
}}
source_publish = request("publishSources", {"state": state, "sources": source_feed})

# These cases exercise decoding/structural validation only. Actual account,
# signature, current-time and CloudKit publication checks need a signed runtime.
# A decoded valid request must stop at the disabled guard before creating a
# CloudKit container, loading Keychain identity, or reading local authority.
activity_update = {"phoneID": "2B9A6F1C-4E3D-4A5F-9C6B-1B2C7D8E9F0A", "activityID": "6F1C2B9A-3D4E-4F5A-8B6C-7D8E9F0A1B2C",
                   "state": {"phase": "working", "steps": 12, "startedAt": 2000000000000}, "priority": "high"}
cases = [
    ("missing fields", b"{}", "invalidRequest", False),
    ("unknown operation", request("execute"), "invalidRequest", False),
    ("empty frame", b"", "invalidRequest", False),
    ("invalid JSON", b" " * control_bytes, "invalidRequest", False),
    ("invalid UTF-8", b"\xff", "invalidRequest", False),
    ("invalid identifier", encoded({"id": "not-a-uuid", "operation": "checkConnection"}), "invalidRequest", False),
    ("unknown root field", check[:-1] + b"," + encoded({"extra": sentinel})[1:], "invalidRequest", False),
    ("check rejects payload", request("checkConnection", {}), "invalidRequest", False),
    ("identity rejects unknown payload field", request("identity", {"macName": "Test Mac", "extra": sentinel}), "invalidRequest", False),
    ("identity rejects blank name", request("identity", {"macName": " "}), "invalidRequest", False),
    ("identity rejects control character", request("identity", {"macName": "Test\nMac"}), "invalidRequest", False),
    ("identity counts UTF-8 bytes", request("identity", {"macName": "🧭" * 31}), "invalidRequest", False),
    ("invite requires state", request("createInvitation", {}), "invalidRequest", False),
    ("sync requires state", request("synchronize", {"snapshot": snapshot}), "invalidRequest", False),
    ("sync rejects unknown operation payload", request("synchronize", {"state": state, "extra": sentinel}), "invalidRequest", False),
    ("snapshot rejects unsupported status", request("synchronize", {"state": state, "source": source_revision, "snapshot": {
        **snapshot, "tasks": [{**task, "status": "UNSUPPORTED"}],
    }}), "invalidRequest", False),
    ("snapshot rejects duplicate IDs", request("synchronize", {"state": state, "source": source_revision, "snapshot": {
        **snapshot, "tasks": [task, task],
    }}), "invalidRequest", False),
    ("snapshot rejects unbounded rows", request("synchronize", {"state": state, "source": source_revision, "snapshot": {
        **snapshot, "tasks": [{**task, "id": f"task-{index}"} for index in range(201)],
    }}), "invalidRequest", False),
    ("snapshot bounds title UTF-8", request("synchronize", {"state": state, "source": source_revision, "snapshot": {
        **snapshot, "tasks": [{**task, "title": "🧭" * 501}],
    }}), "invalidRequest", False),
    ("attention accepts exact metadata", request("synchronize", {"state": state, "source": source_revision, "snapshot": {**snapshot, "attention": [attention]}}), "unavailable", True),
    ("attention rejects changed deadline", request("synchronize", {"state": state, "source": source_revision, "snapshot": {
        **snapshot, "attention": [{**attention, "deadline": 2_000_000_900_000}],
    }}), "invalidRequest", False),
    ("attention rejects duplicate sources", request("synchronize", {"state": state, "source": source_revision, "snapshot": {
        **snapshot, "attention": [attention, attention],
    }}), "invalidRequest", False),
    ("control boundary", padded(check, control_bytes), "unavailable", True),
    ("control overflow", padded(check, control_bytes + 1), "requestTooLarge", True),
    ("total boundary control", padded(check, frame_bytes), "requestTooLarge", True),
    ("total boundary sync", padded(sync, frame_bytes), "unavailable", True),
    ("total overflow", padded(sync, frame_bytes + 1), "requestTooLarge", False),
    ("continued oversized discard", b"x" * (frame_bytes * 3), "requestTooLarge", False),
    ("recovery after discard", check, "unavailable", True),
    ("identity disabled guard", request("identity", {"macName": "Test Mac"}), "unavailable", True),
    ("invitation disabled guard", request("createInvitation", {"state": state}), "unavailable", True),
    ("sync disabled guard", sync, "unavailable", True),
    ("large sync remains allowed", large_sync, "unavailable", True),
    ("sync without snapshot", request("synchronize", {"state": state}), "unavailable", True),
    ("read publication disabled guard", read_publish, "unavailable", True),
    ("read publication frame boundary", padded(read_publish, frame_bytes), "unavailable", True),
    ("read publication rejects unbounded data", request("publishReadResult", {
        **read_payload, "data": base64.b64encode(b"x" * (128 * 1024 + 1)).decode(),
    }), "invalidRequest", False),
    ("read publication rejects unavailable content", request("publishReadResult", {**read_payload, "status": "unavailable"}), "invalidRequest", False),
    ("failed read publication disabled guard", request("publishReadResult", {**read_payload, "status": "failed", "data": None}), "unavailable", True),
    ("read publication rejects failed content", request("publishReadResult", {**read_payload, "status": "failed"}), "invalidRequest", False),
    ("read publication rejects arbitrary route", request("publishReadResult", {**read_payload, "url": sentinel}), "invalidRequest", False),
    ("read publication requires source", request("publishReadResult", {key: value for key, value in read_payload.items() if key != "source"}), "invalidRequest", False),
    ("sync rejects malformed source epoch", request("synchronize", {"state": state, "snapshot": snapshot, "source": {"epoch": "invalid", "revision": 1}}), "invalidRequest", False),
    ("source publication requires state", request("publishSources", {"sources": source_feed}), "invalidRequest", False),
    ("activity updates reject an unknown phase", request("activityUpdates", {"state": state, "updates": [{**activity_update, "state": {**activity_update["state"], "phase": "thinking"}}]}), "invalidRequest", False),
    ("activity updates reject a negative step count", request("activityUpdates", {"state": state, "updates": [{**activity_update, "state": {**activity_update["state"], "steps": -1}}]}), "invalidRequest", False),
    ("activity updates reject two for one activity", request("activityUpdates", {"state": state, "updates": [activity_update, activity_update]}), "invalidRequest", False),
    ("source publication requires feed", request("publishSources", {"state": state}), "invalidRequest", False),
    ("source publication rejects extra operation field", request("publishSources", {"state": state, "sources": source_feed, "extra": sentinel}), "invalidRequest", False),
    ("source publication rejects malformed generation", request("publishSources", {"state": state, "sources": {**source_feed, "current": {"epoch": "invalid", "revision": 1}}}), "invalidRequest", False),
    ("source publication rejects missing generation", request("publishSources", {"state": state, "sources": {key: value for key, value in source_feed.items() if key != "current"}}), "invalidRequest", False),
    ("source marker rejects unknown kind", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [{**source_marker, "kind": "arbitrary"}]}}), "invalidRequest", False),
    ("snapshot requires paired source", request("synchronize", {"state": state, "snapshot": snapshot}), "invalidRequest", False),
    ("source requires paired snapshot", request("synchronize", {"state": state, "source": source_revision}), "invalidRequest", False),
    ("source markers bound batch", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [source_marker] * 33}}), "invalidRequest", False),
    ("source markers reject duplicate identity", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [source_marker, source_marker]}}), "invalidRequest", False),
    ("source markers reject duplicate revision", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [source_marker, {**source_marker, "deletionID": str(UUID(int=2))}]}}), "invalidRequest", False),
    ("source marker rejects wrong Mac", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [{**source_marker, "macID": str(UUID(int=2))}]}}), "invalidRequest", False),
    ("source marker rejects wrong account", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [{**source_marker, "accountScope": "b" * 64}]}}), "invalidRequest", False),
    ("source marker rejects wrong epoch", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [{**source_marker, "source": {**source_revision, "epoch": str(UUID(int=2))}}]}}), "invalidRequest", False),
    ("source marker rejects future revision", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [{**source_marker, "source": {**source_revision, "revision": 2}}]}}), "invalidRequest", False),
    ("source marker rejects extended lease", request("publishSources", {"state": state, "sources": {**source_feed, "pending": [{**source_marker, "expiresAt": source_marker["expiresAt"] + 1}]}}), "invalidRequest", False),
    ("checkpoint rejects pending markers", request("publishSources", {"state": state, "sources": {**checkpoint_feed, "pending": [source_marker]}}), "invalidRequest", False),
    ("checkpoint requires current revision", request("publishSources", {"state": state, "sources": {**checkpoint_feed, "current": {**source_revision, "revision": 2}}}), "invalidRequest", False),
    ("checkpoint rejects wrong epoch", request("publishSources", {"state": state, "sources": {**checkpoint_feed, "current": {**source_revision, "epoch": str(UUID(int=2))}}}), "invalidRequest", False),
    ("checkpoint rejects unordered references", request("publishSources", {"state": state, "sources": {**checkpoint_feed, "checkpoint": {**checkpoint_feed["checkpoint"], "recent": [{"deletionID": request_id, "revision": 1}, {"deletionID": str(UUID(int=2)), "revision": 1}]}}}), "invalidRequest", False),
    ("source revision rejects unsafe integer", request("publishSources", {"state": state, "sources": {**source_feed, "current": {**source_revision, "revision": 2 ** 53}}}), "invalidRequest", False),
    ("source publication requires revision", request("publishSources", {"state": state, "sources": {**source_feed, "current": {"epoch": request_id}}}), "invalidRequest", False),
    ("read publication requires revision", request("publishReadResult", {**read_payload, "source": {"epoch": request_id}}), "invalidRequest", False),
    ("snapshot requires revision", request("synchronize", {"state": state, "snapshot": snapshot, "source": {"epoch": request_id}}), "invalidRequest", False),
    ("source publication disabled guard", source_publish, "unavailable", True),
    ("source checkpoint disabled guard", request("publishSources", {"state": state, "sources": checkpoint_feed}), "unavailable", True),
    ("source publication frame boundary", padded(source_publish, frame_bytes), "unavailable", True),
    ("source publication frame overflow", padded(source_publish, frame_bytes + 1), "requestTooLarge", False),
    ("receipt disabled guard", publish, "unavailable", True),
    ("receipt frame boundary", padded(publish, frame_bytes), "unavailable", True),
    ("receipt publication requires state", request("publishReceipts", {"receipts": []}), "invalidRequest", False),
    ("receipt publication rejects extra field", request("publishReceipts", {
        "state": state, "receipts": [], "extra": sentinel,
    }), "invalidRequest", False),
    ("receipt duplicate identifiers", request("publishReceipts", {
        "state": state, "receipts": [receipt, receipt],
    }), "invalidRequest", False),
    ("receipt batch bound", request("publishReceipts", {
        "state": state, "receipts": [{**receipt, "requestID": str(UUID(int=index + 1))} for index in range(33)],
    }), "invalidRequest", False),
    ("receipt pending outcome must be protected", request("publishReceipts", {
        "state": state, "receipts": [{**receipt, "protectedOutcome": False}],
    }), "invalidRequest", False),
]
result = subprocess.run(
    [executable], input=b"\n".join(case[1] for case in cases) + b"\n" + check,
    capture_output=True, timeout=30, check=True,
)
lines = result.stdout.splitlines()
assert len(lines) == len(cases) + 1, "Every complete frame and the incomplete EOF frame need one response"
assert all(len(line) <= frame_bytes for line in lines), "Response exceeds frame bound"
responses = [json.loads(line) for line in lines]
for (label, _, status, correlated), response in zip(cases, responses):
    assert response["status"] == status, f"{label}: {response}"
    if correlated:
        assert UUID(response["id"]) == UUID(request_id), label
    else:
        assert response.get("id") is None, label
    if status == "unavailable":
        assert response["message"] == "CloudKit is disabled in this build.", label
        assert not {"identity", "invitation", "check", "claim", "contentBytes", "requests", "publishedReceipts", "publishedSources", "readRequests"}.intersection(response), label
assert responses[-1]["status"] == "invalidRequest", "An unfinished frame must not execute at EOF"
assert sentinel.encode() not in result.stdout + result.stderr

# Oversized EOF input is already answered at the bound, and must not produce a
# second response or execute the otherwise valid beginning of the frame.
oversized_eof = subprocess.run([executable], input=padded(check, frame_bytes + 1), capture_output=True, timeout=10, check=True)
assert [json.loads(line)["status"] for line in oversized_eof.stdout.splitlines()] == ["requestTooLarge"]

for argument, status in [("--invalid", "invalidRequest"), ("--check-cloudkit", "unavailable")]:
    result = subprocess.run([executable, argument], capture_output=True, timeout=10)
    assert result.returncode != 0
    assert json.loads(result.stdout)["status"] == status
print(f"Helper protocol: {len(cases)} frame cases, EOF handling, CLI status, correlation, and disabled-cloud guards passed")
