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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Each cue describes a complete, seekable state. IDs survive a reroute even when an endpoint changes. */
public record GuideScene(String key, String title, String layout, List<Node> nodes, List<Cue> cues)
{
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9-]{0,47}");

    public GuideScene
    {
        identifier(key);
        checkText(title, "title", 110);
        checkArgument(ImmutableSet.of("flow", "comparison", "sequence").contains(layout), "Unknown layout");
        nodes = ImmutableList.copyOf(nodes);
        cues = ImmutableList.copyOf(cues);
        Set<String> names = ids(nodes, Node::id, 1, 9, "nodes");
        ids(cues, Cue::id, 1, 8, "cues");
        for (Cue cue : cues) {
            Set<String> edges = ids(cue.edges(), Edge::id, 0, 12, "edges");
            for (Edge edge : cue.edges()) {
                checkArgument(!names.contains(edge.id()), "Edge shares a node ID: %s", edge.id());
                checkArgument(names.contains(edge.from()) && names.contains(edge.to()), "Unknown endpoint on edge %s", edge.id());
            }
            checkArgument(names.containsAll(ids(cue.values(), Value::node, 0, 9, "values")), "Unknown value node in %s", cue.id());
            checkArgument(edges.containsAll(cue.travel()), "travel must reference this cue's edges in %s", cue.id());
            for (String focus : cue.focus()) {
                checkArgument(names.contains(focus) || edges.contains(focus), "Unknown focus %s", focus);
            }
        }
    }

    static void identifier(String id)
    {
        checkArgument(IDENTIFIER.matcher(checkText(id, "id")).matches(), "Invalid identifier %s", id);
    }

    static <T> Set<String> ids(List<T> items, Function<T, String> key, int minimum, int maximum, String name)
    {
        checkArgument(items.size() >= minimum && items.size() <= maximum, "%s must have %s to %s items", name, minimum, maximum);
        Set<String> found = new HashSet<>();
        for (T item : items) {
            String id = key.apply(item);
            identifier(id);
            checkArgument(found.add(id), "Duplicate %s ID %s", name, id);
        }
        return ImmutableSet.copyOf(found);
    }

    Cue cue(String id)
    {
        return cues.stream().filter(cue -> cue.id().equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown cue " + id));
    }

    void checkElement(Cue cue, String id)
    {
        checkArgument(nodes.stream().anyMatch(node -> node.id().equals(id)) || cue.edges().stream().anyMatch(edge -> edge.id().equals(id)), "Unknown selection %s", id);
    }

    public record Node(String id, String role, String label)
    {
        public Node
        {
            checkArgument(ImmutableSet.of("input", "step", "decision", "output", "check").contains(role), "Unknown node role");
            checkText(label, "label", 60);
        }
    }

    public record Edge(String id, String from, String to, Optional<String> label)
    {
        public Edge
        {
            checkOptionalText(label, "label", 50);
        }
    }

    public record Value(String node, String text)
    {
        public Value
        {
            checkText(text, "value", 64);
        }
    }

    /**
     * One idea of a chapter.
     *
     * @param title a few words that name it, in the chapter's list of ideas; empty in a guide written before ideas had one
     */
    public record Cue(String id, Optional<String> title, String caption, String basis, List<String> sources, List<Value> values, List<Edge> edges,
            List<String> focus, List<String> travel, Optional<Prediction> predict)
    {
        public Cue
        {
            checkOptionalText(title, "title", 60);
            checkText(caption, "caption", 280);
            checkText(basis, "basis");
            sources = ImmutableList.copyOf(sources);
            values = ImmutableList.copyOf(values);
            edges = ImmutableList.copyOf(edges);
            focus = ImmutableList.copyOf(focus);
            travel = ImmutableList.copyOf(travel);
            ids(sources, Function.identity(), 1, 5, "sources");
            ids(focus, Function.identity(), 1, 5, "focus");
            ids(travel, Function.identity(), 0, 6, "travel");
            requireNonNull(predict, "predict is null");
        }
    }

    public record Prediction(String question, List<Choice> choices, String expected)
    {
        public Prediction
        {
            checkText(question, "question", 180);
            choices = ImmutableList.copyOf(choices);
            checkArgument(ids(choices, Choice::id, 2, 4, "choices").contains(expected), "Unknown expected choice");
        }
    }

    public record Choice(String id, String label, String feedback)
    {
        public Choice
        {
            checkText(label, "choice", 80);
            checkText(feedback, "feedback", 220);
        }
    }
}
