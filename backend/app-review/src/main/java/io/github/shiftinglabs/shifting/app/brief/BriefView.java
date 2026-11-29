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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.ArtifactBrief;
import io.github.shiftinglabs.shifting.core.domain.ArtifactPage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * A pull request's brief as its page shows it.
 *
 * @param artifactId the conversation that holds the brief, once its first page was written
 * @param writingSince when the page being written now was asked for; empty when none is
 * @param failure why the last write left no page
 * @param versions every version written, oldest first
 */
public record BriefView(Optional<String> artifactId, Optional<Instant> writingSince, Optional<String> failure, List<Version> versions)
{
    public BriefView
    {
        requireNonNull(artifactId, "artifactId is null");
        requireNonNull(writingSince, "writingSince is null");
        requireNonNull(failure, "failure is null");
        versions = ImmutableList.copyOf(versions);
    }

    /**
     * One written version.
     *
     * @param page the saved page, which names the pull request head it was written from
     * @param verdict what the page concluded against the user's rules; empty when it was written with none
     */
    public record Version(ArtifactPage page, Optional<ArtifactBrief.Verdict> verdict)
    {
        public Version
        {
            requireNonNull(page, "page is null");
            requireNonNull(verdict, "verdict is null");
        }
    }
}
