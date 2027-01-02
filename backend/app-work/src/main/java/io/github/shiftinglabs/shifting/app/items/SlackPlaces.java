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
package io.github.shiftinglabs.shifting.app.items;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.settings.SourceAccess;
import io.github.shiftinglabs.shifting.app.slack.SlackAddress;
import io.github.shiftinglabs.shifting.app.slack.SlackFailure;
import io.github.shiftinglabs.shifting.app.slack.SlackGroup;
import io.github.shiftinglabs.shifting.app.slack.SlackGroup.Workspace;
import io.github.shiftinglabs.shifting.app.slack.SlackPrompt;
import io.github.shiftinglabs.shifting.app.slack.SlackThread;
import io.github.shiftinglabs.shifting.app.slack.SlackThreads;
import io.github.shiftinglabs.shifting.app.slack.SlackWindow;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.service.settings.SourceAccess.NOT_ALLOWED;
import static io.github.shiftinglabs.shifting.app.slack.SlackFailure.Kind.UNREACHABLE;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Where in Slack a name leads that the user or an agent gives: to a channel by its own name, to a thread by the link to one of its messages. */
@Component
public class SlackPlaces
{
    private static final String IN = " in ";
    /** How much of a thread's beginning tells it from another. */
    private static final int ABOUT = 60;
    private static final int MESSAGE = 2_000;
    private static final int PLACE = 200;

    private final SlackWindow window;
    private final SlackThreads threads;
    private final SlackGroup group;
    private final SourceAccess access;

    public SlackPlaces(SlackWindow window, SlackThreads threads, SlackGroup group, SourceAccess access)
    {
        this.window = requireNonNull(window, "window is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.group = requireNonNull(group, "group is null");
        this.access = requireNonNull(access, "access is null");
    }

    /**
     * @param thread the first message of the thread; empty for the channel itself
     * @param name what people call it, such as "ana in #uploads"
     * @param about how a thread begins, which tells it from another one of the same person
     */
    public record Place(Workspace workspace, String channel, Optional<String> thread, String name, Optional<String> about) {}

    /** All that a thread goes by when it is brought in. */
    public static List<String> names(SlackAddress address)
    {
        return SlackMessages.names(address);
    }

    /** Whether it is a conversation of a few people, in which one answers without a thread. */
    public static boolean direct(String channel)
    {
        return channel.startsWith("D");
    }

    public Place thread(String workspaceId, SlackAddress address)
    {
        Workspace workspace = window.workspace(address.host());
        if (access.pageRefusal(workspaceId, address.link()).isPresent()) {
            ItemUnavailableException.refuse(NOT_ALLOWED);
        }
        SlackThread thread = threads.kept(workspace.team(), address.channel(), address.ts()).map(SlackThreads.Read::thread).filter(kept -> !kept.posts().isEmpty())
                .orElseGet(() -> window.thread(workspace.team(), address.channel(), address.ts()));
        if (direct(address.channel())) {
            return new Place(workspace, address.channel(), Optional.empty(), thread.posts().stream().filter(post -> !post.authorId().equals(workspace.userId())).findFirst()
                    .map(SlackMessages::author).orElse("Slack"), Optional.empty());
        }
        // Cut at the end, so that what stands below the words takes no room from them.
        String begins = clip(SlackMessages.plain(SlackPrompt.words(thread.posts().getFirst(), MESSAGE, link -> access.pageRefusal(workspaceId, link).isEmpty())), ABOUT);
        return new Place(workspace, address.channel(), Optional.of(address.ts()), SlackMessages.called(thread), Optional.of(begins).filter(words -> !words.isEmpty()));
    }

    /**
     * The channel to write in.
     *
     * @param name its name and, when several workspaces have one with this name, " in " and the workspace's
     */
    public Place channel(String workspaceId, String name)
    {
        List<Workspace> open = open(workspaceId);
        Optional<Workspace> meant = open.stream().filter(workspace -> name.toLowerCase(Locale.ROOT).endsWith(IN + workspace.name().toLowerCase(Locale.ROOT))).findFirst();
        String channel = meant.map(workspace -> name.substring(0, name.length() - IN.length() - workspace.name().length())).orElse(name);
        Place place = channel(channel, meant.map(ImmutableList::of).orElseGet(() -> ImmutableList.copyOf(open)), "Name the one that the user means in channel, such as “" + channel
                + IN + open.getFirst().name() + "”");
        // One name alone does not say where it goes.
        return open.size() == 1 ? place : new Place(place.workspace(), place.channel(), place.thread(), place.name() + IN + place.workspace().name(), place.about());
    }

    /**
     * What Slack itself calls the place a message would go to. An agent names a place by its id, and its own words for it can be what somebody
     * told it to say.
     *
     * @param workspace what the workspace calls itself
     * @param channel also a person's id, for a conversation that nobody began yet
     * @throws SlackFailure with the reason, also when Slack knows no such place
     */
    public String called(String workspace, String channel, Optional<String> thread)
    {
        String team = group.workspaces().stream().filter(each -> each.name().equals(workspace)).findFirst().map(Workspace::team)
                .orElseThrow(() -> new SlackFailure(UNREACHABLE, "Shifting has no Slack page of this workspace, so it can neither check where the message goes nor send it. "
                        + "Ask the user to open one"));
        String name = window.place(team, channel);
        String place = name.startsWith("#") && !channel.matches("[DUW].*") ? name : SlackMessages.person(name);
        return clip(thread.map(ts -> window.thread(team, channel, ts)).filter(_ -> !direct(channel))
                .map(read -> SlackMessages.author(read.posts().getFirst()) + IN + place).orElse(place), PLACE);
    }

    /** What a workspace calls itself, by its id. */
    public String workspace(String team)
    {
        return group.workspaces().stream().filter(workspace -> workspace.team().equals(team)).findFirst().map(Workspace::name).orElse("Slack");
    }

    /** The signed-in workspaces that the user does not keep out of the repository. */
    List<Workspace> open(String workspaceId)
    {
        List<Workspace> signedIn = group.workspaces();
        if (signedIn.isEmpty()) {
            ItemUnavailableException.refuse(SlackWindow.NO_PAGE);
        }
        List<Workspace> open = signedIn.stream().filter(workspace -> access.pageRefusal(workspaceId, workspace.url()).isEmpty()).collect(toImmutableList());
        if (open.isEmpty()) {
            ItemUnavailableException.refuse(NOT_ALLOWED);
        }
        return open;
    }

    /**
     * The one channel with this name that the user is in. Every workspace has to tell its channels, since any of them may have one of that name.
     *
     * @param several what helps when more than one has it
     */
    Place channel(String name, List<Workspace> workspaces, String several)
    {
        List<Place> found = workspaces.stream().flatMap(workspace -> window.channels(workspace.team()).stream().filter(channel -> name.equals("#" + channel.name()))
                .map(channel -> new Place(workspace, channel.id(), Optional.empty(), name, Optional.empty()))).collect(toImmutableList());
        if (found.size() > 1) {
            ItemUnavailableException.refuse("more than one Slack workspace has it: " + found.stream().map(place -> place.workspace().name()).collect(joining(", "))
                    + ". " + several);
        }
        if (found.isEmpty()) {
            ItemUnavailableException.refuse("the user is in no Slack channel with this name");
        }
        return found.getFirst();
    }
}
