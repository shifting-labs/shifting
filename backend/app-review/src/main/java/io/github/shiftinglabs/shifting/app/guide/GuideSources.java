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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.review.ReviewDiffAnchors;
import io.github.shiftinglabs.shifting.app.review.ReviewDiffAnchors.Line;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingPullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.cut;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static java.util.Objects.requireNonNull;

/** Host-issued, line-addressable evidence from the validated default diff, never from the working tree. */
@Component
class GuideSources
{
    private static final int EXCERPT = 1_800;
    private static final int BUDGET = 60_000;
    private static final int MAX_SOURCES = 72;
    private static final Pattern TEST = Pattern.compile("(^|/)(__tests__|tests?|test[^/]*|[^/]*[._]spec|[^/]*test[s]?)(/|\\.|$)");
    private static final Pattern DOC = Pattern.compile("\\.(md|mdx|rst|adoc|txt)$");
    private static final Pattern EXPLANATION = Pattern.compile("(?m)^\\h*(//+|#+ |-- |/\\*\\*)\\h*\\w");
    private static final Pattern EXAMPLE = Pattern.compile("'([^'\\r\\n]{3,32})'");
    private static final Pattern DECISION = Pattern.compile("\\b(if|case|switch|return|assert\\w*|expect)\\b");

    private final HostingPullRequestService hosting;
    private final PullRequestService pullRequests;
    private final PullRequestRefreshService refresh;

    GuideSources(HostingPullRequestService hosting, PullRequestService pullRequests, PullRequestRefreshService refresh)
    {
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
    }

    Snapshot read(PullRequestRead route, String expectedHead)
    {
        PrRawDetail detail = current(route, expectedHead);
        Optional<String> base = Optional.ofNullable(detail.baseSha());
        List<DiffFile> files;
        try {
            requireCoordinates(route, detail);
            files = pullRequests.getValidatedPullRequestDiffFiles(route, expectedHead);
        }
        catch (ResponseStatusException missing) {
            if (missing.getStatusCode() != HttpStatus.CONFLICT) {
                throw missing;
            }
            // A monitored PR can have fresh metadata but no validated patch yet.
            refresh.refreshAllDetail(route);
            files = pullRequests.getValidatedPullRequestDiffFiles(route, expectedHead);
        }
        requireCoordinates(route, detail);
        Snapshot snapshot = collect(detail.title(), detail.body(), expectedHead, base, files);
        if (detail.changedFiles() >= 0 && detail.changedFiles() != files.size()) {
            return new Snapshot(snapshot.title(), expectedHead, base, snapshot.evidence(), ImmutableList.<String>builder()
                    .addAll(snapshot.gaps()).add("The host reports " + detail.changedFiles() + " changed files. The patch contains " + files.size() + ".").build());
        }
        return snapshot;
    }

    private void requireCoordinates(PullRequestRead route, PrRawDetail detail)
    {
        if (pullRequests.findStoredDetail(route).map(StoredPrDetail::raw)
                .filter(raw -> detail.headSha().equals(raw.headSha()) && detail.baseSha() != null && detail.baseSha().equals(raw.baseSha())).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The stored patch does not match this pull request revision. Refresh the pull request.");
        }
    }

    void checkHead(PullRequestRead route, String expectedHead, Optional<String> base)
    {
        if (!Optional.ofNullable(current(route, expectedHead).baseSha()).equals(base)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The pull request base changed. Refresh the pull request.");
        }
    }

    private PrRawDetail current(PullRequestRead route, String expectedHead)
    {
        checkSha(expectedHead, "expectedHead");
        HostingPullRequestSnapshot observed = hosting.refresh(route.session(), route.repository().id(), route.number(), false);
        if (observed.request().repositoryId() != route.repository().id() || observed.request().number() != route.number()
                || observed.accountId() != route.session().accountId() || !observed.credentialScope().equals(route.session().credentialScope())
                || !expectedHead.equals(observed.detail().headSha())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The pull request or its revision changed. Refresh the pull request.");
        }
        return observed.detail();
    }

    static Snapshot collect(String title, String description, String head, Optional<String> base, List<DiffFile> files)
    {
        List<GuideEvidence> evidence = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        if (description != null && !description.isBlank()) {
            String text = cut(description, EXCERPT);
            evidence.add(new GuideEvidence("pr", "description", "PR", 1, 1 + (int) text.chars().filter(value -> value == '\n').count(), text));
            if (text.length() != description.length()) {
                gaps.add("Only the opening of the pull request description is included.");
            }
        }
        List<Passage> passages = new ArrayList<>();
        int missing = 0;
        int partial = 0;
        for (DiffFile file : files) {
            if (file.patch() == null || file.patch().isBlank() || file.filename().length() > 1024) {
                missing++;
                continue;
            }
            int before = passages.size();
            if (!extract(file, passages)) {
                partial++;
            }
            if (passages.size() == before) {
                missing++;
            }
        }
        if (missing > 0 || files.isEmpty()) {
            gaps.add(files.isEmpty() ? "No file patches are available." : missing + " files have no usable text patch.");
        }
        if (partial > 0) {
            gaps.add(partial + " patches are incomplete or contain lines too long to display.");
        }
        if (sample(passages, evidence, cut(description == null ? "" : description, EXCERPT)) < passages.size()) {
            gaps.add("This walkthrough samples changed passages. It does not cover the full patch.");
        }
        return new Snapshot(cut(title, 512), head, base, evidence, gaps);
    }

    private static boolean extract(DiffFile file, List<Passage> passages)
    {
        String path = file.filename().toLowerCase(Locale.ROOT);
        String kind = DOC.matcher(path).find() ? "doc" : TEST.matcher(path).find() ? "test-source" : "code";
        int added = 0;
        int removed = 0;
        boolean complete = true;
        ReviewDiffAnchors anchors;
        try {
            anchors = ReviewDiffAnchors.of(ImmutableList.of(file));
        }
        catch (NumberFormatException malformed) {
            return false;
        }
        for (ReviewDiffAnchors.Hunk hunk : anchors.hunks(file.filename())) {
            List<Line> right = hunk.lines().stream().filter(line -> line.kind() != '-').collect(toImmutableList());
            List<Line> left = hunk.lines().stream().filter(line -> line.kind() == '-').collect(toImmutableList());
            added += (int) right.stream().filter(line -> line.kind() == '+').count();
            removed += left.size();
            complete &= split(right, kind, passages);
            complete &= split(left, "removed", passages);
        }
        return complete && added == file.additions() && removed == file.deletions();
    }

    // Removed lines can be separated by surviving context. Never turn two runs into an invented contiguous excerpt.
    private static boolean split(List<Line> lines, String kind, List<Passage> passages)
    {
        boolean complete = true;
        for (int index = 0; index < lines.size(); ) {
            Line first = lines.get(index);
            int start = index;
            StringBuilder text = new StringBuilder();
            boolean changed = false;
            while (index < lines.size() && index - start < 30) {
                Line line = lines.get(index);
                if (line.line() != first.line() + index - start || first.line() < 1 || text.length() + line.text().length() + (index == start ? 0 : 1) > EXCERPT) {
                    break;
                }
                if (index > start) {
                    text.append('\n');
                }
                text.append(line.text());
                changed |= line.kind() != ' ';
                index++;
            }
            if (index == start) {
                complete = false;
                index++;
            }
            else if (changed && !text.toString().isBlank()) {
                passages.add(new Passage(kind, first.path(), first.line(), lines.get(index - 1).line(), text.toString()));
            }
        }
        return complete;
    }

    private static int sample(List<Passage> passages, List<GuideEvidence> evidence, String description)
    {
        // Prefer explained decisions and tests that exercise example values from the author's description.
        List<String> examples = EXAMPLE.matcher(description).results().limit(8).map(match -> match.group(1)).collect(toImmutableList());
        passages.sort(Comparator.comparingInt((Passage entry) -> entry.score(examples)).reversed());
        Set<String> paths = new HashSet<>();
        Map<String, Deque<Passage>> groups = new HashMap<>();
        List<Passage> rest = new ArrayList<>();
        for (Passage passage : passages) {
            if (paths.add(passage.path())) {
                groups.computeIfAbsent(passage.kind(), _ -> new ArrayDeque<>()).add(passage);
            }
            else {
                rest.add(passage);
            }
        }
        rest.forEach(passage -> groups.computeIfAbsent(passage.kind(), _ -> new ArrayDeque<>()).add(passage));
        // A single large implementation must not crowd out its tests, rationale or previous behavior.
        List<String> order = ImmutableList.of("code", "test-source", "code", "doc", "code", "code", "test-source", "code", "removed");
        int remaining = BUDGET;
        int count = 0;
        for (int turn = 0; !groups.isEmpty() && evidence.size() < MAX_SOURCES; turn++) {
            String kind = order.get(turn % order.size());
            Deque<Passage> group = groups.get(kind);
            if (group == null) {
                continue;
            }
            Passage passage = group.removeFirst();
            if (group.isEmpty()) {
                groups.remove(kind);
            }
            int cost = passage.path().length() + passage.text().length() + 80;
            if (cost <= remaining) {
                remaining -= cost;
                count++;
                evidence.add(new GuideEvidence("e" + count, passage.kind(), passage.path(), passage.start(), passage.end(), passage.text()));
            }
        }
        return count;
    }

    private record Passage(String kind, String path, int start, int end, String text)
    {
        int score(List<String> examples)
        {
            int comments = (int) EXPLANATION.matcher(text).results().limit(3).count();
            return comments + (DECISION.matcher(text).find() ? 1 : 0) + (examples.stream().anyMatch(text::contains) ? 4 : 0) + (kind.equals("doc") && start == 1 ? 6 : 0);
        }
    }

    record Snapshot(String title, String head, Optional<String> base, List<GuideEvidence> evidence, List<String> gaps)
    {
        Snapshot
        {
            requireNonNull(title, "title is null");
            checkSha(head, "head");
            checkOptionalSha(base, "base");
            evidence = ImmutableList.copyOf(evidence);
            gaps = ImmutableList.copyOf(gaps);
        }
    }
}
