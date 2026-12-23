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
import com.google.common.base.CharMatcher;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * What a person's devices and the server say about chat, inside a {@link ServerFrame.Chat}, named by {@code kind}: friends, requests
 * and settings, groups and their topics, and the messages of each conversation. People are the GitHub users an admin named for them; each app draws a
 * person's name and picture from GitHub itself. A device whose hello lists the {@code chat} feature hears its person's
 * {@link State} on connecting and whenever it changes, and each conversation's changes as they happen; it asks for what it missed
 * with {@link CatchUp}.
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
        @JsonSubTypes.Type(value = ChatFrame.Report.class, name = "report"),
        @JsonSubTypes.Type(value = ChatFrame.Judge.class, name = "judge"),
        @JsonSubTypes.Type(value = ChatFrame.State.class, name = "state"),
        @JsonSubTypes.Type(value = ChatFrame.Send.class, name = "send"),
        @JsonSubTypes.Type(value = ChatFrame.Edit.class, name = "edit"),
        @JsonSubTypes.Type(value = ChatFrame.Delete.class, name = "delete"),
        @JsonSubTypes.Type(value = ChatFrame.React.class, name = "react"),
        @JsonSubTypes.Type(value = ChatFrame.Read.class, name = "read"),
        @JsonSubTypes.Type(value = ChatFrame.Mute.class, name = "mute"),
        @JsonSubTypes.Type(value = ChatFrame.PinChat.class, name = "pinChat"),
        @JsonSubTypes.Type(value = ChatFrame.Pin.class, name = "pin"),
        @JsonSubTypes.Type(value = ChatFrame.Pins.class, name = "pins"),
        @JsonSubTypes.Type(value = ChatFrame.Search.class, name = "search"),
        @JsonSubTypes.Type(value = ChatFrame.Searched.class, name = "searched"),
        @JsonSubTypes.Type(value = ChatFrame.Accept.class, name = "accept"),
        @JsonSubTypes.Type(value = ChatFrame.Hide.class, name = "hide"),
        @JsonSubTypes.Type(value = ChatFrame.CatchUp.class, name = "catchUp"),
        @JsonSubTypes.Type(value = ChatFrame.Older.class, name = "older"),
        @JsonSubTypes.Type(value = ChatFrame.Conversation.class, name = "conversation"),
        @JsonSubTypes.Type(value = ChatFrame.Messages.class, name = "messages"),
        @JsonSubTypes.Type(value = ChatFrame.CaughtUp.class, name = "caughtUp"),
        @JsonSubTypes.Type(value = ChatFrame.Posted.class, name = "posted"),
        @JsonSubTypes.Type(value = ChatFrame.NewGroup.class, name = "newGroup"),
        @JsonSubTypes.Type(value = ChatFrame.NewTopic.class, name = "newTopic"),
        @JsonSubTypes.Type(value = ChatFrame.Rename.class, name = "rename"),
        @JsonSubTypes.Type(value = ChatFrame.AddPeople.class, name = "addPeople"),
        @JsonSubTypes.Type(value = ChatFrame.RemovePerson.class, name = "removePerson"),
        @JsonSubTypes.Type(value = ChatFrame.Admin.class, name = "admin"),
        @JsonSubTypes.Type(value = ChatFrame.Link.class, name = "link"),
        @JsonSubTypes.Type(value = ChatFrame.Unlink.class, name = "unlink"),
        @JsonSubTypes.Type(value = ChatFrame.Linked.class, name = "linked"),
        @JsonSubTypes.Type(value = ChatFrame.Look.class, name = "look"),
        @JsonSubTypes.Type(value = ChatFrame.Looked.class, name = "looked"),
        @JsonSubTypes.Type(value = ChatFrame.Join.class, name = "join"),
        @JsonSubTypes.Type(value = ChatFrame.Group.class, name = "group"),
        @JsonSubTypes.Type(value = ChatFrame.Gone.class, name = "gone")})
public sealed interface ChatFrame
{
    /** What a device's hello and the server's welcome list when they speak chat. */
    String FEATURE = "chat";
    /** What nobody sees: every kind of space, and marks that take no room. */
    CharMatcher BLANK = CharMatcher.whitespace().or(CharMatcher.anyOf("\u200b\u2060\ufeff"));
    int MAX_NOTE = 280;
    int MAX_TEXT = 8000;
    int MAX_REPOSITORIES = 1000;
    int MAX_FOUND = 20;
    int MAX_LISTED = 2000;
    /** Messages in one {@link Messages}: a conversation's newest, or an older page. */
    int MAX_PAGE = 50;
    /** Pinned messages in one conversation. */
    int MAX_PINS = 50;
    int MAX_SEARCH = 100;
    /** Messages in one {@link Searched}. */
    int MAX_HITS = 30;
    /** Messages before the reported one that a report shows. */
    int MAX_BEFORE = 5;
    Pattern REPOSITORY = Pattern.compile("[a-z0-9_.-]{1,100}/[a-z0-9_.-]{1,100}");
    /** The start of a GitHub username. */
    Pattern QUERY = Pattern.compile("[A-Za-z0-9-]{1,39}");
    /** A reaction: an emoji, or a short word, without spaces. */
    Pattern EMOJI = Pattern.compile("[^\\p{Cc}\\p{Cs}\\p{Z}]{1,32}");
    /** The name of a group or a topic. */
    int MAX_NAME = 100;
    int MAX_PEOPLE = 200;
    int MAX_LINK_DAYS = 30;
    /** What a group's link carries. */
    Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{22}");
    /** A review comment on GitHub. */
    Pattern REVIEW_COMMENT = Pattern.compile("https://github\\.com/[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}/pull/[1-9][0-9]{0,9}#discussion_r[1-9][0-9]{0,18}");

    /** What only the server says; a device that says one is closed. */
    sealed interface FromServer
            extends ChatFrame {}

    /** What a device asks of a group itself, not of its messages. */
    sealed interface OfGroups
            extends ChatFrame {}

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

    /** Device to server: its person's privacy and notifications from now on. */
    record Settings(Privacy privacy, Notifications notifications)
            implements ChatFrame
    {
        public Settings
        {
            requireNonNull(privacy, "privacy is null");
            requireNonNull(notifications, "notifications is null");
        }
    }

    /**
     * Who may message a person, who may ask to be their friend, whether a search finds them, whether others see what they've read, and
     * whether offensive messages from people who aren't their friends are covered.
     */
    record Privacy(Who messages, Who requests, boolean findable, boolean receipts, boolean cover)
    {
        public static final Privacy DEFAULT = new Privacy(Who.SHARED, Who.ANYONE, true, true, true);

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
            implements FromServer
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

    /**
     * What a person's phones are pushed while closed: direct messages; what reaches them in a group by naming or answering them, or in a
     * thread they're in, muted or not; every other message of the groups they didn't mute; and its text, or only "New message".
     */
    record Notifications(boolean direct, boolean mentions, boolean groups, boolean showText)
    {
        public static final Notifications DEFAULT = new Notifications(true, true, false, false);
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
     * Device to server: its person reports a message they see, or someone here, to the server's admins, who then read a copy of it and of
     * up to {@link #MAX_BEFORE} messages before it, or of the friend request that waits. Reports of one message are one to the admins.
     * With {@code block}, its person also blocks whoever it's about.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Report(Optional<UUID> message, @JsonProperty("githubID") Optional<Long> githubId, Reason reason, Optional<String> note, boolean block)
            implements ChatFrame
    {
        public Report
        {
            checkArgument(requireNonNull(message, "message is null").isPresent() != requireNonNull(githubId, "githubId is null").isPresent(),
                    "A report is about a message or a GitHub user");
            checkArgument(githubId.orElse(1L) > 0, "Invalid GitHub user ID");
            requireNonNull(reason, "reason is null");
            checkNote(note);
        }

        /** Spam or a scam; insults, threats or hate; sexual content; or something else. */
        public enum Reason
        {
            @JsonProperty("spam") SPAM,
            @JsonProperty("insult") INSULT,
            @JsonProperty("sexual") SEXUAL,
            @JsonProperty("other") OTHER
        }
    }

    /** An admin's device to server: what they decided on a report of someone else. Someone suspended is let back in by any report of them. */
    record Judge(UUID report, Verdict verdict)
            implements ChatFrame
    {
        public Judge
        {
            requireNonNull(report, "report is null");
            requireNonNull(verdict, "verdict is null");
        }

        /** Delete the message; suspend the account, which ends every report of it; dismiss the report; or let the account back in. */
        public enum Verdict
        {
            @JsonProperty("delete") DELETE,
            @JsonProperty("suspend") SUSPEND,
            @JsonProperty("dismiss") DISMISS,
            @JsonProperty("letIn") LET_IN
        }
    }

    /**
     * Server to each of a person's chat devices, on connecting and whenever it changes: their settings, their friends, the requests
     * waiting for their answer, the ones they asked that weren't accepted yet, and who they blocked. A request they asked stays
     * waiting to them for a week however it was answered, unless accepted. Then the GitHub user IDs of this server's {@code admins},
     * who judge reports; where to email them; the messages this person {@code reported} that are still there; and, for an admin, the
     * {@code reports}.
     */
    record State(Privacy privacy, Notifications notifications, List<Person> friends, List<Request> incoming, List<Request> outgoing, List<Person> blocked,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Long> admins, @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<String> contact,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Reported> reported, @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<Reports> reports)
            implements FromServer
    {
        public State
        {
            requireNonNull(privacy, "privacy is null");
            requireNonNull(notifications, "notifications is null");
            friends = ImmutableList.copyOf(friends);
            incoming = ImmutableList.copyOf(incoming);
            outgoing = ImmutableList.copyOf(outgoing);
            blocked = ImmutableList.copyOf(blocked);
            checkArgument(friends.size() <= MAX_LISTED && incoming.size() <= MAX_LISTED && outgoing.size() <= MAX_LISTED && blocked.size() <= MAX_LISTED,
                    "Too many people");
            admins = admins == null ? ImmutableList.of() : ImmutableList.copyOf(admins);
            requireNonNull(contact, "contact is null").ifPresent(ServerFrame::checkEmail);
            reported = reported == null ? ImmutableList.of() : ImmutableList.copyOf(reported);
            requireNonNull(reports, "reports is null");
        }
    }

    /** A message a person reported, and what an admin did: nothing yet, left it, or suspended whoever wrote it. */
    record Reported(UUID message, Standing standing)
    {
        public Reported
        {
            requireNonNull(message, "message is null");
            requireNonNull(standing, "standing is null");
        }

        public enum Standing
        {
            @JsonProperty("waiting") WAITING,
            @JsonProperty("left") LEFT,
            @JsonProperty("suspended") SUSPENDED
        }
    }

    /** To an admin: the reports waiting for one and those that are done, the newest first, but none about themself. */
    record Reports(List<Waiting> waiting, List<Done> done)
    {
        /** Of the waiting ones, and of the done ones. */
        public static final int MOST = 100;

        public Reports
        {
            waiting = ImmutableList.copyOf(waiting);
            done = ImmutableList.copyOf(done);
        }

        /**
         * One message, or one person, that people reported: who it's about, since when they're here, in how many groups, and whether they're
         * suspended already; the group and topic a message was in, unless it was direct; the words as they were, the reported ones last; and
         * who reported it, first come first.
         */
        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Waiting(UUID id, GitHubUser about, long joinedAt, int groups, boolean suspended, Subject subject, Optional<Where> where, List<Said> said, List<By> by)
        {
            public Waiting
            {
                requireNonNull(id, "id is null");
                requireNonNull(about, "about is null");
                requireNonNull(subject, "subject is null");
                requireNonNull(where, "where is null");
                said = ImmutableList.copyOf(said);
                checkArgument(said.size() <= MAX_BEFORE + 1, "Too many messages");
                by = ImmutableList.copyOf(by);
                checkArgument(!by.isEmpty(), "A report has someone behind it");
            }

            /** A message, one that's deleted since, a friend request with its note, or a person without any words of theirs. */
            public enum Subject
            {
                @JsonProperty("message") MESSAGE,
                @JsonProperty("deleted") DELETED,
                @JsonProperty("request") REQUEST,
                @JsonProperty("person") PERSON
            }
        }

        public record Where(String group, String topic)
        {
            public Where
            {
                checkName(group);
                checkName(topic);
            }
        }

        public record Said(GitHubUser from, String text, long sentAt)
        {
            public Said
            {
                requireNonNull(from, "from is null");
                checkText(text, MAX_TEXT);
            }
        }

        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record By(GitHubUser github, Report.Reason reason, Optional<String> note, long at)
        {
            public By
            {
                requireNonNull(github, "github is null");
                requireNonNull(reason, "reason is null");
                checkNote(note);
            }
        }

        /** What an admin decided about whom, and whether that person is suspended now. */
        public record Done(UUID id, GitHubUser about, Judge.Verdict verdict, GitHubUser by, long at, boolean suspended)
        {
            public Done
            {
                requireNonNull(id, "id is null");
                requireNonNull(about, "about is null");
                checkArgument(requireNonNull(verdict, "verdict is null") != Judge.Verdict.LET_IN, "Letting someone in ends no report");
                requireNonNull(by, "by is null");
            }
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

    /** A friend request: from or to whom, depending on the list it's in, and whether its note may be {@code offensive}. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Request(UUID id, Person person, Optional<String> note, long askedAt, boolean offensive)
    {
        public Request
        {
            requireNonNull(id, "id is null");
            requireNonNull(person, "person is null");
            checkNote(note);
        }
    }

    /**
     * Device to server: a message, with the ID its app made, to a conversation, or to a GitHub user, which starts their direct
     * conversation. The same ID again is kept once. The device hears it back in {@link Messages}, with its number. In a group's topic it
     * may go in the {@code thread} under another message.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Send(UUID id, Optional<UUID> conversation, @JsonProperty("githubID") Optional<Long> githubId, String text, Optional<UUID> replyTo, Optional<UUID> thread)
            implements ChatFrame
    {
        public Send
        {
            requireNonNull(id, "id is null");
            checkArgument(requireNonNull(conversation, "conversation is null").isPresent() != requireNonNull(githubId, "githubId is null").isPresent(),
                    "A message goes to a conversation or to a GitHub user");
            checkArgument(githubId.orElse(1L) > 0, "Invalid GitHub user ID");
            checkText(text, MAX_TEXT);
            requireNonNull(replyTo, "replyTo is null");
            requireNonNull(thread, "thread is null");
        }
    }

    /** Device to server: new words for one of its person's messages. */
    record Edit(UUID id, String text)
            implements ChatFrame
    {
        public Edit
        {
            requireNonNull(id, "id is null");
            checkText(text, MAX_TEXT);
        }
    }

    /** Device to server: take back one of its person's messages, or any in a group they're an admin of; it stays in its place as deleted. */
    record Delete(UUID id)
            implements ChatFrame
    {
        public Delete
        {
            requireNonNull(id, "id is null");
        }
    }

    /** Device to server: add or take back its person's reaction to a message. */
    record React(UUID id, String emoji, boolean on)
            implements ChatFrame
    {
        public React
        {
            requireNonNull(id, "id is null");
            checkArgument(emoji != null && EMOJI.matcher(emoji).matches(), "Invalid emoji");
        }
    }

    /**
     * Device to server: its person read a conversation up to this message number. Their other devices hear it, and the others in it
     * only when they show read receipts.
     */
    record Read(UUID conversation, long number)
            implements ChatFrame
    {
        public Read
        {
            requireNonNull(conversation, "conversation is null");
            checkArgument(number >= 1, "Invalid message number");
        }
    }

    /** Device to server: push nothing of a direct conversation, or of a whole group but what reaches its person, or push it again. */
    record Mute(UUID conversation, boolean muted)
            implements ChatFrame
    {
        public Mute
        {
            requireNonNull(conversation, "conversation is null");
        }
    }

    /** Device to server: keep a direct conversation, or a group, at the top of its person's own list, or no more. */
    record PinChat(UUID conversation, boolean pinned)
            implements ChatFrame
    {
        public PinChat
        {
            requireNonNull(conversation, "conversation is null");
        }
    }

    /** Device to server: pin a message for everyone in its conversation, or unpin it, whoever pinned it. One in a thread can't be. */
    record Pin(UUID id, boolean pinned)
            implements ChatFrame
    {
        public Pin
        {
            requireNonNull(id, "id is null");
        }
    }

    /**
     * Server to a person's devices: all of a conversation's pinned messages, the last pinned first, whenever one is pinned or unpinned,
     * and as a device catches up. One edited or deleted since comes in {@link Messages} only; a deleted one is pinned no more.
     */
    record Pins(UUID conversation, List<Pinned> pins)
            implements FromServer
    {
        public Pins
        {
            requireNonNull(conversation, "conversation is null");
            pins = ImmutableList.copyOf(pins);
            checkArgument(pins.size() <= MAX_PINS, "Too many pinned messages");
        }

        /** A pinned message, and who pinned it when. */
        public record Pinned(Message message, GitHubUser by, long at)
        {
            public Pinned
            {
                requireNonNull(message, "message is null");
                requireNonNull(by, "by is null");
            }
        }
    }

    /**
     * Device to server: the messages that hold every word of the query, letter case aside, in every conversation on its person's list, or
     * {@code in} one of them or in all of a group's topics. The first page is 0.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Search(String query, Optional<UUID> in, int page)
            implements ChatFrame
    {
        public Search
        {
            checkText(query, MAX_SEARCH);
            requireNonNull(in, "in is null");
            checkArgument(page >= 0 && page <= MAX_LISTED, "Invalid page");
        }
    }

    /** Server to the device that searched: a page of what it found, the newest first, and whether there are more. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Searched(String query, Optional<UUID> in, int page, List<Hit> hits, boolean more)
            implements FromServer
    {
        public Searched
        {
            checkText(query, MAX_SEARCH);
            requireNonNull(in, "in is null");
            hits = ImmutableList.copyOf(hits);
            checkArgument(hits.size() <= MAX_HITS, "Too many messages found");
        }

        /** A message, where it is, and for one in a thread the number of the message it's {@code under}. */
        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Hit(UUID conversation, Message message, Optional<Long> under)
        {
            public Hit
            {
                requireNonNull(conversation, "conversation is null");
                requireNonNull(message, "message is null");
                requireNonNull(under, "under is null");
            }
        }
    }

    /** Device to server: accept a message request, so both may write. */
    record Accept(UUID conversation)
            implements ChatFrame
    {
        public Accept
        {
            requireNonNull(conversation, "conversation is null");
        }
    }

    /** Device to server: take a conversation off its person's list until a new message comes; a hidden request stays waiting to its sender. */
    record Hide(UUID conversation)
            implements ChatFrame
    {
        public Hide
        {
            requireNonNull(conversation, "conversation is null");
        }
    }

    /**
     * Device to server, once connected: the latest change it holds of each conversation. It hears each conversation on its person's
     * list, what changed since, or the newest messages of one it doesn't hold, then {@link CaughtUp}.
     */
    record CatchUp(List<Seen> seen)
            implements ChatFrame
    {
        public CatchUp
        {
            seen = ImmutableList.copyOf(seen);
            checkArgument(seen.size() <= MAX_LISTED, "Too many conversations");
        }

        public record Seen(UUID conversation, long change)
        {
            public Seen
            {
                requireNonNull(conversation, "conversation is null");
                checkArgument(change >= 0, "Invalid change");
            }
        }
    }

    /** Device to server: the page of messages before this number in a conversation, or in one of its threads. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Older(UUID conversation, Optional<UUID> thread, long before)
            implements ChatFrame
    {
        public Older
        {
            requireNonNull(conversation, "conversation is null");
            requireNonNull(thread, "thread is null");
            checkArgument(before >= 1, "Invalid message number");
        }
    }

    /**
     * Server to a person's devices: a conversation as it stands for them, whenever that changes. Read marks show for them, and for
     * the other of a direct one who shows read receipts. A group's {@code topic} names only them as a member; {@link Group} names
     * everyone. {@code mentions} are the unread messages that reach them, which {@code unread} counts too. A topic is muted and pinned as
     * its group is. A direct one whose other person left the server is over: hidden, with no members.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Conversation(UUID id, Status status, List<Member> members, Optional<Topic> topic, int unread, int mentions, boolean muted, boolean pinned)
            implements FromServer
    {
        public Conversation
        {
            requireNonNull(id, "id is null");
            requireNonNull(status, "status is null");
            members = ImmutableList.copyOf(members);
            requireNonNull(topic, "topic is null");
            checkArgument(unread >= 0 && mentions >= 0, "Invalid unread count");
        }

        /** Whose topic it is, its name, a subject, or a pull request or issue as owner/repo#12, and the number of its last message, in a thread or not. */
        public record Topic(UUID group, String name, long last)
        {
            public Topic
            {
                requireNonNull(group, "group is null");
                checkName(name);
            }
        }

        /** Open; a message request for them to accept; their own request, waiting on the other; or off their list. */
        public enum Status
        {
            @JsonProperty("open") OPEN,
            @JsonProperty("request") REQUEST,
            @JsonProperty("waiting") WAITING,
            @JsonProperty("hidden") HIDDEN
        }

        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Member(GitHubUser github, Optional<Long> read)
        {
            public Member
            {
                requireNonNull(github, "github is null");
                requireNonNull(read, "read is null");
            }
        }
    }

    /**
     * Server to a person's devices: messages of one conversation, oldest first: one as it's sent or changed, what changed since a
     * catch-up, or with {@code before} the page the device asked for. A device keeps each message's latest change. With {@code gap},
     * messages just before these may be missing, so the device drops what it holds older than the first. Messages in threads come as
     * they're sent or changed; the rest of a {@code thread} comes when a device asks for it.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Messages(UUID conversation, Optional<UUID> thread, List<Message> messages, boolean gap, Optional<Long> before)
            implements FromServer
    {
        public Messages
        {
            requireNonNull(conversation, "conversation is null");
            requireNonNull(thread, "thread is null");
            messages = ImmutableList.copyOf(messages);
            checkArgument(messages.size() <= MAX_PAGE, "Too many messages");
            requireNonNull(before, "before is null");
        }
    }

    /**
     * A message as it stands: its number in its conversation, the conversation's change that last touched it, and who reacted how. In a
     * group's topic also the message whose {@code thread} it's in, the {@code replies} in its own, the GitHub user IDs of the people it
     * {@code reaches} by naming or answering them or in a thread they're in, the review comment its sender {@code posted} it as on GitHub,
     * and the {@code event} it tells of instead of words. One whose words may be {@code offensive} is covered by an app whose person wants
     * that and isn't its sender's friend.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Message(UUID id, long number, long change, GitHubUser from, String text, boolean offensive, Optional<UUID> replyTo, Optional<UUID> thread,
            Optional<Replies> replies, List<Long> reaches, Optional<String> posted, Optional<Event> event, long sentAt, Optional<Long> editedAt, boolean deleted,
            List<Reaction> reactions)
    {
        public Message
        {
            requireNonNull(id, "id is null");
            checkArgument(number >= 1 && change >= 1, "Invalid message number or change");
            requireNonNull(from, "from is null");
            requireNonNull(event, "event is null");
            if (deleted) {
                checkArgument("".equals(text), "A deleted message has no text");
            }
            else if (event.isEmpty() || !"".equals(text)) {
                checkText(text, MAX_TEXT);
            }
            requireNonNull(replyTo, "replyTo is null");
            requireNonNull(thread, "thread is null");
            requireNonNull(replies, "replies is null");
            reaches = ImmutableList.copyOf(reaches);
            checkPosted(requireNonNull(posted, "posted is null"));
            requireNonNull(editedAt, "editedAt is null");
            reactions = ImmutableList.copyOf(reactions);
        }

        /** How many replies a message's thread has, its last one, and the people who wrote the latest, last first. */
        public record Replies(int count, long lastNumber, long lastAt, List<GitHubUser> people)
        {
            public Replies
            {
                checkArgument(count >= 1 && lastNumber >= 1, "Invalid replies");
                people = ImmutableList.copyOf(people);
            }
        }

        /**
         * What {@code from} did: joined the group by a link of the person in {@code text}, or, between two people, came with the other's
         * invite; added or removed them, left, renamed it so, or pinned the message in {@code replyTo}.
         */
        public enum Event
        {
            @JsonProperty("joined") JOINED,
            @JsonProperty("added") ADDED,
            @JsonProperty("left") LEFT,
            @JsonProperty("removed") REMOVED,
            @JsonProperty("renamed") RENAMED,
            @JsonProperty("pinned") PINNED
        }

        public record Reaction(String emoji, List<GitHubUser> people)
        {
            public Reaction
            {
                checkArgument(emoji != null && EMOJI.matcher(emoji).matches(), "Invalid emoji");
                people = ImmutableList.copyOf(people);
                checkArgument(!people.isEmpty(), "A reaction has someone behind it");
            }
        }
    }

    /** Server to the device that caught up: everything it missed has come. */
    record CaughtUp()
            implements FromServer {}

    /** Device to server: its person's message in a thread also went to GitHub, as this review comment. */
    record Posted(UUID id, String url)
            implements ChatFrame
    {
        public Posted
        {
            requireNonNull(id, "id is null");
            checkPosted(Optional.of(url));
        }
    }

    /** Device to server: start a group with its person as admin, a General topic, and these friends of theirs. */
    record NewGroup(UUID id, String name, @JsonProperty("githubIDs") List<Long> githubIds)
            implements OfGroups
    {
        public NewGroup
        {
            requireNonNull(id, "id is null");
            checkName(name);
            githubIds = checkPeople(githubIds, 0);
        }
    }

    /** Device to server: start a topic in a group its person is in, with this ID, or list the one that has this name again. */
    record NewTopic(UUID id, UUID group, String name)
            implements OfGroups
    {
        public NewTopic
        {
            requireNonNull(id, "id is null");
            requireNonNull(group, "group is null");
            checkName(name);
        }
    }

    /** An admin's device to server: a new name for a group, or for one of its topics, by either's ID. */
    record Rename(UUID id, String name)
            implements OfGroups
    {
        public Rename
        {
            requireNonNull(id, "id is null");
            checkName(name);
        }
    }

    /** An admin's device to server: these friends of its person are in the group from now on. */
    record AddPeople(UUID group, @JsonProperty("githubIDs") List<Long> githubIds)
            implements OfGroups
    {
        public AddPeople
        {
            requireNonNull(group, "group is null");
            githubIds = checkPeople(githubIds, 1);
        }
    }

    /** Device to server: its person leaves a group, or, from an admin, someone else is out of it, which also stops its link. */
    record RemovePerson(UUID group, @JsonProperty("githubID") long githubId)
            implements OfGroups
    {
        public RemovePerson
        {
            requireNonNull(group, "group is null");
            checkArgument(githubId > 0, "Invalid GitHub user ID");
        }
    }

    /** An admin's device to server: someone in the group is an admin too, or no more. */
    record Admin(UUID group, @JsonProperty("githubID") long githubId, boolean on)
            implements OfGroups
    {
        public Admin
        {
            requireNonNull(group, "group is null");
            checkArgument(githubId > 0, "Invalid GitHub user ID");
        }
    }

    /** An admin's device to server: make the group's link, in place of the one before, for this many days and people. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Link(UUID group, int days, Optional<Integer> uses)
            implements OfGroups
    {
        public Link
        {
            requireNonNull(group, "group is null");
            checkArgument(days >= 1 && days <= MAX_LINK_DAYS, "Invalid days");
            checkArgument(uses.orElse(1) >= 1 && uses.orElse(1) <= MAX_PEOPLE, "Invalid uses");
        }
    }

    /** An admin's device to server: the group's link works no more. */
    record Unlink(UUID group)
            implements OfGroups
    {
        public Unlink
        {
            requireNonNull(group, "group is null");
        }
    }

    /** Server to the device that made a group's link: its code, which the server keeps only the hash of. */
    record Linked(UUID group, String code)
            implements FromServer
    {
        public Linked
        {
            requireNonNull(group, "group is null");
            checkCode(code);
        }
    }

    /** Device to server: what does this link join? */
    record Look(String code)
            implements OfGroups
    {
        public Look
        {
            checkCode(code);
        }
    }

    /** Server to the device that looked, or whose join the link no longer allows: the group behind a link, or nothing where it doesn't work. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Looked(String code, Optional<Invite> invite)
            implements FromServer
    {
        public Looked
        {
            checkCode(code);
            requireNonNull(invite, "invite is null");
        }

        /** The group, how many people are in it, which of them are the reader's friends, who made the link, and whether the reader is in it already. */
        public record Invite(UUID group, String name, int people, List<GitHubUser> friends, List<GitHubUser> admins, GitHubUser from, long expiresAt, boolean joined)
        {
            public Invite
            {
                requireNonNull(group, "group is null");
                checkName(name);
                checkArgument(people >= 1, "Invalid people count");
                friends = ImmutableList.copyOf(friends);
                admins = ImmutableList.copyOf(admins);
                requireNonNull(from, "from is null");
            }
        }
    }

    /** Device to server: its person joins the group behind this link. */
    record Join(String code)
            implements OfGroups
    {
        public Join
        {
            checkCode(code);
        }
    }

    /**
     * Server to a person's devices: a group they're in, whenever it changes, with everyone in it, first come first. Admins hear of its
     * link. Its topics are {@link Conversation}s.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Group(UUID id, String name, UUID general, List<Member> people, boolean muted, boolean pinned, Optional<Link> link)
            implements FromServer
    {
        public Group
        {
            requireNonNull(id, "id is null");
            checkName(name);
            requireNonNull(general, "general is null");
            people = ImmutableList.copyOf(people);
            requireNonNull(link, "link is null");
        }

        public record Member(GitHubUser github, boolean admin)
        {
            public Member
            {
                requireNonNull(github, "github is null");
            }
        }

        /** Until when a group's link works, and for how many more people. */
        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Link(GitHubUser from, long expiresAt, Optional<Integer> uses)
        {
            public Link
            {
                requireNonNull(from, "from is null");
                requireNonNull(uses, "uses is null");
            }
        }
    }

    /** Server to a person's devices: they aren't in this group any more. */
    record Gone(UUID group)
            implements FromServer
    {
        public Gone
        {
            requireNonNull(group, "group is null");
        }
    }

    private static List<Long> checkPeople(List<Long> githubIds, int least)
    {
        List<Long> people = ImmutableList.copyOf(githubIds);
        checkArgument(people.size() >= least && people.size() <= MAX_PEOPLE && people.stream().allMatch(id -> id > 0), "Invalid people");
        return people;
    }

    /** One line, without space at its ends. */
    private static void checkName(String name)
    {
        checkArgument(name != null && !name.isEmpty() && name.length() <= MAX_NAME && name.equals(BLANK.trimFrom(name)) && name.codePoints().noneMatch(ChatFrame::isUnreadable),
                "Invalid name");
    }

    private static void checkCode(String code)
    {
        checkArgument(code != null && CODE.matcher(code).matches(), "Invalid code");
    }

    private static void checkPosted(Optional<String> url)
    {
        checkArgument(url.isEmpty() || REVIEW_COMMENT.matcher(url.get()).matches(), "Invalid review comment");
    }

    private static void checkNote(Optional<String> note)
    {
        requireNonNull(note, "note is null");
        note.ifPresent(text -> checkText(text, MAX_NOTE));
    }

    /** Words a person wrote: not blank, and no control characters but line breaks and tabs. */
    private static void checkText(String text, int most)
    {
        checkArgument(text != null && !BLANK.matchesAllOf(text) && text.length() <= most &&
                text.codePoints().allMatch(point -> !isUnreadable(point) || point == '\n' || point == '\t'), "Invalid text");
    }

    /** A control character, or half of a pair: with one of those in it, an iPhone or Mac can't read a frame at all. */
    private static boolean isUnreadable(int point)
    {
        return Character.isISOControl(point) || Character.getType(point) == Character.SURROGATE;
    }
}
