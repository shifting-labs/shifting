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
import com.google.common.collect.ImmutableSet;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.stream.Collectors.joining;

/**
 * Whether words an agent quotes are the user's own to act on: part of the user's message, ignoring case and runs of whitespace, at
 * least two characters long, and not something the message says not to do.
 */
public final class UserWords
{
    /**
     * An item picked from a composer's list, as a message keeps it: its label, then its ref. The label is the item's title, which other
     * people may have written, so no check here counts it as the user's words.
     */
    public static final Pattern PICK = Pattern.compile("\\[([^\\]\\n]+)\\]\\(((?:pr|issue|jira|work):[^)\\s]+)\\)");
    // Words after one of these, in the same clause, are what the user said not to do: "push to main" in "don't push to main".
    // "Don't forget to push" asks for the push.
    private static final String NOT = "(?:not|never|don't|dont)(?! forget\\b)";
    private static final Pattern NEGATION = Pattern.compile("\\b(?:" + NOT + "|doesn't|didn't|can't|cannot|won't|wouldn't|shouldn't|mustn't|isn't|aren't|wasn't"
            + "|stop|avoid|without|neither|nor|except|instead of|rather than)\\b");
    // What leaves a private thing out. Saying what does not work, as in "we can't reproduce DEMO-7", names it like any other sentence.
    private static final Pattern LEAVES_OUT = Pattern.compile("\\b(?:" + NOT + "|stop|avoid|without|neither|nor|except|skip|ignore|instead of|rather than"
            + "|leave(?= \\S+ (?:alone|out)\\b))\\b");
    // ponytail: a comma or a contrast ends the clause, so "don't push, open a PR" allows the PR, but a list after a comma ("don't push, merge
    // or tag") escapes; asking the user to confirm the words would close that.
    private static final Pattern CLAUSE_END = Pattern.compile("[,.!?;:]|\\b(?:but|then|otherwise)\\b");
    private static final Pattern LEFT_OUT = Pattern.compile("(?im)" + LEAVES_OUT + ".*?(?=" + CLAUSE_END + "|$)");

    private static final String LIST_MARK = "(?:[-*•+]|\\d{1,3}[.)])[ \\t]+";
    // What the user puts in quotation marks, in code or behind ">" may be somebody else's. A mark that is never closed goes on to the end, and what is
    // behind ">" to the next empty line, as it is shown. An apostrophe is a mark only around whole words.
    private static final Pattern QUOTED = Pattern.compile("(?s)(`{3,}|~{3,}).*?(?:\\1|$)|(?m:^)[ \\t]*(?:" + LIST_MARK + ")*>.*?(?=\\R[ \\t]*(?:\\R|$)|$)"
            + "|„[^“”]*(?:[“”]|$)|“[^”]*(?:”|$)|«[^»]*(?:»|$)|[「『][^」』]*(?:[」』]|$)|\"[^\"]*(?:\"|$)|`(?!`)[^`\\n]*`"
            + "|‘[^\\n]*?’(?![\\p{L}\\p{N}])|(?<![\\p{L}\\p{N}])'(?=\\S)[^\\n]*?'(?![\\p{L}\\p{N}])");
    // What parts two words: all that looks like a space, or like nothing. The app's boxes have the same.
    private static final String BLANK = "\\p{Z}\\p{Cc}\\p{Cf}\\u034f\\u115f\\u1160\\u2800\\u3164\\uffa0";
    private static final Pattern GAP = Pattern.compile("[" + BLANK + "]+");
    // The app's boxes put what the user pastes between “ and ”, with none of them inside, so these count before any mark that stands alone in front of them.
    // Where the first mark is gone, or another paste inside took the last one, it goes back to where the one before ended. Some languages begin a quotation
    // with that same mark: in front of a word, behind a space or a bracket, and with another to end it.
    private static final Pattern PASTED = Pattern.compile("„[^“”]*(?:[“”]|$)|“[^”]*(?:”|$)|(?<![^“”])[^“”„]++(?:(?<=[^" + BLANK + "(\\[{])”|”(?![^" + BLANK + "])|”(?![^“”„]*+”))");
    private static final Pattern NOTHING_SAID = Pattern.compile("[\\p{P}" + BLANK + "]*");
    private static final String SOMEBODY_ELSES = "Those words stand in quotation marks in your message, so they may be somebody else's";
    /** The boxes leave fewer words than these as they are. */
    private static final int SENTENCE = 4;
    // Scripts that set no spaces between words, with about two letters to a word.
    private static final String UNSPACED = "\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}\\p{IsThai}\\p{IsLao}\\p{IsKhmer}\\p{IsMyanmar}";
    private static final Pattern UNSPACED_LETTER = Pattern.compile("[" + UNSPACED + "]");
    // A line that ends so goes on in the next one, unless a list begins there.
    private static final Pattern WRAPPED = Pattern.compile("(?<=[,:])[ \\t]*\\R[ \\t]*+(?!" + LIST_MARK + ")");
    private static final Pattern ITEM = Pattern.compile("[ \\t]*" + LIST_MARK);
    private static final String TIME = "\\d{1,2}:\\d{2}(?::\\d{2})?(?:[ \\u202f]?[AaPp]\\.?[Mm]\\.?)?";
    private static final String CAPITALS = "\\p{Lu}[\\p{L}\\p{M}.'’-]*(?: \\p{Lu}[\\p{L}\\p{M}.'’-]*){0,2}";
    /** One word can be anybody's name in a chat. More are one only in capitals: "One more thing" is none. */
    private static final String NAME = "(?:(?-i:" + CAPITALS + ")|\\p{L}[\\p{L}\\p{M}.'’_-]*)";
    private static final String DATE = "(?:(?:\\d[\\d./-]*|yesterday|today|(?:mon|tue|wed|thu|fri|sat|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)\\p{L}*)[ ,]+(?:at )?)*";
    /** In front of a name in a chat: "[25.12.26, 14:05:11]", "10:32" or "Yesterday 2:31 PM". A time with seconds and without brackets begins a line of a log. */
    private static final String STAMP = "(?:[\\[(]" + DATE + TIME + "[\\])]|" + DATE + "\\d{1,2}:\\d{2}(?!:)(?:[ \\u202f]?[AaPp]\\.?[Mm]\\.?)?)[ \\t]*[-–]?[ \\t]*";
    // In a pasted chat, what stands behind a name is that person's. The moment or a label of the user's own, such as "Then:", is no name.
    private static final Pattern SPEAKER = Pattern.compile("(?iu)[ \\t]*(?:" + STAMP + ")?@?(?!(?:when|whenever|once|after|as soon as|if|on|at|upon|then|also|and|but|please"
            + "|next|finally|first|last|later|afterwards|to ?do|note|reminder|remember|fyi|btw|ps|plan|steps?|tasks?|goal|merge|pr|pull request|follow-ups?|ticket|issue|slack|jira"
            + "|docs?|yes|no|ok|okay|important|sorry|actually|update|edit|correction|question|wait)\\b)" + NAME + ":(?=[ \\t]|$)");
    // Chat programs copy a message under a line with its writer and time. It ends at the next empty line.
    private static final Pattern STAMPED = Pattern.compile("(?iu)[ \\t]*(?:" + STAMP + NAME + "|" + NAME + "[ \\t,·•|—–-]*" + DATE + TIME + "\\]?:?)[ \\t]*");
    // What begins an email, a quoted one, or a comment copied from a page. Where that ends nobody can tell, so all behind it may be somebody else's.
    private static final Pattern LETTER = Pattern.compile("(?iu)[ \\t*]*(?:(?:from|von|sent|gesendet|subject|betreff|date|datum)\\*{0,2}:\\*{0,2}[ \\t]*\\S.*"
            + "|(?:on|am) .{0,120}?\\d.{0,200}?\\b(?:wrote|schrieb)\\b.{0,120}?:.*|-{2,} ?(?:original|forwarded) message ?-{2,}.*|begin forwarded message:.*"
            // The head of a comment is no sentence, so it has no full stop.
            + "|(?!(?:i|we|you|it|this|that|he|she|they|somebody|someone|nobody|the|an?|my|our)\\b)@?" + NAME + "\\*{0,2} (?:(?:commented|replied|wrote|posted|reviewed"
            + "|approved these changes|requested changes|(?:left|added) a comment)\\b|(?:opened|closed|reopened|created|updated|edited) "
            + "(?:(?:this|an?) (?:issue|ticket|(?:pull|merge) request)\\b|on\\b|(?=\\d)))"
            + ".{0,200}?\\b(?:ago|yesterday|today|just now|last (?:week|month|year)|\\d{4}|" + TIME + ")[^\\w.!?]*(?:\\d+ comments?\\s*)?"
            // A name has capital letters here. "Hey one more thing," greets nobody.
            + "|(?:hi|hello|hey|dear|hallo|liebe|lieber|moin) (?!(?:claude|codex|gemini|agent|assistant|shifting|there)\\b)(?-i:" + CAPITALS + "),.*)");
    // Whoever signs has written a letter, and all above it is theirs.
    private static final Pattern SIGNED = Pattern.compile("(?u)\\s*(?i:(?:kind |best |warm )?regards|best|cheers|thanks|many thanks|thanks a lot|thank you|thx|sincerely|yours"
            + "|(?:viele |beste |liebe )?(?:grüße|gruß)|lg|mfg)[,!.]?\\s+(?!(?i:claude|codex|gemini|agent|assistant|shifting)\\b)"
            + "\\p{Lu}[\\p{L}\\p{M}'’-]+(?: \\p{Lu}[\\p{L}\\p{M}.'’-]*){0,2}\\s*");
    // A list under such a heading comes from a ticket.
    private static final Pattern CRITERIA = Pattern.compile("(?i)\\W*(?:acceptance criteria|definition of done|steps to reproduce|expected (?:result|behaviou?r))\\W*");
    // Not the full stops of "e.g." and "i.e.".
    private static final Pattern NEXT_SENTENCE = Pattern.compile("(?<=[.!?;])(?<!\\b\\w\\.\\w\\.)\\s+");

    // An address, a file or a ref asks for nothing, even in a repository called push. A branch or another name is still looked for in one.
    private static final Pattern PLACE = Pattern.compile("\\S*(?:://|:\\S*/|#\\d|/\\S*\\.\\w)\\S*");
    private static final Pattern PLAIN = Pattern.compile("[a-z ]+");
    private static final Pattern NOTHING = Pattern.compile("(?!)");
    // Where words have no spaces between them, a name in our letters ends all the same: "把DEMO-7关掉" names DEMO-7, and so does "DEMO-7을".
    private static final String SPACED_LETTER = "[\\p{L}&&[^" + UNSPACED + "]]";

    // What else than the pull request is merged: a conflict and a commit are only called so, and a base branch goes into it.
    private static final Pattern OTHER_MERGE = Pattern.compile("\\bmerge (?=conflicts?\\b|commits?\\b|(?:the |in )*(?:latest|newest|base|main|master|develop|origin|upstream)\\b)");

    // The user merges it themself, or wants it merged once somebody approved it, so not before.
    private static final Pattern MERGED_LATER = Pattern.compile("\\b(?:i'll|i will|let me) (?:\\w+ )?merge\\b"
            + "|\\b(?:once|when|whenever|after|until|till|if|wait(?:s|ing)? for|as soon as)\\b[^.;!?]*\\b(?:approv|lgtm\\b)");

    /** Where a sentence asks for what comes next: at its start or that of a clause, and behind words such as "then", "please" or "can you". */
    private static final String ASKING = "(?:^|[,;:.!(–—] ?| - |\\b(?:and|then|please|pls|plz|just|also|now|so|but|or|yes|yep|yeah|ok|okay|sure|great|perfect|cool|thanks|go ahead|"
            + "(?:can|could|will) you|you (?:can|may|should|to)|let's|lets|free to) )(?:(?:please|just|also|then|now|kindly|quickly|directly|go ahead and) ){0,4}";
    private static final Pattern ASKING_YOU = Pattern.compile("\\b(?:can|could|will) you\\b");
    /** A whole message that only agrees to what was offered before it. */
    private static final Pattern AGREED = Pattern.compile("(?:(?:yes|yep|yeah|sure|ok|okay|please|do it|do that|go ahead|go for it|sounds good)[ ,.!]*){1,8}");

    private UserWords() {}

    /** For {@link #asksFor}: a sentence that asks for the deed, which is a regular expression over lower case, such as {@code close (?:it|this)}. */
    public static Pattern asking(String deed)
    {
        return Pattern.compile(ASKING + "(?:" + deed + ")");
    }

    /**
     * Whether a sentence of the message asks for the deed. One that only speaks of it does not, as "the last push broke the build" or "should I close
     * it?", nor does anything the user quotes or pasted: a page that an agent has read could otherwise lead it to take such words for a request.
     */
    public static boolean asksFor(String message, Pattern deed)
    {
        return split(own(message)).stream().filter(sentence -> !sentence.endsWith("?") || ASKING_YOU.matcher(sentence).find())
                .anyMatch(sentence -> deed.matcher(sentence).find());
    }

    /** Whether all that the message says is yes. */
    public static boolean agrees(String message)
    {
        return AGREED.matcher(normal(own(message))).matches();
    }

    /**
     * Why the words are not the user's to act on, or empty when they are. What they pasted may be among them, whole and in its marks, but a piece of it would pass
     * for their own.
     */
    public static Optional<String> unsaid(String message, String words)
    {
        return unwritten(message, words).or(() -> isPiece(normal(message), normal(words)) ? Optional.of(SOMEBODY_ELSES) : Optional.empty());
    }

    /** The same for words that have to ask for something themselves, which a paste alone never does. */
    public static Optional<String> unasked(String message, String words)
    {
        return unsaid(message, words).or(() -> !pastes(withoutTitles(words), SENTENCE).isEmpty() && NOTHING_SAID.matcher(typed(words)).matches() ? Optional.of(SOMEBODY_ELSES)
                : Optional.empty());
    }

    /** Why a text is not the user's to have sent as it is, or empty when it is. They may have pasted it, since another part of their message asks for that. */
    public static Optional<String> unwritten(String message, String text)
    {
        if (!inMessage(message, text)) {
            return Optional.of("Those words aren't in your message");
        }
        return saysNot(message, text) ? Optional.of("Your message says not to do that") : Optional.empty();
    }

    /** Whether each place where the message has the words begins or ends inside of something that the user pasted. Both are normalized. */
    private static boolean isPiece(String message, String words)
    {
        List<MatchResult> pastes = pastes(message, SENTENCE);
        IntPredicate inside = at -> pastes.stream().anyMatch(paste -> paste.start() < at && at < paste.end());
        return IntStream.iterate(message.indexOf(words), at -> at >= 0, at -> message.indexOf(words, at + 1)).allMatch(at -> inside.test(at) || inside.test(at + words.length()));
    }

    /**
     * Whether the words are part of the message, ignoring case and runs of whitespace, and at least two characters long. A pick in them must
     * be one the message has: it is compared by its ref alone, so anything could stand in its brackets.
     */
    public static boolean inMessage(String message, String words)
    {
        String said = normal(words);
        return said.length() >= 2 && normal(message).contains(said) && hasPicksOf(message, words);
    }

    private static boolean hasPicksOf(String message, String words)
    {
        return PICK.matcher(words).results().allMatch(pick -> message.contains(pick.group()));
    }

    /** Whether the message says not to do what the words say, wherever they appear in it. */
    public static boolean saysNot(String message, String words)
    {
        return negated(normal(message), normal(words));
    }

    /**
     * Whether the words name the action as a whole word and do not themselves say not to do it: "push" in "push it", but not in "pushed",
     * "push-back" or "don't push", nor in something that the user pasted. Words that only need to appear in a message could otherwise be any two letters of it.
     */
    public static boolean names(String words, String action)
    {
        String named = normal(action);
        String own = typed(words);
        String said = PLAIN.matcher(named).matches() ? PLACE.matcher(own).replaceAll(" ") : own;
        return Pattern.compile("(?<![\\w-])" + Pattern.quote(named) + "(?![\\w-])").matcher(said).find() && !negated(said, named);
    }

    /**
     * Whether the words ask to merge a pull request without waiting for an approval. Empty where they say nothing of merging it, as when they ask
     * to solve a merge conflict or to merge its base branch into it.
     */
    public static Optional<Boolean> asksToMerge(String words)
    {
        String said = OTHER_MERGE.matcher(typed(words)).replaceAll(" ");
        return mentions(said, "merge") ? Optional.of(names(said, "merge") && !MERGED_LATER.matcher(said).find()) : Optional.empty();
    }

    /** Whether the words name a private thing as a whole word, so that a task may have it, and don't say to leave it out. */
    public static boolean brings(String words, String name)
    {
        Pattern named = named(name);
        String said = normal(words);
        return named.matcher(said).find() && !negated(said, named, LEAVES_OUT);
    }

    /** Whether the words name the thing at all, also to say that it is left out. */
    public static boolean mentions(String words, String name)
    {
        return named(name).matcher(normal(words)).find();
    }

    private static Pattern named(String name)
    {
        String named = normal(name);
        if (named.isEmpty()) {
            return NOTHING;
        }
        // All that stands right before an address is part of it: "ana.smith@demo.example" is not smith@demo.example.
        String before = named.indexOf('@') > 0 ? "(?<![^\\s,;:<>()\\[\\]{}|*`\"“”„«»'])(?<!\\w')" : "(?<!" + goesOn(named.charAt(0)) + ")";
        // A file is no repository: "owner/service.js".
        return Pattern.compile(before + Pattern.quote(named) + "(?!" + goesOn(named.charAt(named.length() - 1)) + "|\\.\\w)");
    }

    /** What goes on with a name past this end of it, so that it is another one: "#demo" is not "#démo", and "#上传" is not "#上传讨论". */
    private static String goesOn(char end)
    {
        return end < 128 ? "[\\w-]|" + SPACED_LETTER : "[\\p{L}\\p{N}_-]";
    }

    /**
     * The sentences of the message that hold the words, each as a whole and as the checks compare text. Only what the user says there themselves
     * counts, not what they quote, and no words out of a sentence that says not to do it. An item of a list comes with the line above the list, such as
     * "when this is merged:".
     */
    public static List<String> sentences(String message, String words)
    {
        List<Sentence> sentences = read(message, false);
        return holding(sentences, message, words).stream().map(sentences::get).filter(sentence -> !saysNot(sentence.text(), words)).map(Sentence::whole).distinct()
                .collect(toImmutableList());
    }

    /** The sentences of some words, as the checks compare text. */
    public static List<String> split(String words)
    {
        return read(words, true).stream().map(Sentence::text).collect(toImmutableList());
    }

    /** Which of the message's sentences hold the words. */
    private static Set<Integer> holding(List<Sentence> sentences, String message, String words)
    {
        String said = joined(read(words, true));
        if (said.length() < 2 || !hasPicksOf(message, words)) {
            return ImmutableSet.of();
        }
        String all = joined(sentences);
        ImmutableSet.Builder<Integer> found = ImmutableSet.builder();
        for (int at = all.indexOf(said); at >= 0; at = all.indexOf(said, at + 1)) {
            int start = 0;
            for (int index = 0; index < sentences.size(); index++) {
                int end = start + sentences.get(index).text().length();
                if (start < at + said.length() && at < end) {
                    found.add(index);
                }
                start = end + 1;
            }
        }
        return found.build();
    }

    /**
     * A sentence of a text.
     *
     * @param whole with the line above the list that it is in
     */
    private record Sentence(String text, String whole) {}

    /** How far what somebody else wrote goes on from a line that begins it. */
    private enum Pasted
    {
        NOTHING,
        /** To the next empty line. */
        BLOCK,
        /** Over the items of a list. */
        LIST,
        /** To the end of the message. */
        REST;

        private Pasted after(String line, boolean item)
        {
            if (this == REST || LETTER.matcher(line).matches()) {
                return REST;
            }
            if (this == BLOCK && !line.isBlank() || STAMPED.matcher(line).matches()) {
                return BLOCK;
            }
            return CRITERIA.matcher(line).matches() || this == LIST && (item || line.isBlank()) ? LIST : NOTHING;
        }
    }

    /**
     * The sentences of a text, line by line.
     *
     * @param all also what the user may have pasted from somebody else
     */
    private static List<Sentence> read(String text, boolean all)
    {
        ImmutableList.Builder<Sentence> sentences = ImmutableList.builder();
        String above = "";
        for (String line : all ? lines(text) : own(lines(text))) {
            Matcher mark = ITEM.matcher(line);
            boolean item = mark.lookingAt();
            String last = "";
            for (String sentence : NEXT_SENTENCE.split(item ? line.substring(mark.end()) : line)) {
                String said = normal(sentence);
                if (!said.isEmpty()) {
                    sentences.add(new Sentence(said, item ? (above + " " + said).strip() : said));
                    last = said;
                }
            }
            if (!item && !last.isEmpty()) {
                above = last.matches(".*[.!?;]") ? "" : last;
            }
        }
        return sentences.build();
    }

    private static List<String> lines(String text)
    {
        return WRAPPED.matcher(withoutQuotes(text)).replaceAll(" ").lines().toList();
    }

    /** The text without what it quotes and what the user may have pasted from somebody else. */
    public static String own(String text)
    {
        return String.join("\n", own(lines(text)));
    }

    private static List<String> own(List<String> lines)
    {
        ImmutableList.Builder<String> own = ImmutableList.builder();
        int signed = signed(lines);
        Pasted pasted = Pasted.NOTHING;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            Matcher mark = ITEM.matcher(line);
            boolean item = mark.lookingAt();
            pasted = pasted.after(line, item);
            if (index >= signed && pasted == Pasted.NOTHING && !SPEAKER.matcher(item ? line.substring(mark.end()) : line).lookingAt()) {
                own.add(line);
            }
        }
        return own.build();
    }

    /** How many lines end with the name of somebody who signs, which may stand on a line of its own; none when nobody does. */
    private static int signed(List<String> lines)
    {
        return IntStream.rangeClosed(1, lines.size()).map(back -> lines.size() - back)
                .filter(index -> SIGNED.matcher(lines.get(index)).matches() || index > 0 && SIGNED.matcher(lines.get(index - 1) + "\n" + lines.get(index)).matches())
                .map(index -> index + 1).findFirst().orElse(0);
    }

    private static String joined(List<Sentence> sentences)
    {
        return sentences.stream().map(Sentence::text).collect(joining(" "));
    }

    /** The text without what it quotes or the user pasted, which may be anybody's words. One word in quotation marks is only a name, so it stays. */
    public static String withoutQuotes(String text)
    {
        return QUOTED.matcher(withoutPastes(withoutTitles(text), 2)).replaceAll(quoted -> isName(quoted.group(), 2) ? Matcher.quoteReplacement(quoted.group()) : " ");
    }

    /** The words as the checks compare text, without what the user pasted there. A mark in the title of a picked item begins or ends no paste. */
    public static String typed(String words)
    {
        return normal(withoutPastes(withoutTitles(words), SENTENCE));
    }

    private static String withoutPastes(String text, int words)
    {
        StringBuilder own = new StringBuilder();
        int end = 0;
        for (MatchResult paste : pastes(text, words)) {
            own.append(text, end, paste.start()).append(' ');
            end = paste.end();
        }
        return own.append(text, end, text.length()).toString();
    }

    /**
     * What the app's boxes marked as pasted. Fewer words than these in such marks are a name that the user typed, such as a status. Right behind a paste they
     * are not: there another one goes on, which that one was put into.
     */
    private static List<MatchResult> pastes(String text, int words)
    {
        ImmutableList.Builder<MatchResult> pastes = ImmutableList.builder();
        Matcher marked = PASTED.matcher(text);
        int end = -1;
        while (marked.find()) {
            boolean goesOn = marked.start() == end && !marked.group().startsWith("“") && !marked.group().startsWith("„");
            if (goesOn || !isName(marked.group(), words)) {
                pastes.add(marked.toMatchResult());
                end = marked.end();
            }
        }
        return pastes.build();
    }

    /** Whether marked words are fewer than these, so that they are only a name. The boxes count two letters as a word where no spaces part them. */
    private static boolean isName(String marked, int words)
    {
        String text = marked.strip();
        int parted = GAP.split(text).length;
        return parted < words && parted + UNSPACED_LETTER.matcher(text).results().count() / 2.0 < SENTENCE && !text.startsWith(">");
    }

    /** The text with each picked item as its ref alone, since its title is other people's. */
    public static String withoutTitles(String text)
    {
        return PICK.matcher(text).replaceAll("$2");
    }

    /** The text without what it says to leave out: from such a word to the end of its clause, or of its line. */
    public static String withoutLeftOut(String text)
    {
        return LEFT_OUT.matcher(text.replace('’', '\'')).replaceAll(" ");
    }

    /** Lower case, plain apostrophes, single spaces and no title of a picked item, as the checks compare text. */
    public static String normal(String text)
    {
        return withoutTitles(text).toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("\\s+", " ").strip();
    }

    /**
     * Whether the message says not to do what the words say: each place they appear follows a negation earlier in its clause. Both are
     * normalized. Words that carry their own negation, such as "don't push", are not negated by it.
     */
    static boolean negated(String message, String words)
    {
        return negated(message, Pattern.compile(Pattern.quote(words)), NEGATION);
    }

    private static boolean negated(String message, Pattern words, Pattern negation)
    {
        Matcher place = words.matcher(message);
        boolean found = false;
        for (int from = 0; place.find(from); from = place.start() + 1) {
            found = true;
            String before = message.substring(0, place.start());
            Matcher end = CLAUSE_END.matcher(before);
            int clause = 0;
            while (end.find()) {
                clause = end.end();
            }
            // "Leave DEMO-9 alone" says so only behind the place.
            if (!negation.matcher(message).region(clause, place.start()).useTransparentBounds(true).find()) {
                return false;
            }
        }
        return found;
    }
}
