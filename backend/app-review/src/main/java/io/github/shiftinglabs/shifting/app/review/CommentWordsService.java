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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.ai.BetterWordsService;
import io.github.shiftinglabs.shifting.app.service.ai.WordStyle;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Other words for a comment the user is about to post on a pull request, one of them as they write there. The samples of how they write
 * come only from that pull request's repository.
 */
@Service
public class CommentWordsService
{
    /** Asks an agent to mark the words it suggests, so that the user's card can offer them. Only the user puts them anywhere. */
    public static final String SUGGEST = "When asked for other words for the comment or a reply, your answer also holds them: only the new words, "
            + "as the user would type them, in one fenced block marked comment (```comment), with a longer fence when they hold a code block. "
            + "They are offered to the user and posted nowhere.";

    private static final Logger log = LoggerFactory.getLogger(CommentWordsService.class);

    private final BetterWordsService betterWords;
    private final PullRequestService pullRequests;
    private final ReviewVoice voice;

    CommentWordsService(BetterWordsService betterWords, PullRequestService pullRequests, ReviewVoice voice)
    {
        this.betterWords = requireNonNull(betterWords, "betterWords is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.voice = requireNonNull(voice, "voice is null");
    }

    /** The new words by how they say it, best first. They are only returned: nothing is saved or posted. */
    public Map<WordStyle, String> choices(String comment, Optional<String> workspaceId, String repository, int number)
    {
        return betterWords.choices(comment, samples(workspaceId, repository, number), repository, workspaceId);
    }

    /** Comments the user typed by hand on the pull request's repository, to show how they write; none when they cannot be read. */
    public List<String> samples(Optional<String> workspaceId, String repository, int number)
    {
        try {
            PullRequestRead route = pullRequests.prepareRead(workspaceId.orElse(null), repository, number);
            return voice.samples(route.repository().id(), route.login());
        }
        catch (RuntimeException unreadable) {
            log.debug("No samples of the user's comments on {}", repository, unreadable);
            return ImmutableList.of();
        }
    }
}
