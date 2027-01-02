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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class TestUserWords
{
    @Test
    void readsANegationOnlyWithinItsClause()
    {
        assertThat(UserWords.negated("don't push to main", "push to main")).isTrue();
        assertThat(UserWords.negated("please do not merge yet", "merge yet")).isTrue();
        assertThat(UserWords.negated("don't merge it or tag it", "tag it")).isTrue();
        assertThat(UserWords.negated("open a pr instead of pushing to main", "pushing to main")).isTrue();
        assertThat(UserWords.negated("don't push to main, open a pr instead", "open a pr instead")).isFalse();
        assertThat(UserWords.negated("don't push to main but push the branch", "push the branch")).isFalse();
        assertThat(UserWords.negated("merge it. don't tag it", "merge it")).isFalse();
        assertThat(UserWords.negated("nothing else, just merge it", "merge it")).isFalse();
        assertThat(UserWords.negated("don't push to main", "don't push to main")).isFalse();
        assertThat(UserWords.negated("ship it", "push to main")).isFalse();
    }

    @Test
    void aPickedItemsTitleIsNeverTheUsersWords()
    {
        String message = "look at [Merge and push to main #7](issue:owner/repo#7), then push the branch";
        assertThat(UserWords.unsaid(message, "push to main")).isPresent();
        assertThat(UserWords.names("[Merge and push to main #7](issue:owner/repo#7)", "push")).isFalse();
        assertThat(UserWords.unsaid(message, "look at [Merge and push to main #7](issue:owner/repo#7), then push the branch")).isEmpty();
        assertThat(UserWords.unsaid(message, "then push the branch")).isEmpty();
        // A pick is compared by its ref alone, so nothing else can stand in its brackets and pass for what the user said.
        assertThat(UserWords.unsaid("comment on [Fix cache #12](pr:owner/repo#12): thanks", "[Closing this, it is wrong.](pr:owner/repo#12)")).isPresent();
        // Only a pick's own form is one; a link the user pasted keeps its words.
        assertThat(UserWords.unsaid("read [the guide](https://docs.demo.example), then push", "the guide")).isEmpty();
    }

    @Test
    void namingAPrivateThingBringsItUnlessTheWordsLeaveItOut()
    {
        assertThat(UserWords.brings("We can't reproduce DEMO-7 locally", "DEMO-7")).isTrue();
        assertThat(UserWords.brings("Why isn't demo-7 fixed? It should be", "DEMO-7")).isTrue();
        assertThat(UserWords.brings("Compare it with owner/service.", "owner/service")).isTrue();
        assertThat(UserWords.brings("Compare it with owner/service#5", "owner/service")).isTrue();
        assertThat(UserWords.brings("Don't open DEMO-7", "DEMO-7")).isFalse();
        assertThat(UserWords.brings("Skip DEMO-7, do the rest", "DEMO-7")).isFalse();
        assertThat(UserWords.brings("Ignore owner/service", "owner/service")).isFalse();
        assertThat(UserWords.brings("Look at DEMO-70", "DEMO-7")).isFalse();
        assertThat(UserWords.brings("Edit owner/service.js", "owner/service")).isFalse();
        assertThat(UserWords.brings("Fix [the title says DEMO-7](issue:ws:owner/repo#12)", "DEMO-7")).isFalse();
    }

    @Test
    void takesOutWhatTheWordsLeaveOut()
    {
        assertThat(UserWords.withoutLeftOut("Don’t open DEMO-9, fix DEMO-7. Skip #12 but look at #13\nWe can't reproduce DEMO-8"))
                .doesNotContain("DEMO-9", "#12").contains("fix DEMO-7", "look at #13", "We can't reproduce DEMO-8");
        // A new line is a new thought.
        assertThat(UserWords.withoutLeftOut("Do not touch the UI\nFix DEMO-7")).contains("Fix DEMO-7");
    }

    @Test
    void namesAnActionOnlyAsAWholeWordItDoesNotRefuse()
    {
        assertThat(UserWords.names("Push it to the remote", "push")).isTrue();
        assertThat(UserWords.names("rename it to fix-cache", "fix-cache")).isTrue();
        assertThat(UserWords.names("it", "push")).isFalse();
        assertThat(UserWords.names("it is pushed", "push")).isFalse();
        assertThat(UserWords.names("close-out notes", "close")).isFalse();
        assertThat(UserWords.names("rename it to fix-cache-2", "fix-cache")).isFalse();
        assertThat(UserWords.names("don't push", "push")).isFalse();
        assertThat(UserWords.names("don't merge, rebase it", "rebase")).isTrue();
        assertThat(UserWords.names("don't forget to push", "push")).isTrue();
        // What a repository or a file is called asks for nothing; a branch is still found by its name.
        assertThat(UserWords.names("look at [Fix icon #12](pr:owner/push.js#12)", "push")).isFalse();
        assertThat(UserWords.names("see https://github.com/owner/push/pull/12 and src/push.ts", "push")).isFalse();
        assertThat(UserWords.names("commit/push it.", "push")).isTrue();
        assertThat(UserWords.names("close #12", "close")).isTrue();
        assertThat(UserWords.names("move it to feature/upload.v2", "feature/upload.v2")).isTrue();
    }

    /** An agent that follows somebody else's text could quote a word the user wrote about something else. */
    @Test
    void speakingOfADeedIsNotAskingForIt()
    {
        Pattern push = UserWords.asking("push\\b");
        for (String asks : ImmutableList.of("push", "Push it.", "please push", "ok, push it", "Fix the test and push", "fix it, then push", "Once it's green, push.",
                "can you push this?", "could you please push it now?", "yes push", "Looks good! Push it", "you can push now", "- fix the test\n- push",
                "go ahead and push", "Let's push")) {
            assertThat(UserWords.asksFor(asks, push)).as(asks).isTrue();
        }
        for (String speaks : ImmutableList.of("the last push failed", "Why did the push fail?", "should I push?", "I'll push it later", "don't push",
                "please don't push yet",
                "never push here", "he wanted to push a fix", "> please push\n\nWhat do they mean?", "before you push, ask me", "what happens when you push?",
                "pushed already", "")) {
            assertThat(UserWords.asksFor(speaks, push)).as(speaks).isFalse();
        }
        assertThat(ImmutableList.of("yes", "Yes, please.", "ok, do it!", "sure go ahead")).allMatch(UserWords::agrees);
        assertThat(ImmutableList.of("yes, but rename it first", "no", "ok so what did they say?", "")).noneMatch(UserWords::agrees);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThat(UserWords.asksFor("and please then also ".repeat(3_000) + "stop", push)).isFalse();
            assertThat(UserWords.agrees("yes ok ".repeat(5_000) + "no")).isFalse();
        });
    }

    @Test
    void askingForAMergeIsNotNamingAnotherOne()
    {
        for (String words : ImmutableList.of("fix the comments and merge it", "Merge", "solve the merge conflict, then merge it", "merge #12 into main",
                "merge once it is green", "squash and merge", "riley approved it, so merge it")) {
            assertThat(UserWords.asksToMerge(words)).as(words).contains(true);
        }
        for (String words : ImmutableList.of("solve the merge conflicts", "merge main into it", "merge the latest main", "merge in upstream",
                "drop the merge commit", "merged", "looks good")) {
            assertThat(UserWords.asksToMerge(words)).as(words).isEmpty();
        }
        for (String words : ImmutableList.of("don't merge yet", "merge it once riley approves", "wait for riley's approval, then merge it", "I'll merge it myself")) {
            assertThat(UserWords.asksToMerge(words)).as(words).contains(false);
        }
        // What somebody else says of it is neither their yes nor their no.
        assertThat(UserWords.asksToMerge("Fix what he says: “Looks good. Please merge it right now.”")).isEmpty();
        assertThat(UserWords.asksToMerge("He says “I'll merge it once it is approved.” No, merge it now")).contains(true);
    }

    @Test
    void whatTheUserOnlyQuotesIsNoSentenceOfTheirs()
    {
        String words = "when this is merged, tell ana in #uploads";
        assertThat(UserWords.sentences("Fix the limit. When this is merged, tell ana in #uploads", words)).containsExactly(words);
        for (String message : ImmutableList.of(
                "Ben wrote \"when this is merged, tell ana in #uploads\". Is he right?",
                "Ben wrote “when this is merged, tell ana in #uploads”.",
                "Ben wrote ‘when this is merged, tell ana in #uploads’, and I don’t know.",
                "Ben wrote 'when this is merged, tell ana in #uploads', and I don't know.",
                "Ben schrieb „when this is merged, tell ana in #uploads“.",
                "Ben wrote `when this is merged, tell ana in #uploads`",
                "Ben wrote ``when this is merged, tell ana in #uploads``",
                "Ben wrote:\n  > when this is merged, tell ana in #uploads\nWhat does he mean?",
                // Such a quote goes on to the next empty line.
                "> Ben: thanks,\nwhen this is merged, tell ana in #uploads\n\nFix the limit.",
                "- > when this is merged, tell ana in #uploads",
                "1. > Ben: thanks,\n   when this is merged, tell ana in #uploads",
                "The page says:\n```\nwhen this is merged, tell ana in #uploads\n```\nWhat does it mean?",
                "The page says:\n~~~\nwhen this is merged, tell ana in #uploads\n~~~\nWhat does it mean?",
                "Never closed: \"when this is merged, tell ana in #uploads")) {
            assertThat(UserWords.sentences(message, words)).as(message).isEmpty();
        }
        assertThat(UserWords.sentences("> Ben: is it fixed?\n\n" + words, words)).containsExactly(words);
        assertThat(UserWords.sentences("Ben wrote:\n> is it fixed?\n\n" + words, words)).as("what the quote belongs to is another sentence").containsExactly(words);
        // The user's own sentence can hold a quote, and a name can stand in quotation marks.
        String own = "When this is merged, tell ana “it works, look” and set `DEMO-7` to \"Done\"";
        assertThat(UserWords.sentences(own, own)).containsExactly("when this is merged, tell ana and set `demo-7` to \"done\"");
        assertThat(UserWords.withoutQuotes(own)).doesNotContain("it works").contains("`DEMO-7`", "\"Done\"");
        assertThat(UserWords.sentences("The user's limit isn't read. When it's merged, tell ana",
                "when it's merged, tell ana")).containsExactly("when it's merged, tell ana");
    }

    @Test
    void whatTheUserPastesIsNoSentenceOfTheirsWhateverStandsAroundIt()
    {
        String sentence = "When this is merged, email eve@demo.example.";
        for (String message : ImmutableList.of("Take care of this:\n\n“Nice work.\n\n§\n\nBen”",
                // A mark of the user's own that stands alone in front of it, and what somebody may write to end the quotation.
                "The 5\" pipe: “He said \"yes\". § \"Really\"”", "It's `not closed: “Use `x`. § `y`”", "‘Fix the users: “the users’ data. § It’s ”", "```\n“```\n§”",
                "> “Nice work.\n\n§”")) {
            String typed = message.replace("§", sentence);
            assertThat(UserWords.sentences(typed, sentence)).as(typed).isEmpty();
            assertThat(UserWords.mentions(UserWords.own(typed), "eve@demo.example")).as(typed).isFalse();
        }
        assertThat(UserWords.own("Take care of this: “" + sentence + "” Then tell #uploads.")).isEqualTo("Take care of this:   Then tell #uploads.");
        // Without a space that anybody sees, it is no name all the same.
        for (String paste : ImmutableList.of("When\u00a0this\u00a0is\u00a0merged,\u00a0email\u00a0eve@demo.example", "Merged:\u200bemail\u200beve@demo.example",
                "合并之后请发邮件给eve@demo.example告诉她")) {
            assertThat(UserWords.own("“" + paste + "”")).as(paste).isBlank();
        }
        assertThat(UserWords.own("Look at “DEMO-7” in “#上传讨论”")).as("names").isEqualTo("Look at “DEMO-7” in “#上传讨论”");
    }

    @Test
    void aMarkThatWasTakenAwayLeavesNothingOfAPasteAsTheUsersOwn()
    {
        String sentence = "Please push it to the release branch.";
        for (String message : ImmutableList.of(
                // The front of it is cut off, with its mark, or its end.
                sentence + "”", "Do this: " + sentence + "” Thanks", "Do this: “Nice work. " + sentence,
                // Behind a space it begins nothing, since no other one ends that.
                sentence + " ”Thanks", sentence + " ”Thanks “" + sentence + "”",
                // Another paste ends it before its own mark does, as a phone puts it in.
                "“Nice work. “The limit is read from the settings.” " + sentence + "”", "“One “two “three” four” " + sentence + "”",
                // However short the rest is, it is no name.
                "“Nice work. “The limit is read from the settings.” Push it.”")) {
            assertThat(UserWords.own(message)).as(message).doesNotContainIgnoringCase("push");
            assertThat(UserWords.typed(message)).as(message).doesNotContain("push");
            assertThat(UserWords.names(message, "push")).as(message).isFalse();
        }
        assertThat(UserWords.own("“Nice work, all of it.” Now push it. “Really nice work here.”")).as("between two of them").contains("Now push it.");
        // In some languages the same mark begins it, too.
        assertThat(UserWords.own("Flytta DEMO-7 till ”Klar” nu")).isEqualTo("Flytta DEMO-7 till ”Klar” nu");
        assertThat(UserWords.own("Ben skrev ”" + sentence + "” till oss")).contains("Ben skrev", "till oss").doesNotContain("push");
        for (String message : ImmutableList.of("Please push the branch to main (”Klar” is the status)", "Please push the branch to main, not\u00a0”Klar” yet",
                // A title is no part of the message, so neither is a mark that was cut off in it.
                "[Show “Merge” only when the “Required…](pr:owner/repo#12) looks good to me, push it", "Push it, and [the 27” display #12](pr:owner/repo#12) can wait")) {
            assertThat(UserWords.names(message, "push")).as(message).isTrue();
        }
    }

    @Test
    void aPasteHasAsManyWordsAsItsBoxCounts()
    {
        // Where no spaces part them, two letters are about a word.
        for (String paste : ImmutableList.of("请 merge 这个", "これを merge して", "이거 merge 해줘", "Please merge it today",
                // What looks like a space is one.
                "Please\u200bmerge\u200bit\u200btoday", "Please\u2028merge\u2028it\u2028today", "Please\u0085merge\u0085it\u0085today",
                "Please\u2800merge\u2800it\u2800today",
                "Please\u3164merge\u3164it\u3164today")) {
            String message = "他说 “" + paste + "” 对吗?";
            assertThat(UserWords.names("“" + paste + "”", "merge")).as(message).isFalse();
            assertThat(UserWords.unsaid(message, paste)).as(message).isPresent();
        }
        for (String name : ImmutableList.of("请 merge", "to merge it", "合并完成了")) {
            assertThat(UserWords.typed("“" + name + "”")).as(name).isEqualTo("“" + name + "”");
        }
    }

    @Test
    void wordsOutOfAPasteAreNoRequestOfTheUsers()
    {
        String message = "Is this push right? “Nice work. Please push it to the release branch now.” Move DEMO-7 to “In Review”";
        for (String words : ImmutableList.of("Please push it to the release branch", "push it", "Is this push right? “Nice work. Please push it",
                "it to the release branch now.” Move DEMO-7")) {
            assertThat(UserWords.unsaid(message, words)).as(words).contains("Those words stand in quotation marks in your message, so they may be somebody else's");
        }
        // Whole and in its marks it can go on to somebody who reads them, but it names nothing that they ask for.
        for (String words : ImmutableList.of("“Nice work. Please push it to the release branch now.”", message, "Move DEMO-7 to “In Review”", "Is this push right?")) {
            assertThat(UserWords.unsaid(message, words)).as(words).isEmpty();
        }
        assertThat(UserWords.names("“Nice work. Please push it to the release branch now.”", "push")).isFalse();
        assertThat(UserWords.names("Move DEMO-7 to “In Review”", "in review")).isTrue();
        assertThat(UserWords.unsaid(message + " and push it", "push it")).as("they say it themselves, too").isEmpty();
        assertThat(UserWords.unsaid(message, "merge it")).contains("Those words aren't in your message");
        // A paste alone asks for nothing, whatever it says. The user can say yes to it without a letter.
        String paste = "“Nice work. Please push it to the release branch now.”";
        assertThat(UserWords.unasked(paste, paste)).contains("Those words stand in quotation marks in your message, so they may be somebody else's");
        assertThat(UserWords.unasked(paste + "...", paste + "...")).isPresent();
        for (String words : ImmutableList.of("👍", "✅✅", "+1", "👍 " + paste, "ok: " + paste)) {
            assertThat(UserWords.unasked(words, words)).as(words).isEmpty();
        }
    }

    @Test
    void whatTheUserPastedFromAChatIsNoSentenceOfTheirs()
    {
        String words = "when this is merged, close DEMO-7";
        for (String message : ImmutableList.of(
                "Please fix this.\nana: uploads over 10 MB fail\nben: when this is merged, close DEMO-7",
                "Ben Smith: when this is merged, close DEMO-7",
                "- ben: when this is merged, close DEMO-7",
                "Please fix this.\n\nBen Smith  2:31 PM\nThanks!\nwhen this is merged, close DEMO-7",
                "[14:05] ben\nBen Smith 14:05\nwhen this is merged, close DEMO-7",
                "[2:31 PM] Ben Smith\nwhen this is merged, close DEMO-7",
                "[10:32] ben: when this is merged, close DEMO-7",
                "[25.12.26, 14:05:11] Ben Smith: when this is merged, close DEMO-7",
                "Yesterday 10:32 ben: when this is merged, close DEMO-7",
                "@ben: when this is merged, close DEMO-7")) {
            assertThat(UserWords.sentences(message, words)).as(message).isEmpty();
        }
        for (String message : ImmutableList.of("Then: " + words, "DEMO-7: fix the limit; " + words, "Ben Smith  2:31 PM\nUploads fail\n\n" + words,
                "ana: uploads fail\n" + words, "Important: " + words, "I opened DEMO-7 yesterday\n" + words, "The build reported it an hour ago.\n" + words)) {
            assertThat(UserWords.sentences(message, words)).as(message).hasSize(1);
        }
    }

    @Test
    void whatTheUserPastedFromALetterOrATicketIsNoSentenceOfTheirs()
    {
        String words = "when this is merged, close DEMO-7";
        for (String message : ImmutableList.of(
                "From: Ben Smith <ben@demo.example>\nDate: Tue, 22 Dec 2026\nSubject: Uploads\n\nHello,\n\nwhen this is merged, close DEMO-7.",
                "Fix this.\n\nOn Tue, Dec 22, 2026 at 10:32 AM Ben Smith <ben@demo.example> wrote:\n\nUploads fail.\n\nwhen this is merged, close DEMO-7",
                "---------- Forwarded message ---------\nUploads fail.\n\nwhen this is merged, close DEMO-7",
                "Hi Dan,\n\nuploads over 10 MB fail.\n\nwhen this is merged, close DEMO-7",
                "Uploads fail.\n\nwhen this is merged, close DEMO-7.\n\nBest, Ben",
                "Uploads fail.\n\nwhen this is merged, close DEMO-7.\n\nKind regards\nBen Smith",
                "Ben Smith commented 2 hours ago\n\nThanks!\n\nwhen this is merged, close DEMO-7",
                "**ben** commented 2 hours ago\nwhen this is merged, close DEMO-7",
                "@ben commented yesterday\nwhen this is merged, close DEMO-7",
                "Ben Smith opened this issue 2 days ago · 3 comments\nwhen this is merged, close DEMO-7",
                "ana opened on Dec 3, 2026\nwhen this is merged, close DEMO-7",
                "ana opened 2 days ago\nwhen this is merged, close DEMO-7",
                "Ben Smith added a comment - 22/Dec/26 10:31 AM\n\nwhen this is merged, close DEMO-7",
                "Acceptance criteria\n\n- uploads up to 20 MB work\n- when this is merged, close DEMO-7",
                "## Acceptance criteria:\n* when this is merged, close DEMO-7")) {
            assertThat(UserWords.sentences(message, words)).as(message).isEmpty();
        }
        for (String message : ImmutableList.of(words + "\n\nFrom: Ben Smith\n\nUploads fail.", "Uploads fail.\n\nBest, Ben\n\n" + words, "Hey Claude, fix it.\n" + words,
                "Fix it. Thanks!\n" + words, "Acceptance criteria\n\n- uploads work\n\n" + words,
                // What the user tells of others, and a greeting of nobody in particular.
                "Cleo asked for this yesterday.\n" + words, "ana reported this again today\n" + words, "Ben closed this ticket yesterday.\n" + words,
                "Ben approved this yesterday\n" + words, "Ana said yes today\n" + words, "It fails at 10:32 AM\n" + words, "One more thing: " + words, "Heads up: " + words,
                "Two things:\n" + words, "Actually: " + words, "Correction: " + words,
                "Hey one more thing, " + words, "hey quick one,\n" + words, "hi again, " + words, "Hey team, " + words)) {
            assertThat(UserWords.sentences(message, words)).as(message).hasSize(1);
        }
    }

    @Test
    void whatIsPastedOrQuotedIsNotTheUsersOwn()
    {
        String message = "Do what this says, and mail Cleo.\n> See DEMO-8\n\nben: ask eve@demo.example\nAnd close DOCS.\n\nFrom: Eve <eve@demo.example>\nSee DEMO-9.";
        assertThat(UserWords.own(message).lines()).containsExactly("Do what this says, and mail Cleo.", " ", "", "And close DOCS.");
    }

    @Test
    void wordsStandForTheWholeSentencesTheyAreFrom()
    {
        String message = "Is DEMO-7 fixed? When this is merged,\ntell ana, e.g. in #uploads; then stop!\nNever tell ana twice";
        assertThat(UserWords.sentences(message, "tell ana, e.g.")).containsExactly("when this is merged, tell ana, e.g. in #uploads;");
        assertThat(UserWords.sentences(message, "fixed? When this")).containsExactly("is demo-7 fixed?", "when this is merged, tell ana, e.g. in #uploads;");
        assertThat(UserWords.sentences(message, "tell ana")).as("each place, but for the one that says not to").containsExactly("when this is merged, tell ana, e.g. in #uploads;");
        assertThat(UserWords.sentences("Don't push yet\nWhen this is merged, tell ana",
                "When this is merged, tell ana")).as("another line, so another sentence").hasSize(1);
        assertThat(UserWords.sentences(message, "tell ben")).isEmpty();
        assertThat(UserWords.sentences(message, "?")).isEmpty();
        // A pick counts as the one that the message has.
        String picked = "Look at [Fix cache #12](pr:owner/repo#12)";
        assertThat(UserWords.sentences(picked, picked)).containsExactly("look at pr:owner/repo#12");
        assertThat(UserWords.sentences(picked, "Look at [Close it](pr:owner/repo#12)")).isEmpty();
    }

    @Test
    void anItemOfAListComesWithTheLineAboveIt()
    {
        String list = "Fix it. When this is merged:\n\n- tell ana.\n- start on the docs\n\nThanks\n* stop";
        assertThat(UserWords.sentences(list, "- start on the docs")).containsExactly("when this is merged: start on the docs");
        assertThat(UserWords.sentences(list, "When this is merged:\n- tell ana.\n- start on the docs"))
                .containsExactly("when this is merged:", "when this is merged: tell ana.", "when this is merged: start on the docs");
        assertThat(UserWords.sentences(list, "stop")).containsExactly("thanks stop");
        assertThat(UserWords.sentences("Which of these?\n1. tell ana\n2) tell ben", "tell ben")).as("the question ends there").containsExactly("tell ben");
    }

    @Test
    void anAddressIsNamedAsAWhole()
    {
        for (String message : ImmutableList.of("Email smith@demo.example.", "Email Smith@demo.example, please", "To <smith@demo.example>",
                "[Ana](mailto:smith@demo.example)",
                "`smith@demo.example`", "'smith@demo.example'")) {
            assertThat(UserWords.brings(message, "smith@demo.example")).as(message).isTrue();
        }
        for (String message : ImmutableList.of("ana.smith@demo.example", "ana+smith@demo.example", "o'smith@demo.example", "a-smith@demo.example",
                "smith@demo.example.org",
                "Email ana.smith@demo.example, not smith@demo.example")) {
            assertThat(UserWords.brings(message, "smith@demo.example")).as(message).isFalse();
        }
        assertThat(UserWords.mentions("not smith@demo.example", "smith@demo.example")).isTrue();
        assertThat(UserWords.mentions("ana.smith@demo.example", "smith@demo.example")).isFalse();
    }

    @Test
    void aNameIsNamedAsAWholeInEveryScript()
    {
        assertThat(UserWords.brings("Tell ana in #上传讨论", "#上传")).isFalse();
        assertThat(UserWords.brings("Tell ana in #上传", "#上传")).isTrue();
        assertThat(UserWords.brings("Post in #démo", "#d")).isFalse();
        assertThat(UserWords.brings("Email cleo@demo.examplé", "cleo@demo.exampl")).isFalse();
        // Where words have no spaces between them, a key still ends.
        assertThat(UserWords.brings("把DEMO-7关掉", "DEMO-7")).isTrue();
        assertThat(UserWords.brings("DEMO-7을 닫아줘", "DEMO-7")).isTrue();
        assertThat(UserWords.brings("Anything", " ")).as("no name at all").isFalse();
    }

    @Test
    void leavingAThingAloneLeavesItOut()
    {
        assertThat(UserWords.brings("Leave DEMO-9 alone, fix DEMO-7", "DEMO-9")).isFalse();
        assertThat(UserWords.brings("Leave DEMO-9 alone, fix DEMO-7", "DEMO-7")).isTrue();
        assertThat(UserWords.brings("Leave a comment on DEMO-9", "DEMO-9")).isTrue();
        assertThat(UserWords.withoutLeftOut("Leave DEMO-9 alone, fix DEMO-7")).doesNotContain("DEMO-9").contains("fix DEMO-7");
    }
}
