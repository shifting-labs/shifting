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
package com.bytequay.agent.core;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.Source;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Last reported lifecycle facts for this turn, without child messages or tool history. */
public record TurnSubagents(List<Child> children, boolean truncated)
{
    public static final int MAX_CHILDREN = 32;

    public TurnSubagents
    {
        children = ImmutableList.copyOf(children);
        checkArgument(children.size() <= MAX_CHILDREN, "too many subagents");
        checkArgument(children.stream().map(Child::id).distinct().count() == children.size(), "duplicate subagent identity");
    }

    public static TurnSubagents empty()
    {
        return new TurnSubagents(ImmutableList.of(), false);
    }

    public TurnSubagents observe(AgentEvent.Subagent event, Instant now)
    {
        requireNonNull(event, "event is null");
        requireNonNull(now, "now is null");
        Source source = requireNonNull(event.source(), "source is null");
        if (source.isRoot()) {
            return this;
        }
        if (source.agentId().filter(TurnSubagents::identity).isEmpty()
                || source.parentId().filter(value -> !identity(value) || source.agentId().equals(Optional.of(value))).isPresent()) {
            return omitted();
        }
        String id = source.agentId().orElseThrow();
        Optional<Child> previous = children.stream().filter(child -> child.id().equals(id)).findFirst();
        if (previous.filter(child -> !child.parentId().equals(source.parentId())).isPresent() || previous.isEmpty() && children.size() == MAX_CHILDREN) {
            return omitted();
        }
        String reported = source.name().filter(value -> !value.isBlank()).orElseGet(() -> previous.map(Child::label).orElse("Subagent"));
        String label = label(reported);
        State state = switch (event.activity()) {
            case STARTED -> State.RUNNING;
            case PROGRESS -> previous.map(Child::state).orElse(State.RUNNING);
            case COMPLETED -> State.COMPLETED;
            case FAILED -> State.FAILED;
            case STOPPED -> State.STOPPED;
        };
        boolean shortened = truncated || !label.equals(reported);
        if (previous.filter(child -> child.state() == state && child.label().equals(label)).isPresent()) {
            return shortened == truncated ? this : omitted();
        }
        Instant observed = previous.map(Child::observedAt).filter(value -> value.isAfter(now)).orElse(now);
        Child replacement = new Child(id, source.parentId(), label, state, observed);
        List<Child> updated = new ArrayList<>(children);
        if (previous.isPresent()) {
            updated.set(updated.indexOf(previous.orElseThrow()), replacement);
        }
        else {
            updated.add(replacement);
        }
        return new TurnSubagents(updated, shortened);
    }

    /** The parent ending proves no further live ownership, not that each child completed successfully. */
    public TurnSubagents finish(Instant now)
    {
        requireNonNull(now, "now is null");
        return new TurnSubagents(children.stream().map(child -> child.state() == State.RUNNING
                ? new Child(child.id(), child.parentId(), child.label(), State.UNKNOWN, now.isBefore(child.observedAt()) ? child.observedAt() : now)
                : child).collect(toImmutableList()), truncated);
    }

    private TurnSubagents omitted()
    {
        return truncated ? this : new TurnSubagents(children, true);
    }

    private static boolean identity(String value)
    {
        return !value.isBlank() && value.length() <= 256 && value.codePoints().noneMatch(code -> Character.isWhitespace(code) || Character.isISOControl(code))
                && validText(value, 256);
    }

    private static boolean validText(String value, int maximum)
    {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        return bytes.length <= maximum && new String(bytes, StandardCharsets.UTF_8).equals(value);
    }

    private static String label(String value)
    {
        int end = 0;
        int bytes = 0;
        while (end < value.length()) {
            int code = value.codePointAt(end);
            if (code >= 0xD800 && code <= 0xDFFF) {
                return "Subagent";
            }
            int size = code <= 0x7F ? 1 : code <= 0x7FF ? 2 : code <= 0xFFFF ? 3 : 4;
            if (bytes + size > 2000) {
                break;
            }
            bytes += size;
            end += Character.charCount(code);
        }
        String result = value.substring(0, end);
        return result.isBlank() ? "Subagent" : result;
    }

    public record Child(String id, Optional<String> parentId, String label, State state, Instant observedAt)
    {
        public Child
        {
            checkArgument(identity(requireNonNull(id, "id is null")), "invalid child identity");
            requireNonNull(parentId, "parentId is null");
            checkArgument(parentId.stream().allMatch(TurnSubagents::identity) && !parentId.equals(Optional.of(id)), "invalid child parent");
            checkArgument(!requireNonNull(label, "label is null").isBlank() && validText(label, 2000), "invalid child label");
            requireNonNull(state, "state is null");
            requireNonNull(observedAt, "observedAt is null");
        }
    }

    public enum State
    {
        RUNNING, COMPLETED, FAILED, STOPPED, UNKNOWN
    }
}
