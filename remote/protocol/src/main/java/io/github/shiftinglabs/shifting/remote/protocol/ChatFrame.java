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
package io.github.shiftinglabs.shifting.remote.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * What a person's devices and the server say about chat, inside a {@link ServerFrame.Chat}, named by {@code kind}. People are the
 * GitHub users an admin named for them; each app draws a person's name and picture from GitHub itself. A device whose hello lists
 * the {@code chat} feature hears its person's {@link State} on connecting and whenever it changes.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ChatFrame.Repositories.class, name = "repositories"),
        @JsonSubTypes.Type(value = ChatFrame.Settings.class, name = "settings"),
        @JsonSubTypes.Type(value = ChatFrame.Find.class, name = "find"),
        @JsonSubTypes.Type(value = ChatFrame.Found.class, name = "found"),
        @JsonSubTypes.Type(value = ChatFrame.Ask.class, name = "ask"),
        @JsonSubTypes.Type(value = ChatFrame.Answer.class, name = "answer"),
        @JsonSubTypes.Type(value = ChatFrame.Cancel.class, name = "cancel"),
        @JsonSubTypes.Type(value = ChatFrame.Unfriend.class, name = "unfriend"),
        @JsonSubTypes.Type(value = ChatFrame.Block.class, name = "block"),
        @JsonSubTypes.Type(value = ChatFrame.Unblock.class, name = "unblock"),
        @JsonSubTypes.Type(value = ChatFrame.State.class, name = "state")})
public sealed interface ChatFrame
{
    /** What a device's hello and the server's welcome list when they speak chat. */
    String FEATURE = "chat";
    int MAX_NOTE = 280;
    int MAX_REPOSITORIES = 1000;
    int MAX_FOUND = 20;
    int MAX_LISTED = 2000;
    Pattern REPOSITORY = Pattern.compile("[a-z0-9_.-]{1,100}/[a-z0-9_.-]{1,100}");
    /** The start of a GitHub username. */
    Pattern QUERY = Pattern.compile("[A-Za-z0-9-]{1,39}");
    /** A note's characters: any but control characters, which leaves line breaks. */
    Pattern NOTE = Pattern.compile("[^\\p{Cc}]|\n");

    /**
     * Device to server: the repositories its person works in, as its app watches them, by lowercase owner/name. The server counts the
     * ones two people share, for "people who share a repository".
     */
    record Repositories(List<String> repositories)
            implements ChatFrame
    {
        public Repositories
        {
            repositories = ImmutableList.copyOf(repositories);
            checkArgument(repositories.size() <= MAX_REPOSITORIES && repositories.stream().allMatch(name -> REPOSITORY.matcher(name).matches()), "Invalid repositories");
        }
    }

    /** Device to server: its person's privacy from now on. */
    record Settings(Privacy privacy)
            implements ChatFrame
    {
        public Settings
        {
            requireNonNull(privacy, "privacy is null");
        }
    }

    /** Who may message a person, who may ask to be their friend, and whether a search finds them. */
    record Privacy(Who messages, Who requests, boolean findable)
    {
        public static final Privacy DEFAULT = new Privacy(Who.SHARED, Who.ANYONE, true);

        public Privacy
        {
            requireNonNull(messages, "messages is null");
            checkArgument(requireNonNull(requests, "requests is null") != Who.FRIENDS, "Friends never ask to be friends");
        }

        /** Friends, people who share a repository with them, or anyone with a GitHub user on this server. */
        public enum Who
        {
            @JsonProperty("friends") FRIENDS,
            @JsonProperty("shared") SHARED,
            @JsonProperty("anyone") ANYONE
        }
    }

    /** Device to server: the people here whose GitHub usernames start with this, letter case aside. */
    record Find(String query)
            implements ChatFrame
    {
        public Find
        {
            checkArgument(query != null && QUERY.matcher(query).matches(), "Invalid query");
        }
    }

    /** Server to the device that searched: who it found, with the repositories they share, and whether they'd take a friend request. */
    record Found(String query, List<Match> people)
            implements ChatFrame
    {
        public Found
        {
            checkArgument(query != null && QUERY.matcher(query).matches(), "Invalid query");
            people = ImmutableList.copyOf(people);
            checkArgument(people.size() <= MAX_FOUND, "Too many people found");
        }

        public record Match(GitHubUser github, int shared, boolean askable)
        {
            public Match
            {
                requireNonNull(github, "github is null");
                checkArgument(shared >= 0, "Invalid shared count");
            }
        }
    }

    /** Device to server: ask this GitHub user to be friends, with a note. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Ask(@JsonProperty("githubID") long githubId, Optional<String> note)
            implements ChatFrame
    {
        public Ask
        {
            checkArgument(githubId > 0, "Invalid GitHub user ID");
            checkNote(note);
        }
    }

    /** Device to server: accept or decline a friend request to its person. */
    record Answer(UUID request, Choice choice)
            implements ChatFrame
    {
        public Answer
        {
            requireNonNull(request, "request is null");
            requireNonNull(choice, "choice is null");
        }

        public enum Choice
        {
            @JsonProperty("accept") ACCEPT,
            @JsonProperty("decline") DECLINE
        }
    }

    /** Device to server: take back its person's friend request. */
    record Cancel(UUID request)
            implements ChatFrame
    {
        public Cancel
        {
            requireNonNull(request, "request is null");
        }
    }

    /** Device to server: stop being friends with this GitHub user. */
    record Unfriend(@JsonProperty("githubID") long githubId)
            implements ChatFrame
    {
        public Unfriend
        {
            checkArgument(githubId > 0, "Invalid GitHub user ID");
        }
    }

    /** Device to server: drop everything this GitHub user sends its person from now on, without telling them, and hide its person from their searches. */
    record Block(@JsonProperty("githubID") long githubId)
            implements ChatFrame
    {
        public Block
        {
            checkArgument(githubId > 0, "Invalid GitHub user ID");
        }
    }

    /** Device to server: stop blocking this GitHub user. */
    record Unblock(@JsonProperty("githubID") long githubId)
            implements ChatFrame
    {
        public Unblock
        {
            checkArgument(githubId > 0, "Invalid GitHub user ID");
        }
    }

    /**
     * Server to each of a person's chat devices, on connecting and whenever it changes: their privacy, their friends, the requests
     * waiting for their answer, the ones they asked that weren't accepted yet, and who they blocked. A request they asked stays
     * waiting to them for a week however it was answered, unless accepted.
     */
    record State(Privacy privacy, List<Person> friends, List<Request> incoming, List<Request> outgoing, List<Person> blocked)
            implements ChatFrame
    {
        public State
        {
            requireNonNull(privacy, "privacy is null");
            friends = ImmutableList.copyOf(friends);
            incoming = ImmutableList.copyOf(incoming);
            outgoing = ImmutableList.copyOf(outgoing);
            blocked = ImmutableList.copyOf(blocked);
            checkArgument(friends.size() <= MAX_LISTED && incoming.size() <= MAX_LISTED && outgoing.size() <= MAX_LISTED && blocked.size() <= MAX_LISTED,
                    "Too many people");
        }
    }

    /** Someone with a GitHub user on this server, and how many repositories they share with the person hearing it. */
    record Person(GitHubUser github, int shared)
    {
        public Person
        {
            requireNonNull(github, "github is null");
            checkArgument(shared >= 0, "Invalid shared count");
        }
    }

    /** A friend request: from or to whom, depending on the list it's in. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Request(UUID id, Person person, Optional<String> note, long askedAt)
    {
        public Request
        {
            requireNonNull(id, "id is null");
            requireNonNull(person, "person is null");
            checkNote(note);
        }
    }

    private static void checkNote(Optional<String> note)
    {
        requireNonNull(note, "note is null");
        note.ifPresent(text -> checkArgument(!text.isBlank() && text.length() <= MAX_NOTE && text.codePoints().allMatch(point -> NOTE.matcher(Character.toString(point)).matches()),
                "Invalid note"));
    }
}
