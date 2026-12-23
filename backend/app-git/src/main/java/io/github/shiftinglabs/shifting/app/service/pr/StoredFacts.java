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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.google.common.collect.ImmutableMap;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * One fact about each pull request, read from its stored detail and kept until that detail is saved again. A scan saves a few details at a
 * time, while such a fact can take every review comment of a pull request to work out.
 */
final class StoredFacts<T>
{
    private final Function<Set<Long>, Map<Long, T>> read;
    private volatile Map<Long, Fact<T>> facts = ImmutableMap.of();

    StoredFacts(Function<Set<Long>, Map<Long, T>> read)
    {
        this.read = requireNonNull(read, "read is null");
    }

    /**
     * The fact of each of these pull requests that has one. {@code savedAt} says when each detail was saved and is read first, so a save
     * that lands in between makes the next call read that one again.
     */
    Map<Long, T> find(Set<Long> prIds, Map<Long, Instant> savedAt)
    {
        Map<Long, Fact<T>> kept = facts;
        Set<Long> stored = prIds.stream().filter(savedAt::containsKey).collect(toImmutableSet());
        Set<Long> saved = stored.stream().filter(id -> !kept.containsKey(id) || !kept.get(id).savedAt().equals(savedAt.get(id))).collect(toImmutableSet());
        if (saved.isEmpty()) {
            return values(stored, kept);
        }
        Map<Long, T> fresh = read.apply(saved);
        Map<Long, Fact<T>> current = ImmutableMap.<Long, Fact<T>>builder()
                .putAll(kept)
                .putAll(saved.stream().collect(toImmutableMap(id -> id, id -> new Fact<>(savedAt.get(id), Optional.ofNullable(fresh.get(id))))))
                .buildKeepingLast();
        facts = current;
        return values(stored, current);
    }

    private static <T> Map<Long, T> values(Set<Long> prIds, Map<Long, Fact<T>> facts)
    {
        return prIds.stream().filter(id -> facts.get(id).value().isPresent()).collect(toImmutableMap(id -> id, id -> facts.get(id).value().orElseThrow()));
    }

    private record Fact<T>(Instant savedAt, Optional<T> value) {}
}
