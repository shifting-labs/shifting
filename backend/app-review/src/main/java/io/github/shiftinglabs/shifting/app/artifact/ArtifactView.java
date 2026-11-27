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
package io.github.shiftinglabs.shifting.app.artifact;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.ArtifactOffer;
import io.github.shiftinglabs.shifting.core.domain.ArtifactPage;

import java.util.List;

import static java.util.Objects.requireNonNull;

/**
 * A conversation as its page shows it, apart from its agent events, which are read on their own: the conversation, the pages it offered,
 * its saved page versions without their HTML, and the questions with choices the agent is waiting on.
 *
 * @param questions the questions still open, available even when their events are outside the loaded history
 */
public record ArtifactView(Artifact artifact, List<ArtifactOffer> offers, List<ArtifactPage> pages, List<ApprovalRequest> questions)
{
    public ArtifactView
    {
        requireNonNull(artifact, "artifact is null");
        offers = ImmutableList.copyOf(offers);
        pages = ImmutableList.copyOf(pages);
        questions = ImmutableList.copyOf(questions);
    }
}
