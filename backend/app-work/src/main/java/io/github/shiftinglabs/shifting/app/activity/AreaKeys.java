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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableSet;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

/**
 * The areas of one repository, found from the changed paths ByteQuay has seen rather than from configuration: a top folder whose changes
 * fall into five or more sibling folders, such as {@code plugin/} or {@code packages/}, is a container whose children are the areas, and
 * any other top folder is an area of its own.
 */
final class AreaKeys
{
    static final int CONTAINER_CHILDREN = 5;

    private static final Pattern TAG = Pattern.compile("^\\[([^\\[\\]]{1,40})]");

    private final Set<String> containers;

    private AreaKeys(Set<String> containers)
    {
        this.containers = containers;
    }

    /** Keys with the containers already known, such as those the user's own areas show. */
    static AreaKeys withContainers(Set<String> containers)
    {
        return new AreaKeys(ImmutableSet.copyOf(containers));
    }

    static AreaKeys of(Collection<String> seenPaths)
    {
        Map<String, Set<String>> children = new HashMap<>();
        for (String path : seenPaths) {
            List<String> parts = Splitter.on('/').splitToList(path);
            if (parts.size() > 2) {
                children.computeIfAbsent(parts.get(0), ignored -> new HashSet<>()).add(parts.get(1));
            }
        }
        return new AreaKeys(children.entrySet().stream().filter(entry -> entry.getValue().size() >= CONTAINER_CHILDREN).map(Map.Entry::getKey)
                .collect(toImmutableSet()));
    }

    /** The areas the paths fall in, the most-changed first; a file at the repository's root belongs to none. */
    List<String> areas(Collection<String> paths)
    {
        return paths.stream().map(this::area).flatMap(Optional::stream)
                .collect(groupingBy(area -> area, LinkedHashMap::new, counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .collect(toImmutableList());
    }

    private Optional<String> area(String path)
    {
        List<String> parts = Splitter.on('/').splitToList(path);
        if (parts.size() < 2) {
            return Optional.empty();
        }
        String top = parts.get(0);
        return Optional.of(containers.contains(top) && parts.size() > 2 ? top + "/" + parts.get(1) : top);
    }

    /**
     * The folders an item's labels name, in the labels' order, for an item whose changed paths are unknown. A label names a folder when it
     * is the folder's own name or that name's last part, as "orc" names plugin/connector-orc. Most labels name none, such as a review
     * state or a signed agreement, and a label two folders could share places nothing.
     */
    static List<String> labelled(Collection<String> labels, Collection<String> folders)
    {
        return labels.stream()
                .map(label -> label.strip().toLowerCase(Locale.ROOT).replace(' ', '-'))
                .filter(label -> !label.isEmpty())
                .flatMap(label -> {
                    List<String> named = folders.stream().filter(folder -> names(folder, label)).distinct().limit(2).collect(toImmutableList());
                    return named.size() == 1 ? named.stream() : Stream.empty();
                })
                .distinct()
                .collect(toImmutableList());
    }

    private static boolean names(String folder, String label)
    {
        String name = folder.substring(folder.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return name.equals(label) || name.endsWith("-" + label);
    }

    /** A title's leading tag, such as "core" in "[core] Fix the planner", for an item whose changed paths are unknown. */
    static Optional<String> tag(String title)
    {
        Matcher matcher = TAG.matcher(title.strip());
        return matcher.find() ? Optional.of(matcher.group(1).strip().toLowerCase(Locale.ROOT)).filter(tag -> !tag.isEmpty()) : Optional.empty();
    }
}
