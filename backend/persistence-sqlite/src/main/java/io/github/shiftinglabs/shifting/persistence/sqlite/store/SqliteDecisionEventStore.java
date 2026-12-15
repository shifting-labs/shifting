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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.SetMultimap;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.store.DecisionEventStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.DecisionEventEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.DecisionEventJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteDecisionEventStore
        implements DecisionEventStore
{
    private final DecisionEventJpaRepository events;

    public SqliteDecisionEventStore(DecisionEventJpaRepository events)
    {
        this.events = requireNonNull(events, "events is null");
    }

    @Override
    @Transactional
    public void save(List<DecisionEvent> observations)
    {
        if (observations.isEmpty()) {
            return;
        }
        Set<String> tasks = observations.stream().flatMap(event -> event.taskId().stream()).collect(toImmutableSet());
        SetMultimap<Task, String> pulls = HashMultimap.create();
        events.pulls(tasks).forEach(link -> pulls.put(new Task(link.getWorkspaceId(), link.getTaskId()), link.getWork()));
        Set<String> linked = new HashSet<>();
        for (DecisionEvent event : observations) {
            if (event.work().startsWith("pr:") && event.taskId().isPresent()) {
                String task = event.taskId().orElseThrow();
                if (pulls.put(new Task(event.workspaceId(), task), event.work())) {
                    linked.add("task:" + task);
                }
            }
        }

        // A task can acquire a PR after its first questions. Bring those events along once, even if the same trigger is being observed again.
        List<DecisionEventEntity> earlier = linked.isEmpty() ? ImmutableList.of() : events.findByWorkIn(linked);
        Set<String> ids = Stream.concat(observations.stream().map(DecisionEvent::id), earlier.stream().map(DecisionEventEntity::getEventId)).collect(toImmutableSet());
        Map<Key, DecisionEventEntity> rows = new HashMap<>();
        events.findByEventIdIn(ids).forEach(row -> rows.put(new Key(row.getWork(), row.getEventId()), row));
        for (DecisionEventEntity row : earlier) {
            String work = work(row.toDomain(), pulls);
            if (!work.equals(row.getWork())) {
                rows.remove(new Key(row.getWork(), row.getEventId()));
                if (rows.putIfAbsent(new Key(work, row.getEventId()), row) == null) {
                    row.moveTo(work);
                }
                else {
                    events.delete(row);
                }
            }
        }
        for (DecisionEvent event : observations) {
            String work = work(event, pulls);
            rows.computeIfAbsent(new Key(work, event.id()), _ -> events.save(new DecisionEventEntity(work, event))).update(event);
        }
    }

    private record Key(String work, String event) {}

    private record Task(Optional<String> workspace, String id) {}

    // A task can replace its pull request. Never join two PRs on the strength of a common task.
    private static String work(DecisionEvent event, SetMultimap<Task, String> pulls)
    {
        if (!event.work().startsWith("task:")) {
            return event.work();
        }
        Set<String> known = pulls.get(new Task(event.workspaceId(), event.work().substring("task:".length())));
        return known.size() == 1 ? known.iterator().next() : event.work();
    }

    @Override
    @Transactional(readOnly = true)
    public List<DecisionEvent> history(String work)
    {
        List<DecisionEventEntity> rows = events.findByWorkOrderByOccurredAtDescIdDesc(work);
        if (rows.isEmpty() && work.startsWith("task:")) {
            var pulls = events.pulls(ImmutableSet.of(work.substring("task:".length())));
            if (pulls.size() == 1) {
                rows = events.findByWorkOrderByOccurredAtDescIdDesc(pulls.getFirst().getWork());
            }
        }
        return rows.stream().map(DecisionEventEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<DecisionEvent> latest()
    {
        return events.latest().stream().map(DecisionEventEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void delete(String work)
    {
        events.deleteWork(work);
    }
}
