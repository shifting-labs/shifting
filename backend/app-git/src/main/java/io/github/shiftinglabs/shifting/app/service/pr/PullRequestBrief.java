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
package io.github.shiftinglabs.shifting.app.service.pr;

import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * What a card or hover card shows of a stored pull request beyond its row: its description, and how many files and commits it has.
 *
 * @param description its description; empty when it has none
 * @param changedFiles how many files it changes, when the host said
 * @param commits how many commits it has, when its commits were read
 */
public record PullRequestBrief(String description, Optional<Integer> changedFiles, Optional<Integer> commits)
{
    private static final String COMMITTED = "committed";

    public PullRequestBrief
    {
        requireNonNull(description, "description is null");
        requireNonNull(changedFiles, "changedFiles is null");
        requireNonNull(commits, "commits is null");
    }

    static PullRequestBrief of(StoredPrDetail detail)
    {
        PrRawDetail raw = detail.raw();
        Optional<Integer> files = Optional.of(raw.changedFiles()).filter(count -> count >= 0);
        // A pull request always has a commit, so a detail that read none does not know how many.
        long read = detail.timeline().stream().filter(event -> COMMITTED.equals(event.event())).count();
        Optional<Integer> commits = detail.unavailableSections().contains(StoredPrDetail.COMMITS) || read == 0 ? Optional.empty() : Optional.of((int) read);
        return new PullRequestBrief(Optional.ofNullable(raw.body()).orElse(""), files, commits);
    }
}
