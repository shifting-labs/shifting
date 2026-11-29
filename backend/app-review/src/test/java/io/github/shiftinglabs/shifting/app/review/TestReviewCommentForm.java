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
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestReviewCommentForm
{
    @Test
    void acceptsTheWaysAPersonAsks()
    {
        for (String body : ImmutableList.of(
                "static import",
                "ditto",
                "this guard looks wrong",
                "same here, why not throw",
                "could you please split this into smaller methods, it is hard to follow now",
                "I think \"isPresent\" reads better for this assertion",
                "can we use a Set here, maybe `contains` runs a lot",
                "use `ImmutableSet.of()`",
                "```suggestion\nreturn value;\n```",
                "could you write the guard like:\n```\nif (value == null) {\n}\n```")) {
            ReviewCommentForm.check("Unchecked input", body);
        }
        ReviewCommentForm.check("Nit: shorter name", "rename `tmp` to `pending`");
        ReviewCommentForm.check("Question: why two lookups", "`find()` runs twice for each key, why is the second lookup needed?");
    }

    @Test
    void refusesAKindLabelInFrontOfTheWords()
    {
        refused("Nit: shorter name", "Nit: rename `tmp` to `pending`", "drop the \"Nit:\" label");
        refused("Reuse the reader", "suggestion: reuse the shared reader", "drop the \"suggestion:\" label");
        refused("Question: why two lookups", "**Question:** why is the second lookup needed?", "drop the \"Question:\" label");
        refused("Nit: shorter name", "```suggestion\nint pending;\n```\nnit: shorter", "drop the \"nit:\" label");
        // The word alone, or a label that is not a kind, is the person's own wording.
        ReviewCommentForm.check("Nit: shorter name", "nit, rename this");
        ReviewCommentForm.check("Unchecked input", "Question for later: does the planner retry here?");
    }

    @Test
    void refusesAThirdCommentThatOpensLikeTwoOthers()
    {
        List<String> others = ImmutableList.of("can we reuse the reader?", "Can we test the empty case", "why not throw here?", "```suggestion\nreturn value;\n```");

        assertThatThrownBy(() -> ReviewCommentForm.checkOpening("can we drop this lookup", others)).isInstanceOf(ReviewInvalidRequestException.class)
                .hasMessageContaining("2 other comments of this review already open with \"can we\"").hasMessageContaining("same here");
        ReviewCommentForm.checkOpening("why not drop this lookup", others);
        ReviewCommentForm.checkOpening("could we drop this lookup", others);
        // A suggestion alone and a one-word comment open with nothing, and a repeated ask is said the way a person says it.
        ReviewCommentForm.checkOpening("```suggestion\nreturn value;\n```", others);
        ReviewCommentForm.checkOpening("ditto", ImmutableList.of("ditto", "ditto"));
        ReviewCommentForm.checkOpening("same here, drop the lookup", ImmutableList.of("same here", "Same here, use the reader", "same here as above"));
    }

    @Test
    void limitsCodeNames()
    {
        ReviewCommentForm.check("Unchecked input", "check that either `FIRST_KEY` or `SECOND_KEY` is set before the test runs");
        refused("Unchecked input", "Use `find()` and `get()` in `Reader` here", "3 names in backticks exceeds 2");
        // Code in a fence is the change itself, not a name in the ask.
        ReviewCommentForm.check("Unchecked input", "use the existing splitter\n\n```suggestion\nreturn `a` + `b` + `c` + `d`;\n```");
    }

    @Test
    void limitsSentencesAndWordsAndNeverMeasuresCode()
    {
        refused("Unchecked input", "Add a guard. One. Two. Three. Four.", "5 sentences exceeds 4");
        refused("Nit: shorter name", "Rename it. It is long. It is also vague.", "3 sentences exceeds 2");
        refused("Unchecked input", "Add a guard. " + "word ".repeat(38), "41 prose words exceeds 40");
        refused("Nit: shorter name", "Rename it. " + "word ".repeat(19), "21 prose words exceeds 20");
        refused("Unchecked input", "Add a guard.\n```java\nint a = 1;", "close the code fence");
        // Dots in code, abbreviations and decimals end no sentence, and fenced code is left out.
        ReviewCommentForm.check("Unchecked input", "Use `rows.get(0).value()` here, e.g. for the 1.5 factor. It avoids the copy. That holds for v2.1 too. "
                + "Nothing else changes.\n```java\nOne. Two. Three. Four. Five. Six.\n```");
    }

    @Test
    void countsEachListItemAsOneSentence()
    {
        ReviewCommentForm.check("Unchecked input", "Two changes are needed:\n1. Use `openlineage` as the name.\n2. Set the transport.\n3. Drop the old key.");
        ReviewCommentForm.check("Unchecked input", "Fix the example:\n* use `openlineage`\n* set the transport\n- drop the old key");
        refused("Unchecked input", "Fix the example:\n1. One.\n2. Two.\n3. Three.\n4. Four.", "5 sentences exceeds 4");
    }

    private static void refused(String title, String body, String message)
    {
        assertThatThrownBy(() -> ReviewCommentForm.check(title, body)).isInstanceOf(ReviewInvalidRequestException.class).hasMessageContaining(message);
    }
}
