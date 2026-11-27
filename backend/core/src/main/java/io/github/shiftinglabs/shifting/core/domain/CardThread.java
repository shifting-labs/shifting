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

import java.time.Instant;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The Assistant conversation one Home card's asks go to, shared by this Mac and its phones.
 *
 * @param card the card's key as the Mac's Home names it: its notice's id, or "pick:" and the pick's ref
 */
public record CardThread(String card, String conversationId, Instant at)
{
    public CardThread
    {
        checkText(card, "card", 512);
        checkText(conversationId, "conversationId");
        requireNonNull(at, "at is null");
    }
}
