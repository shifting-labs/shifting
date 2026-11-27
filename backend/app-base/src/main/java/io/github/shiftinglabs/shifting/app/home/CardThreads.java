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
package io.github.shiftinglabs.shifting.app.home;

import io.github.shiftinglabs.shifting.core.domain.CardThread;
import io.github.shiftinglabs.shifting.core.store.CardThreadStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Which Assistant conversation the asks from Home's cards about one item go to, under that item's ref such as {@code pr:owner/repo#7}, kept a
 * week, so the Mac, its phones and every card about the item show the same thread.
 */
@Service
public class CardThreads
{
    public static final Duration KEPT = Duration.ofDays(7);

    private final CardThreadStore store;
    private final Clock clock;

    public CardThreads(CardThreadStore store, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The item's conversation, while it is kept. */
    public Optional<String> find(String card)
    {
        Instant oldest = clock.instant().minus(KEPT);
        return store.find(card).filter(thread -> thread.at().isAfter(oldest)).map(CardThread::conversationId);
    }

    /** The item's conversation, begun now when it has none; older threads go on the way. */
    public synchronized String open(String card)
    {
        checkText(card, "card", 512);
        Optional<String> known = find(card);
        if (known.isPresent()) {
            return known.orElseThrow();
        }
        Instant now = clock.instant();
        store.deleteBefore(now.minus(KEPT));
        String id = UUID.randomUUID().toString();
        store.save(new CardThread(card, id, now));
        return id;
    }
}
