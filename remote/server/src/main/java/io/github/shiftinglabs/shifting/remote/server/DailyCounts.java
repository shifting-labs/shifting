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
package io.github.shiftinglabs.shifting.remote.server;

import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Each day's use, logged at midnight UTC so fair limits can be set from real numbers: the accounts, the devices that connected,
 * the messages and pushes that went through, the busiest accounts' counts by account ID, and the most one device sent in a minute.
 * Numbers only, no emails or names.
 */
@Component
public class DailyCounts
{
    static final int BUSIEST = 5;
    private static final Logger log = LoggerFactory.getLogger(DailyCounts.class);

    private final AccountRepository accounts;
    private final Set<UUID> connected = Sets.newConcurrentHashSet();
    private final Map<String, Use> uses = Maps.newConcurrentMap();
    private final LongAccumulator mostMessages = new LongAccumulator(Math::max, 0);
    private final LongAccumulator mostBytes = new LongAccumulator(Math::max, 0);

    public DailyCounts(AccountRepository accounts)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
    }

    private record Use(LongAdder messages, LongAdder pushes)
    {
        Use()
        {
            this(new LongAdder(), new LongAdder());
        }

        long all()
        {
            return messages.sum() + pushes.sum();
        }
    }

    void connected(UUID deviceId)
    {
        connected.add(deviceId);
    }

    void message(String accountId)
    {
        uses.computeIfAbsent(accountId, ignored -> new Use()).messages().increment();
    }

    void push(String accountId)
    {
        uses.computeIfAbsent(accountId, ignored -> new Use()).pushes().increment();
    }

    /** What one device has sent in the current minute so far. */
    void minute(long messages, long bytes)
    {
        mostMessages.accumulate(messages);
        mostBytes.accumulate(bytes);
    }

    /** ponytail: a count that lands while the day turns over may go to either day. */
    @Scheduled(cron = "0 0 0 * * *", zone = "UTC")
    public void log()
    {
        log.info(today());
        connected.clear();
        uses.clear();
        mostMessages.reset();
        mostBytes.reset();
    }

    String today()
    {
        String busiest = uses.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, Use> entry) -> entry.getValue().all()).reversed())
                .limit(BUSIEST)
                .map(entry -> entry.getKey() + " " + entry.getValue().messages().sum() + "/" + entry.getValue().pushes().sum())
                .collect(joining(", "));
        return "Today: %d accounts, %d devices connected, %d messages, %d pushes; busiest, messages/pushes: %s; most from one device in a minute: %d messages, %d KB".formatted(
                accounts.count(),
                connected.size(),
                uses.values().stream().mapToLong(use -> use.messages().sum()).sum(),
                uses.values().stream().mapToLong(use -> use.pushes().sum()).sum(),
                busiest.isEmpty() ? "none" : busiest,
                mostMessages.get(),
                mostBytes.get() / 1024);
    }
}
