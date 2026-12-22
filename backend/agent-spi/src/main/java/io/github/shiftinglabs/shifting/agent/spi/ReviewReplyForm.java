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
package io.github.shiftinglabs.shifting.agent.spi;

import io.github.shiftinglabs.shifting.core.review.CommentProse;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * How a reply on a review thread reads: as the user would type it, because it is posted under their name. Every writer of
 * one gets the same {@link #RULES}.
 *
 * <p>Only what can be counted is refused: a long reply, and "Done." in front of a retelling of the change.
 */
public final class ReviewReplyForm
{
    static final int MAX_DONE_WORDS = 25;
    static final int MAX_WORDS = 60;
    // "done. want it in the docs too?" is how people type; past this, what follows "done." tells the change again.
    private static final int MAX_AFTER_DONE_WORDS = 12;

    public static final String RULES = """
            Write each reply on a pull request as the user would type it, and no more:
            - When the change does what the reviewer asked, "done" is the whole reply. They see the change, so never retell it,
              list what you touched, or name the commit.
            - Add one short clause only for what they cannot see there: a part you left out, another way you took, a follow-up.
              Never say done for a part that is not.
            - Answer a question first and directly: yes, no, or the fact. To disagree, give the one reason that decides it.
            - Aim for 10 words. The limits are %s words when you did what was asked and %s otherwise, code blocks not counted.
            - Everyday words, at most one name in backticks. No praise such as "good catch", greeting, sign-off or summary.
              Lower case and no full stop are fine. Vary how replies open; "done" may repeat.
            """.formatted(MAX_DONE_WORDS, MAX_WORDS);

    // A reply that says the change was made, after any courtesy in front of it.
    private static final Pattern DONE = Pattern.compile("^\\W*(?:(?:thanks|thank you|good catch|good point|agreed|confirmed|yes|right|and)\\W+)*"
            + "(?:done|fixed|applied|updated|addressed|added|removed|dropped|deleted|renamed|reworded|moved|changed|replaced|trimmed)\\b", Pattern.CASE_INSENSITIVE);
    // "Done: ..." or "Fixed in 1a2b3c4. ...": the word that was the whole reply, then the retelling.
    private static final Pattern RETOLD = Pattern.compile("^\\W*(?:done|fixed|applied|updated|addressed)(?:\\s+in\\s+`?[0-9a-f]{7,40}`?)?\\s*(?:[:.;!\\n—–]|\\s-\\s)\\s*\\w",
            Pattern.CASE_INSENSITIVE);

    private ReviewReplyForm() {}

    /**
     * What to change before the reply is posted, or empty when it can go as it is.
     *
     * @param done whether the change does what the reviewer asked, when the writer said so; the reply's own opening tells otherwise
     */
    public static Optional<String> problem(String body, boolean done)
    {
        String prose = CommentProse.outsideCode(body).orElse(body).strip();
        int words = CommentProse.words(prose).size();
        if (words > MAX_AFTER_DONE_WORDS && RETOLD.matcher(prose).find()) {
            return Optional.of("The reply retells the change, which the reviewer sees. Write \"done\" alone, or \"done, but ...\" with only what the change does not show");
        }
        int limit = done || DONE.matcher(prose).find() ? MAX_DONE_WORDS : MAX_WORDS;
        return words <= limit ? Optional.empty()
                : Optional.of("The reply has " + words + " words and the limit is " + limit + ". Keep the answer and at most one reason, as the user would type it");
    }

    /** The user's own comments as samples of how they type, to follow {@link #RULES}; empty without any. */
    public static String samples(List<String> comments)
    {
        if (comments.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("Review comments the user typed by hand on this repository. Match their length, openings, casing and punctuation, ")
                .append("but take no content from them and do not copy slips of spelling or grammar:\n");
        comments.forEach(comment -> text.append("- ").append(comment.replace("\n", "\n  ")).append('\n'));
        return text.toString();
    }
}
