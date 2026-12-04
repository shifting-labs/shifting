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
package io.github.shiftinglabs.shifting.app.web.agent;

import io.github.shiftinglabs.shifting.app.review.CommentWordsService;
import io.github.shiftinglabs.shifting.app.service.ai.BetterWordsService;
import io.github.shiftinglabs.shifting.app.service.ai.WordStyle;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent")
public class BetterWordsController
{
    private final BetterWordsService betterWords;
    private final CommentWordsService commentWords;

    public BetterWordsController(BetterWordsService betterWords, CommentWordsService commentWords)
    {
        this.betterWords = requireNonNull(betterWords, "betterWords is null");
        this.commentWords = requireNonNull(commentWords, "commentWords is null");
    }

    @PostMapping("/better-words")
    public BetterWordsResponse improve(@RequestBody BetterWordsRequest request)
    {
        return new BetterWordsResponse(betterWords.improve(request.text(), request.repository(), request.workspaceId().filter(value -> !value.isBlank())));
    }

    /** Other words for a comment on a pull request, one of them as the user writes there. */
    @PostMapping("/comment-words")
    public List<CommentWordsResponse> choices(@RequestBody CommentWordsRequest request)
    {
        return commentWords.choices(request.text(), request.workspaceId().filter(value -> !value.isBlank()), request.repository(), request.number())
                .entrySet().stream().map(choice -> new CommentWordsResponse(choice.getKey(), choice.getValue())).collect(toImmutableList());
    }

    public record CommentWordsRequest(String text, String repository, int number, Optional<String> workspaceId) {}

    public record CommentWordsResponse(WordStyle style, String text) {}

    public record BetterWordsRequest(String text, Optional<String> repository, Optional<String> workspaceId) {}

    public record BetterWordsResponse(String text) {}
}
