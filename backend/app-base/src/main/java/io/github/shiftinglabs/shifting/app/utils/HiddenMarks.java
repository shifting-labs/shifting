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
package io.github.shiftinglabs.shifting.app.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an agent asks for, as an iPhone shows it: with all that could hide a part of it said in words, so nobody allows what they can't see. The
 * window does the same with {@code hiddenMarks.ts} and {@code shownRows} in {@code ApprovalCard.tsx}; keep them the same.
 */
public final class HiddenMarks
{
    // The characters that Unicode calls ignorable, for which Java has no class, and the line and paragraph separators. The last ones stand here
    // themselves, not by number: Java looks back over a character of two units only in a pattern that has one.
    private static final String HIDDEN = "[\\x{AD}\\x{34F}\\x{61C}\\x{115F}\\x{1160}\\x{17B4}\\x{17B5}\\x{180B}-\\x{180F}\\x{200B}-\\x{200F}\\x{2028}-\\x{202E}"
            + "\\x{2060}-\\x{206F}\\x{3164}\\x{FE00}-\\x{FE0F}\\x{FEFF}\\x{FFA0}\\x{FFF0}-\\x{FFF8}\\x{1BCA0}-\\x{1BCA3}\\x{1D173}-\\x{1D17A}\uDB40\uDC00-\uDB43\uDFFF]";
    // A letter of a script that joins its letters, and the marks it shares with other scripts, which Java counts to none.
    private static final String JOINING = "[\\p{IsArabic}\\p{IsSyriac}\\p{IsMongolian}\\p{IsDevanagari}\\p{IsBengali}\\p{IsGurmukhi}\\p{IsGujarati}\\p{IsOriya}\\p{IsTamil}"
            + "\\p{IsTelugu}\\p{IsKannada}\\p{IsMalayalam}\\p{IsSinhala}\\p{IsKhmer}\\p{IsMyanmar}\\x{2BC}\\x{303}\\x{304}\\x{307}\\x{308}\\x{30A}\\x{323}-\\x{325}\\x{32D}\\x{32E}"
            + "\\x{330}\\x{331}\\x{60C}\\x{61B}\\x{61F}\\x{640}\\x{64B}-\\x{655}\\x{670}\\x{951}\\x{952}\\x{964}\\x{965}\\x{1802}\\x{1803}\\x{1805}\\x{1CD0}-\\x{1CF9}\\x{1DF8}"
            + "\\x{1DFA}\\x{202F}\\x{204F}\\x{20F0}\\x{2E41}\\x{3001}\\x{3002}\\x{3008}-\\x{300B}\\x{A830}-\\x{A839}\\x{A92E}\\x{FD3E}\\x{FD3F}\\x{102E0}-\\x{102FB}"
            + "\\x{11301}\\x{11303}\\x{1133B}\\x{1133C}]";
    // The same characters where honest text needs them: the flags of England, Scotland and Wales, inside an emoji, once after a Chinese character,
    // and after a letter that joins. Anywhere else they only hide.
    private static final Pattern MARKS = Pattern.compile(String.join("|",
            "\\x{1F3F4}\\x{E0067}\\x{E0062}(?:\\x{E0065}\\x{E006E}\\x{E0067}|\\x{E0073}\\x{E0063}\\x{E0074}|\\x{E0077}\\x{E006C}\\x{E0073})\\x{E007F}",
            "(?<=[\\p{IsExtended_Pictographic}\\p{IsEmoji_Modifier}\\x{FE0F}])\\x{200D}(?=\\p{IsExtended_Pictographic})",
            "(?<=\\p{IsExtended_Pictographic})[\\x{FE0E}\\x{FE0F}]",
            "(?<=[0-9#*])\\x{FE0F}(?=\\x{20E3})",
            "(?<=\\p{IsHan})[\\x{FE00}-\\x{FE0F}\\x{E0100}-\\x{E01EF}]",
            "(?<=" + JOINING + ")[\\x{200C}\\x{200D}\\x{180B}-\\x{180F}]",
            "(" + HIDDEN + ")"));
    private static final Pattern BREAK = Pattern.compile("\\R");
    // What shows nothing: blanks of any width, control characters, and the empty one of the Braille patterns.
    private static final Pattern EMPTY = Pattern.compile("[\\p{Zs}\\p{Cc}\\x{2800}]*+");
    private static final int EMPTY_LINES = 3;
    // Code indents and lines up by less.
    private static final Pattern GAP = Pattern.compile("[\\p{Zs}\\p{Cc}\\x{2800}]{40,}+");

    private HiddenMarks() {}

    /** The text with each hidden character drawn as its number, as in ⟨U+202E⟩, and each run of empty lines and long gap as its length. */
    public static String drawn(String text)
    {
        String marked = MARKS.matcher(text).replaceAll(mark -> mark.group(1) == null ? Matcher.quoteReplacement(mark.group()) : "⟨U+%04X⟩".formatted(mark.group().codePointAt(0)));
        List<String> rows = new ArrayList<>();
        int empty = 0;
        for (String line : BREAK.split(marked, -1)) {
            empty = EMPTY.matcher(line).matches() ? empty + 1 : 0;
            if (empty >= EMPTY_LINES) {
                rows.subList(rows.size() - (empty == EMPTY_LINES ? empty - 1 : 1), rows.size()).clear();
                rows.add("… " + empty + " empty lines …");
                continue;
            }
            rows.add(GAP.matcher(line).replaceAll(gap -> " … " + gap.group().codePointCount(0, gap.group().length()) + " spaces … "));
        }
        return String.join("\n", rows);
    }
}
