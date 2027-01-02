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
package io.github.shiftinglabs.shifting.app.answers;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.answers.AnswersView.Change;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService.DiffFile;
import io.github.shiftinglabs.shifting.app.git.command.GitText;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;

/**
 * Shares out what a click sends: each part of a commented file goes to the nearest comment on it, and every other file stands on its own,
 * so nothing goes out that the card does not show.
 */
record AnswerChanges(Map<Long, Change> byComment, List<Change> others)
{
    /** Lines of one change a card draws; its file on this Mac has the rest. */
    private static final int LINES = 200;
    private static final Pattern HUNK = Pattern.compile("@@ -(\\d+)");

    AnswerChanges
    {
        byComment = ImmutableMap.copyOf(byComment);
        others = ImmutableList.copyOf(others);
    }

    /** A comment the change answers, and the line it is on. */
    record Place(long commentId, String path, Optional<Integer> line) {}

    static AnswerChanges of(List<DiffFile> files, List<Place> places)
    {
        ImmutableMap.Builder<Long, Change> byComment = ImmutableMap.builder();
        ImmutableList.Builder<Change> others = ImmutableList.builder();
        for (DiffFile file : files) {
            List<String> hunks = hunks(file.patch().orElse(""));
            List<Place> commented = places.stream().filter(place -> place.path().equals(file.path())).collect(toImmutableList());
            if (commented.isEmpty() || hunks.isEmpty()) {
                others.add(change(file.path(), file.additions(), file.deletions(), hunks));
                continue;
            }
            Map<Long, List<String>> near = new LinkedHashMap<>();
            for (String hunk : hunks) {
                Place nearest = commented.stream().min(Comparator.comparingInt(place -> Math.abs(place.line().orElse(0) - start(hunk)))).orElseThrow();
                near.computeIfAbsent(nearest.commentId(), _ -> new ArrayList<>()).add(hunk);
            }
            near.forEach((commentId, parts) -> byComment.put(commentId, change(file.path(), count(parts, '+'), count(parts, '-'), parts)));
        }
        return new AnswerChanges(byComment.buildKeepingLast(), others.build());
    }

    private static Change change(String path, int additions, int deletions, List<String> hunks)
    {
        List<String> lines = hunks.stream().flatMap(hunk -> GitText.lines(hunk).stream()).collect(toImmutableList());
        return new Change(path, additions, deletions, String.join("\n", lines.subList(0, Math.min(lines.size(), LINES))), lines.size() > LINES);
    }

    /** The patch from its first hunk on, cut where each hunk starts. */
    private static List<String> hunks(String patch)
    {
        int first = patch.startsWith("@@ ") ? 0 : patch.indexOf("\n@@ ") + 1;
        return first == 0 && !patch.startsWith("@@ ") ? ImmutableList.of()
                : Splitter.on("\n@@ ").splitToStream(patch.substring(first)).map(hunk -> hunk.startsWith("@@ ") ? hunk : "@@ " + hunk).collect(toImmutableList());
    }

    private static int start(String hunk)
    {
        Matcher header = HUNK.matcher(hunk);
        return header.lookingAt() ? Integer.parseInt(header.group(1)) : 0;
    }

    private static int count(List<String> hunks, char kind)
    {
        return (int) hunks.stream().flatMap(hunk -> GitText.lines(hunk).stream().skip(1)).filter(line -> !line.isEmpty() && line.charAt(0) == kind).count();
    }
}
