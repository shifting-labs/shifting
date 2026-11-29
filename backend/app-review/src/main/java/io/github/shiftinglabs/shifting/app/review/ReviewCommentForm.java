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

import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The form a finding must have before it is saved as a review comment: the short, plain ask a person types on a line of
 * code. The comment is posted under the user's name, and the reasons have their own field, the walkthrough, which is
 * never posted. Fenced code is never measured, so a suggestion block alone is a whole comment.
 *
 * <p>Only what can be counted is refused: length, a kind label in front of the words, a crowd of code names, and a
 * third comment that opens like two others. How the ask is worded is the rules' business, because a person asks in more
 * ways than a list can hold.
 */
final class ReviewCommentForm
{
    private static final int MAX_WORDS = 40;
    private static final int MAX_NIT_WORDS = 20;
    private static final int MAX_SENTENCES = 4;
    private static final int MAX_NIT_SENTENCES = 2;
    private static final int MAX_CODE_NAMES = 2;
    private static final int MAX_SAME_OPENING = 2;
    // How a person repeats an earlier ask, as often as it applies.
    private static final String REPEATED_ASK = "same here";
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:['’-][\\p{L}\\p{N}]+)*");
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`\\n]*`");
    // A full stop after these does not end a sentence.
    private static final Pattern ABBREVIATION = Pattern.compile("\\b(?:e\\.g|i\\.e|vs|etc|cf|approx)\\.", Pattern.CASE_INSENSITIVE);
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.?!])[\"')\\]]*\\s+|\\n\\s*\\n");
    // A list item is one sentence: its marker starts a new one, and the dot of "1." ends none.
    private static final Pattern LIST_MARKER = Pattern.compile("^[ \\t]*(?:[*+-]|\\d{1,2}[.)])[ \\t]+", Pattern.MULTILINE);
    // The kind belongs to the title. In front of the posted words it marks the comment as generated.
    private static final Pattern LABEL = Pattern.compile("^[\\s*_]*(nit|suggestion|question)[*_]*\\s*:", Pattern.CASE_INSENSITIVE);

    private ReviewCommentForm() {}

    static void check(String title, String body)
    {
        boolean nit = title.regionMatches(true, 0, "Nit:", 0, 4);
        String prose = withoutFencedCode(body);
        Matcher label = LABEL.matcher(prose);
        if (label.find()) {
            throw new ReviewInvalidRequestException("body: drop the \"" + label.group(1) + ":\" label. "
                    + "The title carries the kind, and the body is posted as the user's own words");
        }
        long words = WORD.matcher(prose).results().count();
        int wordLimit = nit ? MAX_NIT_WORDS : MAX_WORDS;
        if (words > wordLimit) {
            throw new ReviewInvalidRequestException("body: " + words + " prose words exceeds " + wordLimit
                    + "; keep the ask and at most one short reason, and move the trigger, consequence and example into the walkthrough");
        }
        long names = INLINE_CODE.matcher(prose).results().count();
        if (names > MAX_CODE_NAMES) {
            throw new ReviewInvalidRequestException("body: " + names + " names in backticks exceeds " + MAX_CODE_NAMES
                    + "; the comment sits on the code it is about, so name only what the author must find or type");
        }
        List<String> sentences = sentences(INLINE_CODE.matcher(prose).replaceAll("code").strip());
        int sentenceLimit = nit ? MAX_NIT_SENTENCES : MAX_SENTENCES;
        if (sentences.size() > sentenceLimit) {
            throw new ReviewInvalidRequestException("body: " + sentences.size() + " sentences exceeds " + sentenceLimit
                    + "; keep the ask and the reason it needs, and move the rest into the walkthrough");
        }
    }

    /**
     * A person does not open comment after comment the same way, so the comments of one review may share their first two
     * words twice. A third is refused with those words and the two ways out a person takes.
     *
     * @param others the bodies of the review's other comments from the same run
     */
    static void checkOpening(String body, List<String> others)
    {
        Optional<String> opening = opening(body).filter(words -> !words.equals(REPEATED_ASK));
        long same = others.stream().map(ReviewCommentForm::opening).filter(other -> opening.isPresent() && other.equals(opening)).count();
        if (same >= MAX_SAME_OPENING) {
            throw new ReviewInvalidRequestException("body: " + same + " other comments of this review already open with \"" + opening.orElseThrow()
                    + "\". A person varies: open this one another way, or with \"" + REPEATED_ASK + "\" when it repeats an earlier ask");
        }
    }

    /** The first two words of a comment's prose in lower case, or nothing for a comment of fewer words, such as a suggestion block alone. */
    static Optional<String> opening(String body)
    {
        List<String> words = WORD.matcher(withoutFencedCode(body)).results().limit(2).map(word -> word.group().toLowerCase(Locale.ROOT)).toList();
        return words.size() < 2 ? Optional.empty() : Optional.of(String.join(" ", words));
    }

    /** Whether a comment opens with a kind label, as the reviewer's comments once did and a person's do not. */
    static boolean labelled(String body)
    {
        return LABEL.matcher(body).find();
    }

    /** The words of a comment outside its code blocks; an unclosed block counts as prose. */
    static long proseWords(String body)
    {
        String closed = body.lines().map(String::stripLeading).filter(line -> line.startsWith("```") || line.startsWith("~~~")).count() % 2 == 0 ? body : body + "\n```";
        return WORD.matcher(withoutFencedCode(closed)).results().count();
    }

    /**
     * Every finding about lines except a nit owes the user a walkthrough to read before posting: an example followed
     * through the code. Its wording is not measured, but it must show code.
     */
    static void checkWalkthrough(String title, boolean lines, Optional<String> walkthrough)
    {
        if (!lines || title.regionMatches(true, 0, "Nit:", 0, 4)) {
            return;
        }
        String text = walkthrough.orElseThrow(() -> new ReviewInvalidRequestException("walkthrough: required for a finding about lines, apart from a Nit:. "
                + "Follow one concrete example input through the code: each step as path:line with the code and the value it holds, "
                + "where the result differs from the expected one and whether that ran or was traced, then the fixed code"));
        withoutFencedCode(text, "walkthrough");
        if (text.lines().map(String::stripLeading).noneMatch(line -> line.startsWith("```") || line.startsWith("~~~"))) {
            throw new ReviewInvalidRequestException("walkthrough: show the code each step runs in fenced code blocks");
        }
    }

    private static String withoutFencedCode(String body)
    {
        return withoutFencedCode(body, "body");
    }

    private static String withoutFencedCode(String body, String field)
    {
        StringBuilder prose = new StringBuilder();
        String fence = "";
        for (String line : body.lines().toList()) {
            String stripped = line.stripLeading();
            if (fence.isEmpty() && (stripped.startsWith("```") || stripped.startsWith("~~~"))) {
                fence = stripped.substring(0, 3);
            }
            else if (!fence.isEmpty() && stripped.startsWith(fence)) {
                fence = "";
            }
            else if (fence.isEmpty()) {
                prose.append(line).append('\n');
            }
        }
        if (!fence.isEmpty()) {
            throw new ReviewInvalidRequestException(field + ": close the code fence before saving the comment");
        }
        return prose.toString();
    }

    private static List<String> sentences(String prose)
    {
        String items = LIST_MARKER.matcher(prose).replaceAll("\n\n");
        String guarded = ABBREVIATION.matcher(items).replaceAll(match -> match.group().replace('.', '\u0000'));
        return SENTENCE_END.splitAsStream(guarded).map(sentence -> sentence.replace('\u0000', '.').strip()).filter(sentence -> !sentence.isEmpty()).toList();
    }
}
