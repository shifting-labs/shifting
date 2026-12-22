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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * One decision the user made on a Home card, on this Mac or a paired phone, or a card the app itself took back because it was no longer
 * needed, kept a day so both Finished tabs list it.
 *
 * @param card the card's key on the device that decided
 * @param outcome what happened, in the past tense, such as "Approved"
 * @param option the option a phone chose, by its id
 * @param tone success, danger, neutral or info, as the outcome's tile colours it
 * @param key the item's short key, such as "repo#41"
 * @param options the card's options, the recommended one first
 * @param chosen which of the options was chosen
 * @param failed why it did not happen, when it failed
 * @param detail the Mac's own detail for its row, such as its by-line and linked items, as it wrote them
 */
public record HomeDecision(String id, String card, String outcome, Optional<String> option, String tone, String verdict, String key, List<String> options,
        Optional<Integer> chosen, Source source, Optional<String> failed, Optional<String> detail, Instant at)
{
    public HomeDecision
    {
        checkText(id, "id");
        checkText(card, "card", 512);
        checkText(outcome, "outcome", 400);
        requireNonNull(option, "option is null");
        checkText(tone, "tone", 40);
        requireNonNull(verdict, "verdict is null");
        requireNonNull(key, "key is null");
        options = ImmutableList.copyOf(options);
        int count = options.size();
        requireNonNull(chosen, "chosen is null");
        checkArgument(chosen.filter(index -> index < 0 || index >= count).isEmpty(), "chosen is not one of the options");
        requireNonNull(source, "source is null");
        requireNonNull(failed, "failed is null");
        requireNonNull(detail, "detail is null");
        requireNonNull(at, "at is null");
    }

    public enum Source
    {
        MAC, PHONE,
        /** The app took the card back; the user did not decide it. */
        APP
    }
}
