/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
#if DEBUG
  import Foundation
  import ShiftingSync
  import SwiftUI

  /// `--ui-task <state>` opens the task page in one of the Task Conversation design's states, drawn from the design's sample text:
  /// runPlan, planOpen, runNoPlan, waitApproval, waitQuestion, donePR, doneQuiet, review, failed, stuck, stopped, offline, long, stress.
  /// With nothing read yet: readLoading, readFailed, readOffline, readGone, and for a chat chatLoading and chatFailed.
  enum TalkFixture {
    typealias JSON = [String: Any]

    static var state: String? {
      HomeFixture.argument("--ui-task")
    }

    static let taskID = SampleData.id(500)
    static let workspace = "repo"
    static let title = "Parallelize manifest reads"

    /// The Mac the task runs on: the stress test's second Mac, else Studio Mac.
    static let conversationID = SampleData.id(540)

    static var mac: UUID {
      state == "stress" ? SampleData.travel : SampleData.studio
    }

    static var macs: [(UUID, String)] {
      state == "stress" ? [(SampleData.studio, SampleHome.studioName), (SampleData.travel, SampleHome.travelName)] : [(SampleData.studio, SampleHome.studioName)]
    }

    /// The area it opens from, which its back pill names.
    static var fromWork: Bool {
      ["runNoPlan", "doneQuiet", "stopped", "long"].contains(state ?? "")
    }

    /// Messages that wait, as the drawn states show them; `iCloud` is one still on its way there.
    static var queued: [(text: String, offline: Bool, iCloud: Bool)] {
      switch state {
      case "runPlan": [("Also report the cache hit rate.", false, false)]
      case "offline": [("Skip the benchmark for now.", true, false)]
      case "queuedICloud": [("Skip the docs for now", false, false), ("Skip the docs for now", false, true)]
      default: []
      }
    }

    static var failedSend: Bool {
      state == "runNoPlan"
    }

    static var dockOpen: Bool {
      state == "planOpen"
    }

    /// Rows the stress test draws open.
    static var openRows: Set<String> {
      state == "stress" ? Set(["longCmd", "longPath", "hugeOut"].map { "\(turnIDs[0])/\(Steps.index[$0]!)" }) : []
    }

    static let turnIDs = (0 ..< 8).map { SampleData.id(510 + $0) }

    // MARK: Steps

    /// The design's step rows (`SD`) and their details (`D`), by key.
    enum Steps {
      static let keys = ["read1", "readme", "ci", "gh61", "search1", "searchCI", "fetch1", "sub1", "subLive", "edit1", "edit2", "edit3", "create1", "pom", "run1", "runLive",
                         "runWait", "runFail", "runStuck", "runIT", "push", "rej1", "retry1", "longCmd", "longPath", "hugeOut"]
      static let index = Dictionary(uniqueKeysWithValues: keys.enumerated().map { ($1, Int64($0 + 1)) })
      static let storage = "plugin/storage/src/main/java/io/example/storage/"

      /// kind, target, state, seconds it took or has run, lines added and removed.
      static let rows: [String: (String, String, String, Double, Int?, Int?)] = [
        "read1": ("read", storage + "ManifestReader.java", "done", 1, nil, nil),
        "readme": ("read", "plugin/storage/README.md", "done", 1, nil, nil),
        "ci": ("read", ".github/workflows/ci.yml", "done", 1, nil, nil),
        "gh61": ("read", "owner/repo#61", "done", 1, nil, nil),
        "search1": ("search", "\"readAll(\" in plugin/storage", "done", 1, nil, nil),
        "searchCI": ("search", "\"LargeTableIT\" in .github/", "done", 1, nil, nil),
        "fetch1": ("fetch", "docs.example.dev/storage/concurrency", "done", 1, nil, nil),
        "sub1": ("subagent", "Map callers of readAll", "done", 38, nil, nil),
        "subLive": ("subagent", "Compare CI and local JVM flags", "running", 72, nil, nil),
        "edit1": ("edit", storage + "CatalogCache.java", "done", 1, 7, 3),
        "edit2": ("edit", storage + "ManifestReader.java", "done", 1, 12, 0),
        "edit3": ("edit", "plugin/storage/src/test/java/io/example/storage/ManifestReaderTest.java", "done", 1, 3, 0),
        "create1": ("create", "plugin/catalog/src/bench/java/io/example/catalog/LargeTableBench.java", "done", 1, 48, 0),
        "pom": ("edit", "plugin/catalog/pom.xml", "done", 1, 6, 0),
        "run1": ("run", "./mvnw test -pl :catalog", "done", 41, nil, nil),
        "runLive": ("run", "./mvnw test -pl :catalog", "running", 19, nil, nil),
        "runWait": ("run", "./mvnw test -pl :catalog -Dtest=LargeTableBench", "waiting", 0, nil, nil),
        "runFail": ("run", "./mvnw -pl :catalog verify", "failed", 64, nil, nil),
        "runStuck": ("run", "./gradlew :plugin:storage:integrationTest", "running", 1084, nil, nil),
        "runIT": ("run", "./mvnw test -pl :catalog -Dtest=LargeTableIT", "done", 41, nil, nil),
        "push": ("run", "git push origin plugin/storage", "done", 3, nil, nil),
        "rej1": ("run", "rm -rf ~/.m2/repository/io/example", "rejected", 0, nil, nil),
        "retry1": ("retry", "2/5 · rate limited", "done", 0, nil, nil),
        "longCmd": ("run", "./gradlew :plugin:storage:integrationTest --tests 'io.example.storage.manifest.*ReaderIT' -Pcatalog.url=https://catalog.staging.example.internal:8443",
                    "failed", 6123, nil, nil),
        "longPath": ("create", "plugin/storage/src/integrationTest/java/io/example/storage/manifest/reader/snapshot/listing/ParallelSnapshotListingReaderIntegrationTest.java",
                     "done", 1, 214, 0),
        "hugeOut": ("run", "cat build/reports/manifest-scan.log", "done", 2, nil, nil),
      ]

      /// head, lines (kind, number, text), earlier, later, exit code, numbered.
      static let details: [String: (String, [(String, Int?, String)], Int, Int, Int?, Bool)] = {
        let o = { (text: String) in ("out", Int?.none, text) }
        let e = { (text: String) in ("err", Int?.none, text) }
        let c = { (number: Int, text: String) in ("ctx", Int?.some(number), text) }
        let a = { (number: Int, text: String) in ("add", Int?.some(number), text) }
        let d = { (number: Int, text: String) in ("del", Int?.some(number), text) }
        return [
          "run1": ("./mvnw test -pl :catalog", [o("[INFO] Running io.example.catalog.ManifestReaderTest"),
                                                o("[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.41 s"), o("[INFO] Running io.example.catalog.SnapshotListingTest"),
                                                o("[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.87 s"), o("[INFO] Running io.example.catalog.LargeTableIT"),
                                                o("[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.40 s"), o("[INFO] Results:"),
                                                o("[INFO] Tests run: 26, Failures: 0, Errors: 0, Skipped: 0"), o("[INFO] BUILD SUCCESS"), o("[INFO] Total time:  41.2 s")], 142, 0, 0, false),
          "runLive": ("./mvnw test -pl :catalog", [o("[INFO] Running io.example.catalog.ManifestReaderTest"),
                                                   o("[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.41 s"),
                                                   o("[INFO] Running io.example.catalog.LargeTableBench")], 96, 0, nil, false),
          "runWait": ("./mvnw test -pl :catalog -Dtest=LargeTableBench", [], 0, 0, nil, false),
          "runFail": ("./mvnw -pl :catalog verify", [o("[INFO] --- checkstyle:3.3.1:check (validate) @ catalog ---"),
                                                     e("[ERROR] CatalogCache.java:[47,3] (javadoc) MissingJavadocMethod: Missing a Javadoc comment."),
                                                     e("[ERROR] CatalogCache.java:[52,3] (javadoc) MissingJavadocMethod: Missing a Javadoc comment."), o("[INFO] BUILD FAILURE"),
                                                     o("[INFO] Total time:  01:04 min")], 211, 0, 1, false),
          "runStuck": ("./gradlew :plugin:storage:integrationTest", [o("> Task :plugin:storage:compileTestJava"), o("> Task :plugin:storage:integrationTest"),
                                                                     o("<=========----> 71% EXECUTING [18m 4s]")], 58, 0, nil, false),
          "rej1": ("rm -rf ~/.m2/repository/io/example", [], 0, 0, nil, false),
          "retry1": ("./gradlew :plugin:storage:test", [o("> Task :plugin:storage:compileJava"), e("Could not resolve io.example:catalog-client:2.4.1."),
                                                        e("> Received status code 429 from server: Too Many Requests")], 0, 0, nil, false),
          "push": ("git push origin plugin/storage", [o("To example.dev:owner/repo.git"), o("   4f2a91c..b7e03d1  plugin/storage -> plugin/storage")], 0, 0, 0, false),
          "runIT": ("./mvnw test -pl :catalog -Dtest=LargeTableIT", [o("[INFO] Running io.example.catalog.LargeTableIT"),
                                                                     o("[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 3.40 s"), o("[INFO] BUILD SUCCESS")],
                    64, 0, 0, false),
          "edit1": (storage + "CatalogCache.java", [("hunk", nil, "@@ -41,9 +41,13 @@ final class CatalogCache {"),
                                                    c(41, "  private final Map<SnapshotId, List<Manifest>> listings;"), c(42, ""),
                                                    d(43, "  List<Manifest> get(SnapshotId id) {"), d(44, "    return listings.get(id);"), d(45, "  }"),
                                                    a(43, "  List<Manifest> get(SnapshotId id) {"), a(44, "    return listings.computeIfAbsent(id, this::load);"), a(45, "  }"),
                                                    a(46, ""), a(47, "  private List<Manifest> load(SnapshotId id) {"), a(48, "    return reader.readAll(id).join();"), a(49, "  }"),
                                                    c(50, "}")], 0, 0, nil, true),
          "edit2": (storage + "ManifestReader.java", [("hunk", nil, "@@ -38,6 +38,18 @@ public final class ManifestReader {"),
                                                      c(38, "  public List<Manifest> readAll(Snapshot snap) {"), a(39, "    var pool = Executors.newFixedThreadPool(PARALLELISM);"),
                                                      a(40, "    try {"), a(41, "      var futures = snap.manifestPaths().stream()"), a(42, "          .map(p -> supplyAsync(() -> read(p), pool))"),
                                                      a(43, "          .toList();"), a(44, "      return futures.stream().map(CompletableFuture::join).toList();")], 0, 4, nil, true),
          "create1": ("plugin/catalog/src/bench/java/io/example/catalog/LargeTableBench.java", [a(1, "package io.example.catalog;"), a(2, ""), a(3, "@State(Scope.Benchmark)"),
                                                                                                a(4, "public class LargeTableBench {"), a(5, "  private Snapshot snap;"), a(6, ""),
                                                                                                a(7, "  @Setup public void setup() { snap = Fixtures.largeSnapshot(40_000); }"), a(8, ""),
                                                                                                a(9, "  @Benchmark public List<Manifest> readAll() { return reader.readAll(snap); }")], 0, 39, nil, true),
          "pom": ("plugin/catalog/pom.xml", [c(88, "    <profile>"), a(89, "      <id>bench</id>"), a(90, "      <properties>"),
                                             a(91, "        <bench.include>LargeTableBench</bench.include>"), a(92, "      </properties>"), a(93, "    </profile>"), a(94, "")],
                  0, 0, nil, true),
          "read1": (storage + "ManifestReader.java", [c(36, "  /** Reads every manifest of a snapshot, in order. */"), c(37, "  @Override"),
                                                      c(38, "  public List<Manifest> readAll(Snapshot snap) {"), c(39, "    var out = new ArrayList<Manifest>();"),
                                                      c(40, "    for (Path p : snap.manifestPaths()) {"), c(41, "      out.add(read(p));"), c(42, "    }"), c(43, "    return out;"), c(44, "  }")],
                    0, 266, nil, true),
          "readme": ("plugin/storage/README.md", [c(1, "# plugin/storage"), c(2, ""), c(3, "Reads table manifests from object storage for the catalog service."), c(4, ""),
                                                  c(5, "## Reading manifests"), c(6, "`ManifestReader.readAll` lists a snapshot’s manifests and reads them in order.")], 0, 80, nil, true),
          "ci": (".github/workflows/ci.yml", [c(17, "  integration:"), c(18, "    runs-on: ubuntu-latest"), c(19, "    steps:"),
                                              c(20, "      - run: ./mvnw -pl :catalog verify -Dit.test=LargeTableIT"), c(21, "        env: { MAVEN_OPTS: \"-Xmx512m\" }"),
                                              c(22, "        timeout-minutes: 10")], 0, 39, nil, true),
          "search1": ("\"readAll(\" in plugin/storage", [o("ManifestReader.java:38   public List<Manifest> readAll(Snapshot snap) {"),
                                                         o("CatalogCache.java:48       return reader.readAll(id).join();"), o("SnapshotScan.java:117      for (Manifest m : reader.readAll(snap)) {"),
                                                         o("ManifestReaderTest.java:31  assertThat(reader.readAll(snap)).hasSize(3);"), o("LargeTableIT.java:58       reader.readAll(bigSnap);")],
                      0, 7, nil, false),
          "searchCI": ("\"LargeTableIT\" in .github/", [o("ci.yml:20  - run: ./mvnw -pl :catalog verify -Dit.test=LargeTableIT"), o("ci.yml:22    timeout-minutes: 10")],
                       0, 0, nil, false),
          "fetch1": ("docs.example.dev/storage/concurrency", [o("Concurrency limits"),
                                                              o("Clients may send up to 64 concurrent GET requests per prefix. Requests above the limit get 503 Slow Down and should retry with exponential backoff."),
                                                              o("Limits apply per bucket prefix, not per client.")], 0, 45, nil, false),
          "gh61": ("owner/repo#61", [o("LargeTableIT times out after 60 s on CI for snapshots with more than 40,000 manifests."), o("Locally it passes in about 9 s.")], 0, 20, nil, false),
          "sub1": ("Map callers of readAll", [], 0, 0, nil, false),
          "subLive": ("Compare CI and local JVM flags", [], 0, 0, nil, false),
          "longCmd": ("./gradlew :plugin:storage:integrationTest --tests 'io.example.storage.manifest.*ReaderIT' -Pcatalog.url=https://catalog.staging.example.internal:8443 "
            + "-Dorg.gradle.jvmargs='-Xmx6g -XX:+HeapDumpOnOutOfMemoryError' --info --stacktrace",
            [o("io.example.storage.manifest.ParallelSnapshotListingReaderIT > readsEveryManifestOfAPartitionedSnapshotWithFortyThousandEntries() FAILED"),
             e("    java.util.concurrent.TimeoutException: ManifestReader.readAll did not complete within PT60S (read 31,204 of 40,000 manifests from s3://example-catalog-staging/wa…"),
             e("        at io.example.storage.manifest.ManifestReader.readAll(ManifestReader.java:52)"), o("42 tests completed, 1 failed"), o("BUILD FAILED in 1h 42m 3s")],
            4812, 0, 1, false),
          "longPath": ("plugin/storage/src/integrationTest/java/io/example/storage/manifest/reader/snapshot/listing/ParallelSnapshotListingReaderIntegrationTest.java",
                       [a(1, "package io.example.storage.manifest.reader.snapshot.listing;"), a(2, ""),
                        a(3, "class ParallelSnapshotListingReaderIntegrationTest extends AbstractCatalogStorageIntegrationTestWithLocalObjectStore {"),
                        a(4, "  @Test void readsEveryManifestOfAPartitionedSnapshotWithFortyThousandEntries() throws Exception {")], 0, 210, nil, true),
          "hugeOut": ("cat build/reports/manifest-scan.log", [o("2026-11-23T09:12:41.118Z DEBUG scan  manifest=snap-4512/m-39997.avro bytes=18,442 took=4ms"),
                                                              o("2026-11-23T09:12:41.121Z DEBUG scan  manifest=snap-4512/m-39998.avro bytes=18,107 took=3ms"),
                                                              o("2026-11-23T09:12:41.125Z DEBUG scan  manifest=snap-4512/m-39999.avro bytes=19,020 took=4ms"),
                                                              o("2026-11-23T09:12:41.126Z INFO  scan  done manifests=40000 bytes=731,882,114 took=3.4s")], 48203, 0, 0, false),
        ]
      }()

      /// A subagent's own steps, as its details list them.
      static let subRows: [String: [(String, String, String)]] = [
        "sub1": [("search", "\"readAll(\" in plugin/storage", "done"), ("read", "SnapshotScan.java", "done"), ("read", "LargeTableIT.java", "done")],
        "subLive": [("read", ".mvn/jvm.config", "done"), ("read", ".github/workflows/ci.yml", "done"), ("run", "java -XX:+PrintFlagsFinal -version", "running")],
      ]

      private static func subRows(_ key: String, now: Date) -> [JSON] {
        var rows: [JSON] = []
        for (offset, row) in (subRows[key] ?? []).enumerated() {
          let id: Int64 = index[key]! * 100 + Int64(offset)
          rows.append(["id": id, "kind": row.0, "tool": NSNull(), "target": row.1, "state": row.2, "at": SampleData.ms(now.addingTimeInterval(-60)),
                       "durationMs": NSNull(), "added": NSNull(), "removed": NSNull()])
        }
        return rows
      }

      static func row(_ key: String, now: Date) -> JSON {
        let (kind, target, state, seconds, added, removed) = rows[key]!
        let live = state == "running"
        return ["id": index[key]!, "kind": kind, "tool": NSNull(), "target": target, "state": state,
                "at": SampleData.ms(now.addingTimeInterval(live ? -seconds : -600)),
                "durationMs": live || seconds == 0 ? NSNull() : Int64(seconds * 1000) as Any, "added": added ?? NSNull() as Any, "removed": removed ?? NSNull() as Any]
      }

      static func detail(_ key: String, turn: String, now: Date) -> JSON {
        let (kind, _, state, seconds, added, removed) = rows[key]!
        // The design draws ManifestReaderTest.java's edit with ManifestReader.java's lines.
        var (head, lines, earlier, later, exit, numbered) = details[key == "edit3" ? "edit2" : key]!
        if key == "edit3" {
          head = rows[key]!.1
        }
        return ["version": 1, "generatedAt": SampleData.ms(now), "workspaceID": workspace, "taskID": taskID, "turnID": turn, "step": index[key]!, "kind": kind,
                "state": state, "head": head, "lines": lines.map { ["kind": $0.0, "number": $0.1 ?? NSNull() as Any, "text": $0.2] }, "numbered": numbered,
                "earlier": earlier, "later": later, "exitCode": exit ?? NSNull() as Any,
                "durationMs": state == "running" || seconds == 0 ? NSNull() : Int64(seconds * 1000) as Any,
                "added": added ?? NSNull() as Any, "removed": removed ?? NSNull() as Any,
                "deniedAt": state == "rejected" ? SampleData.ms(SampleData.at(9, 32, now: now)) : NSNull() as Any,
                "rows": subRows(key, now: now), "rowCount": subRows[key]?.count ?? 0,
                "attempt": key == "retry1" ? 2 : NSNull() as Any, "attempts": key == "retry1" ? 5 : NSNull() as Any,
                "nextAt": key == "retry1" ? SampleData.ms(now.addingTimeInterval(20)) : NSNull() as Any]
      }
    }

    // MARK: Turns

    private struct Turn {
      var request: String?
      var label: (String, String)?
      let state: String
      var steps: [String] = []
      var answer: String?
      var seconds: Double = 0
      var files: [(String, Int, Int)] = []
      var stepCount: Int?
    }

    private static let m1 = "Manifest reads now run in parallel, capped at 16 requests per snapshot. `readAll` keeps its signature and joins the futures before it returns.\n\nLarge-table listing dropped from 9.1 s to 3.4 s locally."
    private static let first = Turn(request: "Parallelize manifest reads in plugin/storage. Keep the reader API unchanged.", state: "completed",
                                    steps: ["readme", "read1", "sub1", "edit1", "edit2", "edit3", "run1"], answer: m1, seconds: 252,
                                    files: [(Steps.storage + "CatalogCache.java", 7, 3), (Steps.storage + "ManifestReader.java", 12, 0),
                                            ("plugin/storage/src/test/java/io/example/storage/ManifestReaderTest.java", 3, 0)])
    private static let benchmark = "Add a benchmark for large tables, then run the catalog tests."
    private static let m2 = "Opened draft PR #58. The benchmark runs as its own CI job, so unit tests stay fast:\n```yaml\nbenchmark:\n  runs-on: ubuntu-latest\n  timeout-minutes: 15\n  steps:\n    - uses: actions/checkout@v4\n    - run: ./mvnw -pl :catalog -Pbench verify\n```\nLarge-table listing: 9.1 s → 3.4 s."
    private static let m4 = "Three findings on #52:\n- High: `ManifestReader.readAll` leaks a file handle when a manifest is missing.\n- Medium: retries ignore `storage.retry.max`.\n- Medium: `LargeTableIT` sleeps 5 s instead of polling.\n\nThe reader change itself is sound."
    private static let stressAnswer = "Found it. CI runs the suite with a 512 MB heap, so the reader spends most of its time in GC once a snapshot has more than 40,000 manifests:\n```text\n[GC (Allocation Failure) [PSYoungGen: 131072K->21504K(152576K)] 131072K->98304K(502784K), 0.4120931 secs] [Times: user=1.21 sys=0.08, real=0.41 secs]\n```\nTwo ways to fix it:\n- Raise the CI heap to 2 GB in `.mvn/jvm.config`, which matches what you run locally.\n- Stream manifests instead of building the whole list in `ManifestReader.readAll`, which keeps memory flat for any table size but changes the reader’s internals.\n\nI’d do the first now and open an issue for the second:\n```properties\n# .mvn/jvm.config\n-Xmx2g -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -Dio.example.storage.manifest.reader.parallelism=16\n```\nWith 2 GB, `ParallelSnapshotListingReaderIntegrationTest` passes in 3.4 s on a runner that matches CI."

    private static var turns: [Turn] {
      let second = { (state: String, steps: [String]) in Turn(request: benchmark, state: state, steps: steps) }
      switch state {
      case "runPlan", "planOpen", "offline", "queuedICloud": return [first, second("running", ["read1", "create1", "pom", "runLive"])]
      case "waitApproval": return [first, second("running", ["read1", "create1", "pom", "runWait"])]
      case "waitQuestion": return [first, second("running", ["read1", "create1", "pom", "run1"])]
      case "runNoPlan":
        return [Turn(request: "Why does LargeTableIT time out on CI but not locally?", state: "running", steps: ["searchCI", "ci", "fetch1", "retry1", "subLive"])]
      case "donePR":
        return [first, Turn(request: "Open a draft PR once the tests pass.", state: "completed", steps: ["create1", "pom", "run1", "push"], answer: m2, seconds: 125,
                            files: [("plugin/catalog/src/bench/java/io/example/catalog/LargeTableBench.java", 48, 0), ("plugin/catalog/pom.xml", 6, 0)])]
      case "doneQuiet":
        return [Turn(request: "Check whether the reader leaks file handles when a manifest is missing.", state: "completed", steps: ["read1", "search1", "run1"],
                     answer: "No leak. `readAll` opens each manifest in a try-with-resources block, and `MissingManifestTest` already covers the missing case. Nothing to change.",
                     seconds: 48)]
      case "review":
        return [Turn(label: ("Review", "owner/repo#52 for riley"), state: "completed", steps: ["read1", "search1", "sub1", "edit1", "run1", "runIT"], answer: m4, seconds: 370)]
      case "failed":
        return [first, Turn(request: "Run the full verify for catalog before I merge.", state: "failed", steps: ["runFail"],
                            answer: "The build stops in checkstyle before any test runs: two new public methods in `CatalogCache` have no Javadoc.", seconds: 64)]
      case "stuck": return [first, Turn(request: "Run the storage integration tests.", state: "running", steps: ["read1", "runStuck"])]
      case "stopped":
        return [first, Turn(request: benchmark, state: "stopped", steps: ["read1", "create1", "pom"], seconds: 300,
                            files: [("plugin/catalog/src/bench/java/io/example/catalog/LargeTableBench.java", 48, 0), ("plugin/catalog/pom.xml", 6, 0)])]
      case "long":
        let old = { (request: String?, label: (String, String)?, answer: String, seconds: Double, files: [(String, Int, Int)]) in
          Turn(request: request, label: label, state: "completed", steps: ["read1", "edit1", "run1"], answer: answer, seconds: seconds, files: files)
        }
        let cache = [(Steps.storage + "CatalogCache.java", 7, 3)]
        // The first turn comes in from Earlier turns.
        return [first, old(nil, ("Fix conflicts", "owner/repo#58 onto main"), "Rebased onto main; one conflict in `CatalogCache` kept both changes.", 100, cache),
                old("Use a bounded pool instead of the common pool.", nil, "Switched to a fixed pool of 16 threads, closed in `finally`.", 122, cache),
                old("Run the benchmark again on the big table.", nil, "Still 3.4 s; the pool change made no difference to speed.", 58, []),
                Turn(label: ("Address review", "owner/repo#58 from riley"), state: "completed", steps: ["read1", "edit1", "edit2", "run1", "push", "runIT"],
                     answer: "Answered all 4 of riley’s comments: the pool size reads `storage.read.parallelism`, and `readAll` now rethrows the first failure instead of wrapping it.",
                     seconds: 211, files: [(Steps.storage + "ManifestReader.java", 9, 4), (Steps.storage + "StorageConfig.java", 6, 0)])]
      case "stress":
        return [Turn(request: "Run the full integration suite against staging and tell me why ParallelSnapshotListingReaderIntegrationTest keeps timing out on partitioned tables with more than 40,000 manifests.",
                     state: "running", steps: ["longCmd", "longPath", "hugeOut"], answer: stressAnswer, stepCount: 38)]
      default: return []
      }
    }

    private static func turnsRead(now: Date, before: String?) -> JSON {
      var start = now.addingTimeInterval(-3600)
      var json: [JSON] = []
      for (index, turn) in turns.enumerated() {
        let id = turnIDs[index]
        let ended = turn.state == "running" ? nil : start.addingTimeInterval(turn.seconds)
        let request: Any = turn.request.map { ["text": $0, "label": NSNull()] as JSON }
          ?? turn.label.map { ["text": "\($0.0) \($0.1)", "label": ["action": $0.0, "topic": $0.1]] as JSON } ?? NSNull()
        var row: JSON = ["turnID": id, "state": turn.state, "startedAt": SampleData.ms(start), "endedAt": ended.map(SampleData.ms) ?? NSNull() as Any, "request": request]
        row["steps"] = turn.steps.map { Steps.row($0, now: now) }
        row["stepCount"] = turn.stepCount ?? turn.steps.count
        row["answer"] = turn.answer ?? NSNull() as Any
        row["files"] = turn.files.map { ["path": $0.0, "added": $0.1, "removed": $0.2] as JSON }
        row["fileCount"] = turn.files.count
        row["truncated"] = false
        row["stoppedByYou"] = turn.state == "stopped"
        json.append(row)
        start = (ended ?? start).addingTimeInterval(600)
      }
      // The long conversation's newest page holds its last four turns; Earlier turns pages in the first.
      if state == "long" {
        json = before == nil ? Array(json.suffix(4)) : Array(json.prefix(json.count - 4))
      }
      return ["version": 1, "generatedAt": SampleData.ms(now), "workspaceID": workspace, "taskID": taskID, "turns": json,
              "earlier": state == "long" && before == nil, "truncated": false]
    }

    // MARK: Task

    private static var status: SnapshotProjection.Task.Status {
      switch state {
      case "waitApproval", "waitQuestion": .waiting
      case "donePR", "doneQuiet", "review", "long": .completed
      case "failed": .failed
      case "stopped": .stopped
      default: .running
      }
    }

    private static var pullRequest: (number: Int, draft: Bool, checks: Int, title: String)? {
      switch state {
      case "runNoPlan", "doneQuiet": nil
      case "review": (52, false, 4, "Read manifests through the new snapshot reader")
      case "chat": (58, false, 3, "Parallelize manifest reads in storage plugins")
      case "long": (58, false, 3, "Parallelize manifest reads in storage plugins")
      case "stress": (12358, true, 24, "Parallelize manifest reads in storage plugins and reuse the cached snapshot listing")
      default: (58, true, 3, "Parallelize manifest reads in storage plugins")
      }
    }

    private static var taskTitle: String {
      switch state {
      case "runNoPlan": "Find why LargeTableIT times out on CI"
      case "doneQuiet": "Check the reader for handle leaks"
      case "review": "Review owner/repo#52"
      case "stress": "Parallelize manifest reads in storage plugins and reuse the cached snapshot listing"
      default: title
      }
    }

    /// How long the header says the task ran.
    private static var ran: Double {
      switch state {
      case "runPlan", "planOpen", "offline", "queuedICloud": 240
      case "runNoPlan": 120
      case "donePR": 720
      case "doneQuiet": 48
      case "review": 360
      case "failed": 180
      case "stuck": 1080
      case "stopped": 360
      case "long": 7800
      case "stress": 6120
      default: 60
      }
    }

    static func snapshots(now: Date) -> [MacSnapshot] {
      let millis = SampleData.ms(now)
      return macs.compactMap { id, name in
        var tasks: [SnapshotProjection.Task] = []
        var attention: [SnapshotProjection.Attention] = []
        if id == mac {
          let repository = state == "stress" ? "owner/repository-with-a-long-name" : "owner/repo"
          if let task = try? SnapshotProjection.Task(id: taskID, workspaceID: workspace, title: taskTitle, repository: repository, kind: state == "review" ? .review : .task,
                                                     targetID: taskID, status: status, startedAt: millis - Int64(ran * 1000), expiresAt: nil,
                                                     pullRequestNumber: pullRequest?.number, agent: "Claude")
          {
            tasks.append(task)
          }
          if let decision = decision(now: millis) {
            attention.append(decision)
          }
        }
        guard let projection = try? SnapshotProjection(tasks: tasks, truncated: false, attention: attention) else { return nil }
        return try? MacSnapshot(source: SourceRevision(epoch: id, revision: 0), macID: id, accountScope: SampleData.scope, macName: name, publishedAt: millis,
                                expiresAt: millis + 8 * 86_400_000, snapshot: projection)
      }
    }

    private static let decisionID = SampleData.id(530)

    private static func decision(now: Int64) -> SnapshotProjection.Attention? {
      guard state == "waitApproval" || state == "waitQuestion" else { return nil }
      let approval = state == "waitApproval"
      // A Mac's decision lasts five minutes: the drawn approval has waited 1 min 30 s with 3:30 left, the question 2 min.
      let occurred = now - (approval ? 90000 : 120_000)
      let deadline = occurred + 300_000
      return try? SnapshotProjection.Attention(id: decisionID, kind: .decision, workspaceID: workspace, taskID: taskID, turnID: turnIDs[1], decisionID: decisionID,
                                               title: "Decision", occurredAt: occurred, revision: 0, status: .pending,
                                               expiresAt: deadline + 7 * 86_400_000, deadline: deadline, ask: approval ? .approval : .question)
    }

    static func pullRequests(now: Date) -> [PullRequestSummary] {
      guard let pull = pullRequest else { return [] }
      let repository = state == "stress" ? "owner/repository-with-a-long-name" : "owner/repo"
      return [PullRequestSummary(id: String(pull.number), macID: mac, workspaceID: workspace, repository: repository, hostingAccountID: "1", provider: "GITHUB",
                                 serverHost: "github.com", number: pull.number, title: pull.title, author: "alex", reviewRequester: nil, requestedReviewers: [],
                                 reviewRequested: false, isMine: true, isWatched: true, state: .open, summary: "", checksSummary: "", headSHA: SampleData.fullHead("4f2a91c"),
                                 updatedAt: now, draft: pull.draft, checks: CheckCounts(passed: pull.checks, failed: 0, pending: 0), comments: 0)]
    }

    /// View changes for a turn without a pull request: its files, the first open.
    static let changes = TurnFileRoute(macID: mac, workspaceID: workspace, taskID: taskID, turnID: turnIDs[0],
                                       files: [.init(path: Steps.storage + "ManifestReader.java", added: 12, removed: 0),
                                               .init(path: Steps.storage + "CatalogCache.java", added: 7, removed: 3)],
                                       path: Steps.storage + "ManifestReader.java")

    /// The read behind each state with nothing read yet.
    private static var unread: ReadViewState? {
      switch state {
      case "readLoading", "readOffline", "chatLoading": ReadViewState(isWaiting: true)
      case "readFailed", "chatFailed": ReadViewState(message: CompanionReadService.notRefreshed)
      case "readGone": ReadViewState(isUnavailable: true)
      default: nil
      }
    }

    static func reads(now: Date) -> [(ReadAddress, [String: Any])] {
      if unread != nil {
        return macs.map { id, _ in (ReadAddress(macID: id, query: .assistantHome), home(now: now, here: id == mac)) }
      }
      let millis = SampleData.ms(now)
      if state == "chat" {
        return chatReads(now: now)
      }
      if state == "changes" {
        return changes.files.map { file in
          let lines = Steps.details["edit2"]!.1
          return (ReadAddress(macID: mac, query: .taskTurnFile(workspaceID: workspace, taskID: taskID, turnID: turnIDs[0], path: file.path)),
                  ["version": 1, "generatedAt": millis, "workspaceID": workspace, "taskID": taskID, "turnID": turnIDs[0], "path": file.path,
                   "added": file.added, "removed": file.removed, "lines": lines.map { ["kind": $0.0, "number": $0.1 ?? NSNull() as Any, "text": $0.2] as JSON },
                   "later": 3])
        }
      }
      if state == "steps" {
        return TalkCatalog.keys.map { _, key in
          (ReadAddress(macID: mac, query: .taskStep(workspaceID: workspace, taskID: taskID, turnID: turnIDs[0], step: Steps.index[key]!)),
           Steps.detail(key, turn: turnIDs[0], now: now))
        }
      }
      let running = status == .running || status == .waiting
      let plan: Any = state == "stress"
        ? (1 ... 9).map { ["text": $0 == 7 ? "checking heap settings on the CI runner against the local JVM" : "Step \($0)", "state": $0 < 7 ? "COMPLETED" : $0 == 7 ? "IN_PROGRESS" : "PENDING"] }
        : ["runPlan", "planOpen", "offline", "queuedICloud"].contains(state ?? "")
        ? [["text": "Read the reader and the cache", "state": "COMPLETED"], ["text": "Add LargeTableBench", "state": "COMPLETED"],
           ["text": "Register the benchmark in pom.xml", "state": "COMPLETED"], ["text": "Run the catalog tests", "state": "IN_PROGRESS"],
           ["text": "Report the timings", "state": "PENDING"]] : NSNull()
      let current: Any = running ? ["turnID": turns.count > 1 ? turnIDs[1] : turnIDs[0], "state": "RUNNING", "createdAt": millis - Int64(ran * 1000),
                                    "startedAt": millis - Int64(ran * 1000), "elapsedMilliseconds": Int64(ran * 1000), "cancellationRequested": false, "request": NSNull(),
                                    "plan": plan, "planTruncated": false, "subagents": NSNull(), "subagentsTruncated": false, "activity": [], "activityCount": 0] as JSON
        : NSNull()
      let doneTurn = turnIDs[max(0, turns.count - 1)]
      let result: Any = [.completed].contains(status) ? ["turnID": doneTurn, "text": turns.last?.answer ?? "", "readyForDelivery": true, "updatedAt": millis,
                                                         "expiresAt": millis + 86_400_000, "truncated": false,
                                                         "checks": pullRequest.map { ["passed": $0.checks, "failed": 0, "total": $0.checks] } ?? NSNull() as Any,
                                                         "lines": NSNull(), "commits": NSNull(),
                                                         "pullRequest": state == "donePR" ? ["repository": "owner/repo", "number": 58, "title": pullRequest!.title] : NSNull() as Any,
                                                         "turns": turns.count, "findings": NSNull(), "summary": NSNull(), "suggestions": []] as JSON
        : NSNull()
      let detail: JSON = ["version": 1, "generatedAt": millis, "workspaceID": workspace, "taskID": taskID, "title": taskTitle, "repository": "owner/repo", "agent": "Claude",
                          "state": "OPEN", "taskVersion": 1, "interactive": true,
                          "followUpAvailability": running ? "running" : "available", "updatedAt": millis, "originalRequest": NSNull(), "currentTurn": current,
                          "latestResult": result, "queuedInputs": [], "queueTruncated": false, "subagents": [], "subagentsTruncated": false, "decisions": [],
                          "decisionsUnavailable": false, "truncated": false]
      var reads: [(ReadAddress, JSON)] = [(ReadAddress(macID: mac, query: .task(workspaceID: workspace, taskID: taskID)), detail),
                                          (ReadAddress(macID: mac, query: .taskTurns(workspaceID: workspace, taskID: taskID, before: nil)), turnsRead(now: now, before: nil))]
      if state == "long" {
        reads.append((ReadAddress(macID: mac, query: .taskTurns(workspaceID: workspace, taskID: taskID, before: turnIDs[1])), turnsRead(now: now, before: turnIDs[1])))
      }
      for (index, turn) in turns.enumerated() {
        for key in turn.steps {
          reads.append((ReadAddress(macID: mac, query: .taskStep(workspaceID: workspace, taskID: taskID, turnID: turnIDs[index], step: Steps.index[key]!)),
                        Steps.detail(key, turn: turnIDs[index], now: now)))
        }
      }
      reads += macs.map { id, _ in (ReadAddress(macID: id, query: .assistantHome), home(now: now, here: id == mac)) }
      return reads
    }

    // MARK: Home

    private static func option(_ index: Int, _ label: String, _ done: String) -> JSON {
      ["id": "option.\(index)", "label": label, "done": done, "opens": false, "confirm": NSNull()]
    }

    private static func card(_ id: String, kind: String, subject: (String, String, String), title: String? = nil, since: TimeInterval, deadline: TimeInterval? = nil,
                             verdict: String, command: String? = nil, facts: [(String, String, String)] = [], options: [JSON], context: [String], now: Date) -> JSON
    {
      ["id": id, "kind": kind, "taskID": taskID, "since": SampleData.ms(now.addingTimeInterval(-since)),
       "deadline": deadline.map { SampleData.ms(now.addingTimeInterval($0)) } ?? NSNull() as Any,
       "subject": ["kind": subject.0, "state": subject.1, "ref": subject.2, "title": title ?? NSNull() as Any, "author": NSNull(), "ticket": NSNull(), "workspaceID": workspace,
                   "number": subject.0 == "task" ? NSNull() as Any : Int(subject.2.split(separator: "#").last ?? "") ?? NSNull() as Any,
                   "taskID": subject.0 == "task" ? taskID : NSNull() as Any, "workItemID": NSNull()],
       "verdict": verdict, "command": command ?? NSNull() as Any, "facts": facts.map { ["icon": $0.0, "text": $0.1, "tone": $0.2, "mono": false] },
       "options": options, "context": context, "draft": NSNull(), "links": [], "asked": NSNull(), "reviewID": NSNull(), "findings": [], "thread": NSNull(),
       "dismiss": kind == "delivered" ? ["id": "dismiss", "label": "Got it", "done": "Got it", "opens": false, "confirm": NSNull()]
         : ["id": "dismiss", "label": "Dismiss", "done": "Dismissed", "opens": false, "confirm": NSNull()]]
    }

    private static func home(now: Date, here: Bool) -> JSON {
      let task = ("task", "waiting", title)
      let t58 = "Parallelize manifest reads in storage plugins"
      var cards: [JSON] = []
      var rows: [JSON] = []
      if here {
        switch state {
        case "waitApproval":
          cards.append(card("decision:\(decisionID)", kind: "approval", subject: task, since: 90, deadline: 210,
                            verdict: "Claude wants to run the benchmark tests before pushing.", command: "./mvnw test -pl :catalog -Dtest=LargeTableBench",
                            facts: [("globe", "network access", "warn")],
                            options: [option(0, "Allow once", "Allowed once"), option(1, "Allow for this task", "Allowed for this task"), option(2, "Deny", "Denied")],
                            context: ["The benchmark fixture downloads a 40,000-manifest sample table.", "Allowing once keeps the sandbox rule unchanged."], now: now))
        case "waitQuestion":
          cards.append(card("decision:\(decisionID)", kind: "question", subject: task, since: 120, deadline: 180,
                            verdict: "Cap parallel reads at 16, or use the storage limit of 64?",
                            options: [option(0, "Cap at 16", "Answered: cap at 16"), option(1, "Use 64", "Answered: use 64")],
                            context: ["64 is the per-prefix limit, shared with every other client.", "The benchmark is 3.4 s at 16 and 3.1 s at 64."], now: now))
        case "failed":
          cards.append(card("notice:failed", kind: "failed", subject: ("task", "failed", title), since: 180,
                            verdict: "Checkstyle blocks the build: 2 public methods have no Javadoc.", facts: [("circle-x", "verify failed", "risk")],
                            options: [option(0, "Ask Claude to add the Javadoc", "Fix started"), option(1, "Retry the step", "Retrying")],
                            context: ["Both methods were added in this task: get and load in CatalogCache."], now: now))
        case "stuck":
          cards.append(card("notice:stuck", kind: "stuck", subject: ("task", "running", title), since: 1080,
                            verdict: "No output for 18 minutes; the Gradle daemon looks hung.",
                            options: [option(0, "Restart the daemon", "Restarting the daemon"), option(1, "Stop the task", "Stopped")],
                            context: ["The last step was compiling plugin/storage; CPU has been idle since.", "This happened once last week and a restart fixed it."], now: now))
          rows.append(["id": "row:\(taskID)", "taskID": taskID, "workspaceID": workspace, "links": [], "title": title, "step": "Running ./gradlew :plugin:storage:integrationTest",
                       "startedAt": SampleData.ms(now.addingTimeInterval(-ran)),
                       "stuck": ["since": SampleData.ms(now.addingTimeInterval(-1080)), "action": NSNull()] as JSON])
        case "donePR":
          cards.append(card("result:\(turnIDs[1])", kind: "delivered", subject: ("pullRequest", "draft", "owner/repo#58"), title: t58, since: 60,
                            verdict: "The draft is ready: checks pass and nothing is left to fix.",
                            facts: [("circle-check", "3/3", "ok"), ("file-diff", "+76 −3 · 5 files", "neutral")],
                            options: [option(0, "Mark ready for review", "Marked ready"), option(1, "Ask riley to review", "Asked riley")],
                            context: ["Large-table listing dropped from 9.1 s to 3.4 s."], now: now))
        case "review":
          cards.append(card("result:\(turnIDs[0])", kind: "delivered", subject: ("pullRequest", "open", "owner/repo#52"), title: "Read manifests through the new snapshot reader",
                            since: 60, verdict: "Claude’s review found 3 issues; one leaks a file handle.",
                            facts: [("octagon-alert", "1 high", "risk"), ("triangle-alert", "2 medium", "warn")],
                            options: [option(0, "Post as review comments", "Review posted"), option(1, "Fix the 3 findings", "Fix task started")],
                            context: ["High: the reader leaks a file handle when a manifest is missing."], now: now))
        default: break
        }
      }
      return ["version": 2, "generatedAt": SampleData.ms(now), "day": SampleData.day(now), "cards": cards, "picks": [], "done": 0, "tomorrow": 0,
              "yourDay": NSNull(), "rows": rows, "work": [], "decisions": []]
    }

    // MARK: Chat

    private static func chatReads(now: Date) -> [(ReadAddress, JSON)] {
      let millis = SampleData.ms(now)
      let start = millis - 108_000
      let conversation: JSON = ["id": conversationID, "title": "Is the storage reader ready?", "updatedAt": millis, "expiresAt": millis + 86_400_000, "runningReplyID": NSNull()]
      let message = { (id: Int, kind: String, text: String, at: Int64, references: [JSON]) -> JSON in
        ["id": SampleData.id(550 + id), "kind": kind, "text": text, "at": at, "truncated": false, "navigation": NSNull(), "references": references,
         "proposal": NSNull(), "result": NSNull(), "report": NSNull()]
      }
      let pull: JSON = ["kind": "pullRequest", "workspaceID": workspace, "hostingAccountID": 1, "hostingRepositoryID": 1, "taskID": NSNull(), "workItemID": NSNull(),
                        "number": 58, "title": "Parallelize manifest reads in storage plugins", "state": "open"]
      let messages = [
        message(0, "USER", "Is the storage reader ready to ship?", start, []),
        message(1, "REPLY", "Almost. #58 passes its checks but nobody has reviewed it, and #61 still reports timeouts on large tables. I’ll check whether #58 fixes #61.",
                start + 20000, []),
        message(2, "REPLY", "#58 fixes it: `LargeTableIT` passes in 3.4 s instead of timing out at 60 s. To mark #58 ready, the benchmark commit needs to be on `plugin/storage`.",
                start + 70000, []),
        message(3, "RECEIPT", "Pushed and marked ready", start + 90000, []),
        message(4, "REPLY", "Pushed and marked ready. riley owns plugin/storage, so I asked them to review.", start + 108_000, [pull]),
      ]
      return [(ReadAddress(macID: mac, query: .conversations), ["version": 1, "generatedAt": millis, "truncated": false, "conversations": [conversation]]),
              (ReadAddress(macID: mac, query: .messages(conversationID: conversationID, limit: 50)),
               ["version": 1, "generatedAt": millis, "truncated": false, "conversation": conversation, "messages": messages]),
              (ReadAddress(macID: mac, query: .assistantHome), home(now: now, here: true))]
    }

    @MainActor static func apply(store: AppStore, sync: CompanionSyncService, shell: Shell) {
      guard let state, state != "steps", state != "changes" else { return }
      if let unread {
        for query in [ReadQuery.task(workspaceID: workspace, taskID: taskID), .taskTurns(workspaceID: workspace, taskID: taskID, before: nil),
                      .messages(conversationID: conversationID, limit: 50)]
        {
          sync.reads.adopt(unread, query: query, macID: mac)
        }
      }
      if state.hasPrefix("chat") {
        shell.show(ChatRoute(macID: mac, conversationID: conversationID))
        return
      }
      if ["offline", "readOffline"].contains(state) {
        store.previewMacStates[SampleData.studio] = .offline(since: SampleData.at(8, 52, now: .now))
      }
      shell.area = fromWork ? .work : .assistant
      shell.show(TaskRoute(macID: mac, taskID: taskID))
    }
  }

  /// The design's step catalog: every step kind folded and opened, then a fold, a message with its meta line, both delivered cards,
  /// both requests, a queued message and a quiet line.
  struct TalkCatalog: View {
    static let keys = [("Run", "run1"), ("Edit", "edit1"), ("Read", "read1"), ("Search", "search1"), ("Web fetch", "fetch1"), ("Subagent", "sub1"),
                       ("Rejected", "rej1"), ("Retry", "retry1"), ("Failed run", "runFail"), ("Running (working tint)", "runLive")]

    var body: some View {
      let now = Date.now
      ScrollView {
        ConversationColumn(items: items(now: now), bottom: 24, initiallyOpen: Set(Self.keys.map { "\($0.1)-open" } + ["fold-open"]))
          .padding(.horizontal, 16).padding(.top, 20)
      }
      .background(SH.page)
    }

    private func row(_ key: String, open: Bool, now: Date) -> StepRowModel {
      let (kind, target, state, seconds, added, removed) = TalkFixture.Steps.rows[key]!
      return StepRowModel(id: "\(key)-\(open ? "open" : "closed")", kind: ReadTaskStepRow.Kind(rawValue: kind)!, tool: nil, target: target,
                          state: ReadTaskStepRow.State(rawValue: state)!, startedAt: now.addingTimeInterval(-seconds), duration: state == "running" ? nil : seconds,
                          added: added, removed: removed,
                          detail: ReadAddress(macID: TalkFixture.mac, query: .taskStep(workspaceID: TalkFixture.workspace, taskID: TalkFixture.taskID,
                                                                                       turnID: TalkFixture.turnIDs[0], step: TalkFixture.Steps.index[key]!)))
    }

    private func items(now: Date) -> [TalkItem] {
      var items: [TalkItem] = []
      for (label, key) in Self.keys {
        items += [.caption(id: "cap-\(key)", text: label), .step(row(key, open: false, now: now)), .step(row(key, open: true, now: now))]
      }
      let folded = ["read1", "edit1", "edit2", "run1", "push"].map { row($0, open: false, now: now) }
      items += [
        .caption(id: "cap-fold", text: "Fold · closed"), .fold(id: "fold-closed", text: "Completed · 5 steps · 2 files changed", tone: .done, steps: folded),
        .caption(id: "cap-fold-open", text: "Fold · opened"), .fold(id: "fold-open", text: "Completed · 5 steps · 2 files changed", tone: .done, steps: folded),
        .caption(id: "cap-msg", text: "Final message + meta line"), .reply(id: "msg", markdown: "Reads now run in parallel. `readAll` keeps its signature."),
        .meta(id: "meta", text: "1 min 23 s · 5 steps", copy: "", fold: nil),
        .caption(id: "cap-files", text: "Delivered · files"),
        .files(id: "files", files: [ReadTaskTurn.File(path: "CatalogCache.java", added: 7, removed: 3), ReadTaskTurn.File(path: "ManifestReader.java", added: 15, removed: 0)],
               count: 2),
        .caption(id: "cap-pr", text: "Delivered · PR"),
        .pullRequest(id: "pr", ref: "owner/repo#58", title: "Parallelize manifest reads in storage plugins", draft: true, checks: (passed: 3, total: 3)) {},
        .caption(id: "cap-user", text: "Request · user"), .bubble(id: "user", text: "Add a benchmark for large tables, then run the catalog tests.", generated: nil),
        .caption(id: "cap-gen", text: "Request · generated by the Mac"), .bubble(id: "gen", text: "Fix conflicts · owner/repo#12 onto main", generated: "git-merge"),
        .caption(id: "cap-queued", text: "Queued message"),
        .queued(id: "queued", text: "Also report the cache hit rate.", status: String(localized: "Queued · after this turn"), sendNow: {}) {},
        .caption(id: "cap-quiet", text: "Quiet line"), .quiet(id: "quiet", icon: "circle-stop", text: "Stopped by you · 09:41"),
      ]
      return items
    }
  }
#endif
