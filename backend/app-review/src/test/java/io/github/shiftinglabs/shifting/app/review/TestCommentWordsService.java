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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.ai.BetterWordsService;
import io.github.shiftinglabs.shifting.app.service.ai.WordStyle;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TestCommentWordsService
{
    private static final String REPOSITORY = "owner/repo";
    private static final HostingInstance INSTANCE = new HostingInstance(7, GITLAB, URI.create("https://gitlab.example.test"), URI.create("https://gitlab.example.test/api/v4"));
    private static final PullRequestRead ROUTE = new PullRequestRead(new HostingReadSession(9, "token", new HostingAccess(INSTANCE, "token")),
            new HostingRepository(12, INSTANCE.id(), "21", REPOSITORY, URI.create("https://gitlab.example.test/owner/repo"),
                    URI.create("https://gitlab.example.test/owner/repo.git"), Optional.empty(), Optional.of("main")), 7, "me");

    private final BetterWordsService betterWords = mock(BetterWordsService.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final ReviewVoice voice = mock(ReviewVoice.class);
    private final CommentWordsService service = new CommentWordsService(betterWords, pullRequests, voice);

    @Test
    void readsSamplesOnlyFromThePullRequestsOwnRepository()
    {
        when(pullRequests.prepareRead("ws-1", REPOSITORY, 7)).thenReturn(ROUTE);
        when(voice.samples(12L, "me")).thenReturn(ImmutableList.of("static import"));
        when(betterWords.choices("Please import this.", ImmutableList.of("static import"), REPOSITORY, Optional.of("ws-1")))
                .thenReturn(ImmutableMap.of(WordStyle.LIKE_YOU, "import this"));

        assertThat(service.choices("Please import this.", Optional.of("ws-1"), REPOSITORY, 7)).containsExactly(Map.entry(WordStyle.LIKE_YOU, "import this"));
        verify(voice).samples(12L, "me");
        verifyNoMoreInteractions(voice);
    }

    @Test
    void rewordsWithoutSamplesThatCannotBeRead()
    {
        when(pullRequests.prepareRead((String) any(), anyString(), anyInt())).thenThrow(new IllegalArgumentException("Request belongs to another workspace repository"));
        when(voice.samples(anyLong(), anyString())).thenReturn(ImmutableList.of("from somewhere else"));
        when(betterWords.choices("Please import this.", ImmutableList.of(), REPOSITORY, Optional.of("ws-2"))).thenReturn(ImmutableMap.of(WordStyle.SHORTER, "import?"));

        assertThat(service.choices("Please import this.", Optional.of("ws-2"), REPOSITORY, 7)).containsOnlyKeys(WordStyle.SHORTER);
    }
}
