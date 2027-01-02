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

import com.google.common.base.Splitter;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Multimaps;
import com.google.common.collect.Sets;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.slack.SlackAddress;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.WorkLink;
import io.github.shiftinglabs.shifting.core.domain.WorkRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.WorkLinkStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.items.ItemText.about;
import static io.github.shiftinglabs.shifting.app.items.ItemText.quoted;
import static io.github.shiftinglabs.shifting.app.items.ItemText.visible;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.cut;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.fenced;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.CAME_FROM;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.NAMED;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.NOT_READ;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.READ;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.READ_COMMENTS;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.WORKS_ON;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Opens one thing a task's work touches and says what it links to, both ways as far as something is saved. */
@Component
public class LookUp
{
    private static final Logger log = LoggerFactory.getLogger(LookUp.class);
    // An answer stays under 12,000 characters: its first line, what stands before the text, then this much of it.
    private static final int ABOUT = 300;
    private static final int HEAD = 2500;
    private static final int PAGE = 8500;
    private static final int LINKS = 20;
    /** How many links of one kind stand before the text. */
    private static final int FEW = 5;
    /** So many of the tasks that read a thing are told, the newest. To ask whether one may be told can take a while. */
    private static final int READERS = 10;
    private static final String TEXT_NAMES = "Its text names";
    private static final String COMMENTS_NAME = "Its comments name";
    static final String NAMED_BY = "Pull requests that name it";
    private static final String CAME = "Came from";
    static final String MADE_IN = "Made in";
    static final String WORKED = "Worked on in";
    static final String REQUESTS = "Pull requests";
    static final String OPENED = "Read";
    static final String NAMED_IN = "Named in";
    private static final String WENT_ON = "Went on in";
    static final String NAMES_IT = "What else names it";
    static final String READ_IN = "Last read in";
    /** What the thing itself does not say, so a private one does not lead there. */
    private static final Set<String> FROM_OUTSIDE = ImmutableSet.of(MADE_IN, NAMED_BY, NAMED_IN, WENT_ON, NAMES_IT, READ_IN);
    private static final String UNKNOWN = "nothing Shifting can open goes by that name";
    private static final Pattern TICKET = Pattern.compile("(?i)(?:https://[^/\\s]+/\\S*)?\\b[a-z][a-z0-9_]*-\\d+");
    private static final Set<AgendaRefs.Kind> OWN = Sets.immutableEnumSet(AgendaRefs.Kind.TASK, AgendaRefs.Kind.WORK, AgendaRefs.Kind.EPIC);

    private final List<ItemReader> readers;
    private final HostedItems hosted;
    private final WorkOrigins origins;
    private final WorkLinkStore links;
    private final HostingIdentityStore identities;
    private final HeldSources held;
    private final Clock clock;
    // The next part of a long text goes on with the same text.
    private final Cache<Key, Kept> recent = CacheBuilder.newBuilder().maximumSize(50).expireAfterWrite(Duration.ofMinutes(2)).build();
    private final Cache<Key, String> files = CacheBuilder.newBuilder().maximumSize(5).expireAfterWrite(Duration.ofMinutes(10)).build();
    // A private thing that opened leads on to what it links. After a restart the agent opens that thing again.
    private final LoadingCache<TaskId, Set<String>> reached = CacheBuilder.newBuilder().maximumSize(100).build(CacheLoader.from(() -> Sets.newConcurrentHashSet()));

    private record Key(TaskId task, boolean attended, String name) {}

    private record Found(ItemReader reader, String name) {}

    /** A thing as it was read at a time. */
    private record Kept(Item item, Instant at) {}

    /**
     * What an item links to, each once and the most telling first.
     *
     * @param left how many more there are of which the task may not know
     */
    private record Links(List<Item.Link> shown, int left) {}

    /**
     * One thing as a list tells it.
     *
     * @param links what it links to, as far as the task may know, the most telling first
     * @param left how many more there are of which the task may not know
     */
    record Opened(Item item, List<Item.Link> links, int left) {}

    LookUp(List<ItemReader> readers, HostedItems hosted, WorkOrigins origins, WorkLinkStore links, HostingIdentityStore identities, HeldSources held, Clock clock)
    {
        // A page that is an issue or a ticket opens as that.
        this.readers = ImmutableList.sortedCopyOf(Comparator.comparing(Pages.class::isInstance), readers);
        this.hosted = requireNonNull(hosted, "hosted is null");
        this.origins = requireNonNull(origins, "origins is null");
        this.links = requireNonNull(links, "links is null");
        this.identities = requireNonNull(identities, "identities is null");
        this.held = requireNonNull(held, "held is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * One part of a thing, by the name the agent found.
     *
     * @param asked empty for the task itself, whose links are its own list
     */
    public String open(Viewer asking, Optional<String> asked, Optional<Part> part, Optional<String> file, int offset)
    {
        String task = WorkLink.task(asking.task().id().toString());
        Viewer viewer = reaching(asking);
        String wanted = asked.map(String::strip).orElseGet(() -> AgendaRefs.task(asking.task().id().toString()));
        Part shown = part.orElse(asked.isEmpty() ? Part.LINKS : Part.TEXT);
        try {
            Kept kept = item(viewer, wanted, shown == Part.TEXT && offset == 0);
            Item item = kept.item();
            save(viewer, READ, item);
            if (shown == Part.COMMENTS && offset == 0) {
                toldComments(viewer, item, kept.at());
            }
            Links linked = links(viewer, item, item.key().equals(task));
            String again = item.failure().map(why -> "; reading it again failed: " + why).orElse("");
            return item.name() + " " + quoted(item.ref().title()) + " · " + ellipsize(about(item.ref()), ABOUT) + " · " + item.age() + again + "\n" + switch (shown) {
                case TEXT -> (offset == 0 ? head(viewer, item, linked) : "") + page("Text", item.text(), offset);
                case COMMENTS -> page("Comments, newest first", String.join("\n\n", item.comments()), offset);
                case LINKS -> list(viewer, linked, offset);
                case FILE -> file.map(id -> file(viewer, item, id, offset))
                        .orElseGet(() -> page("Files, of which part=file with file=<id> reads one", String.join("\n", item.files()), offset));
            };
        }
        catch (ItemUnavailableException unavailable) {
            // Another word was only a guess of the agent's.
            if (!unavailable.getMessage().equals(UNKNOWN) || wanted.startsWith("https://")) {
                save(viewer, unread(viewer, wanted, unavailable.getMessage()));
            }
            return clip(wanted, 300) + " could not be read: " + unavailable.getMessage();
        }
    }

    /**
     * One thing for a list that nobody asked for, so this is no sign that the task's agent read it.
     *
     * @throws ItemUnavailableException with the reason when the task cannot read it now
     */
    Opened opened(Viewer viewer, String asked)
    {
        Item item = item(viewer, asked, false).item();
        Links all = links(viewer, item, false);
        return new Opened(item, all.shown(), all.left());
    }

    /** The same without what it links to. To find that takes longer than the thing itself, and a turn waits. */
    Opened alone(Viewer viewer, String asked)
    {
        return new Opened(item(viewer, asked, false).item(), ImmutableList.of(), 0);
    }

    /** The task with all that it reached: an open private thing leads on to what it links. */
    Viewer reaching(Viewer viewer)
    {
        return viewer.following(reached.getUnchecked(viewer.task().id()));
    }

    /** The same, once the user put these beside their words, each by its address or its key. That is as good as a name that they typed. */
    Viewer bringing(Viewer viewer, Stream<AttachedPage> attached)
    {
        attached.flatMap(page -> called(viewer, page.address()).stream()).map(LookUp::lower).forEach(reached.getUnchecked(viewer.task().id())::add);
        return reaching(viewer);
    }

    /** The key by which saved links and work items know what a name means; empty for what is no name. */
    public Optional<String> key(Viewer viewer, String asked)
    {
        return called(viewer, asked).map(name -> item(reaching(viewer).saved(), name, false).item().key()).map(key -> key.startsWith("WORK:") || key.startsWith("EPIC:")
                ? key.substring("WORK:".length()) : key);
    }

    /** The usual name of something Shifting can open; empty for any other name or address. */
    Optional<String> called(Viewer viewer, String asked)
    {
        return found(viewer, asked).map(Found::name);
    }

    /** Whether a page is an issue, a request or a ticket, which says more than the page's text. */
    boolean moreThanAPage(Viewer viewer, String address)
    {
        return found(viewer, address).filter(found -> !(found.reader() instanceof Pages || found.reader() instanceof SlackMessages)).isPresent();
    }

    /** Saves what a thing is to the task. The task itself is left out: its agent repeats its name, and the user may quote that. */
    void save(Viewer viewer, WorkLink.Kind kind, Item item)
    {
        if (!item.key().equals(WorkLink.task(viewer.task().id().toString()))) {
            WorkLink link = link(viewer, kind, item, clock.instant());
            links.save(link);
            held.tell(viewer.task(), held.sources(link));
        }
    }

    /** The task was told what people said on a ticket until then, so none of that is new to it. */
    void toldComments(Viewer viewer, Item item, Instant until)
    {
        // Of a ticket that was only listed the comments were never read, so none are told.
        if (item.ref().kind().equals(WorkRef.TICKET) && !item.comments().isEmpty()) {
            links.renew(link(viewer, READ_COMMENTS, item, until));
        }
    }

    /** The task's next read of a thing is a new one, however shortly ago the last one was. */
    void forget(Viewer viewer, String name)
    {
        recent.invalidateAll(ImmutableList.of(new Key(viewer.task().id(), true, name), new Key(viewer.task().id(), false, name)));
    }

    /** The task was given the text of a thing that its agent did not open. */
    void tell(Viewer viewer, Item item)
    {
        held.tell(viewer.task(), held.sources(link(viewer, WorkLink.Kind.READ, item, clock.instant())));
    }

    private static WorkLink link(Viewer viewer, WorkLink.Kind kind, Item item, Instant at)
    {
        return new WorkLink(WorkLink.task(viewer.task().id().toString()), kind, item.key(), viewer.workspaceId(), at,
                clip(item.name() + " " + item.ref().title(), 200), item.ref().address());
    }

    /** Something that could not be opened, with the reason as a person reads it. */
    WorkRef unread(Viewer viewer, String asked, String reason)
    {
        String name = clip(called(viewer, asked).orElse(asked), 300);
        String kind = kind(viewer, name);
        // The name of an email tells a person nothing.
        String title = kind.equals(WorkRef.MAIL) ? line(viewer, name).map(WorkRef::title).orElse("") : "";
        // The user has to see that their own limit did it. What the agent is told about something private is for the agent.
        String why = limit(viewer, name).or(() -> closed(viewer, name).map(_ -> "private"))
                .orElseGet(() -> kind.equals(WorkRef.TICKET) && reason.startsWith("sign-in ended") ? "Jira " + reason : clip(reason, 200));
        return new WorkRef(kind, name, title, why, "", Optional.of(name).filter(address -> address.startsWith("https://")), Optional.empty());
    }

    void save(Viewer viewer, WorkRef unread)
    {
        links.save(new WorkLink(WorkLink.task(viewer.task().id().toString()), NOT_READ, WorkLink.unopened(unread.name()), viewer.workspaceId(), clock.instant(),
                unread.name() + " " + unread.facts(), Optional.empty()));
    }

    String kind(Viewer viewer, String name)
    {
        return found(viewer, name).map(found -> found.reader().kind(viewer, name)).orElseGet(() -> TICKET.matcher(name).matches() ? WorkRef.TICKET : WorkRef.LINK);
    }

    /** What the user's words pick or name, each once: a pick whatever the sentence says of it, and a name unless it says to leave it out. */
    List<String> named(Viewer viewer, String words)
    {
        String text = UserWords.withoutLeftOut(UserWords.PICK.matcher(words).replaceAll(" "));
        return Stream.concat(ComposerItems.picked(words).stream().map(ref -> called(viewer, ref).orElse(ref)), names(viewer, text, Optional.of(viewer.repository())).stream())
                .distinct().collect(toImmutableList());
    }

    /** What the other things of saved links are called, each as it opens now. */
    List<String> names(Viewer viewer, List<WorkLink> saved)
    {
        return saved.stream().map(link -> name(viewer, link.to(), link.title())).filter(name -> called(viewer, name).or(() -> accepted(viewer, name).map(Item::name)).isPresent())
                .distinct().collect(toImmutableList());
    }

    /** What a name of a pull or merge request says; empty for any other name. */
    public Optional<AgendaRefs.Numbered> request(Viewer viewer, String asked)
    {
        return hosted.request(viewer, asked.strip());
    }

    /** A repository on the task's own host, to be asked through its workspace's account. It throws, for {@link #reason}, when the task may not read there. */
    public HostingTarget target(Viewer viewer, String path)
    {
        return hosted.target(reaching(viewer), path, path);
    }

    /** Why something could not be read, in words that are safe to show. */
    public static String reason(RuntimeException failure)
    {
        return ItemUnavailableException.reason(failure);
    }

    /** Saved things by their usual names or refs, each in one line, as far as the task may know of them. */
    public List<String> lines(Viewer viewer, List<String> names, int limit)
    {
        return names.stream().flatMap(name -> line(viewer, name).stream()).map(ItemText::line).distinct().limit(limit).collect(toImmutableList());
    }

    /**
     * Who opens a name, and its usual form.
     *
     * @throws ItemUnavailableException when the name does not say which thing is meant
     */
    private Optional<Found> find(Viewer viewer, String asked)
    {
        return readers.stream().flatMap(reader -> reader.name(viewer, asked).map(name -> new Found(reader, name)).stream()).findFirst();
    }

    /**
     * The thing as it reads now, or as it was read a moment ago.
     *
     * @throws ItemUnavailableException with the reason when the task cannot read it now
     */
    private Kept item(Viewer viewer, String asked, boolean again)
    {
        // Before anything kept from a moment ago, so that a changed limit holds from the next read.
        limit(viewer, asked).ifPresent(ItemUnavailableException::refuse);
        try {
            Found found = find(viewer, asked).orElseThrow(() -> new ItemUnavailableException(UNKNOWN));
            if (viewer.local()) {
                return new Kept(found.reader().read(viewer, found.name()), clock.instant());
            }
            Key key = new Key(viewer.task().id(), viewer.attended(), found.name());
            Optional<Kept> kept = Optional.ofNullable(again ? null : recent.getIfPresent(key));
            if (kept.isPresent()) {
                return new Kept(kept.orElseThrow().item().again(), kept.orElseThrow().at());
            }
            Kept read = new Kept(found.reader().read(viewer, found.name()), clock.instant());
            recent.put(key, read);
            return read;
        }
        catch (ItemUnavailableException unavailable) {
            // A task never loses its assignment, whatever became of the sign-in or the copy.
            return accepted(viewer, asked).map(item -> new Kept(item.failed(unavailable.getMessage()), clock.instant())).orElseThrow(() -> unavailable);
        }
    }

    private Optional<Item> accepted(Viewer viewer, String asked)
    {
        return readers.stream().flatMap(reader -> reader.accepted(viewer, asked).stream()).findFirst();
    }

    private String file(Viewer viewer, Item item, String id, int offset)
    {
        Key key = new Key(viewer.task().id(), viewer.attended(), item.name() + " " + id);
        String text = files.getIfPresent(key);
        if (text == null) {
            try {
                text = find(viewer, item.name()).orElseThrow(() -> new ItemUnavailableException(UNKNOWN)).reader().file(viewer, item, id);
            }
            catch (RuntimeException failure) {
                // What Shifting itself refuses says how to go on. An address may hold a key.
                return "File " + id + " could not be read: " + (failure instanceof IllegalArgumentException refused && !refused.getMessage().contains("://") ? refused.getMessage()
                        : ItemUnavailableException.reason(failure));
            }
            files.put(key, text);
        }
        return page("File " + id, text, offset);
    }

    /** What stands before the text: who wrote it, what else there is, and the first links of each kind. */
    private String head(Viewer viewer, Item item, Links linked)
    {
        String more = Stream.of(count(item.comments(), "comments"), count(item.files(), "files"), count(linked.shown(), "links")).filter(line -> !line.isEmpty())
                .collect(joining(" · "));
        ListMultimap<String, Item.Link> kinds = Multimaps.index(linked.shown(), Item.Link::how);
        Stream<String> first = kinds.keySet().stream().map(how -> how + ": "
                + kinds.get(how).stream().limit(FEW).map(link -> ItemText.line(ref(viewer, link))).collect(joining("; "))
                + (kinds.get(how).size() > FEW ? "; and " + (kinds.get(how).size() - FEW) + " more" : ""));
        String head = Stream.of(item.facts().stream(), Stream.of(more), first).flatMap(each -> each).filter(line -> !line.isBlank()).collect(joining("\n"));
        return Stream.of(ellipsize(head, HEAD), left(linked)).filter(line -> !line.isEmpty()).map(line -> line + "\n").collect(joining());
    }

    private static String count(List<?> all, String what)
    {
        return all.isEmpty() ? "" : all.size() + " " + (all.size() == 1 ? what.substring(0, what.length() - 1) : what) + " with part=" + (what.equals("files") ? "file" : what);
    }

    private static String left(Links linked)
    {
        return left(linked.left());
    }

    /** That there are more links of which the task may not know; nothing when there are none. */
    static String left(int links)
    {
        return links == 0 ? "" : "Links left out because they may be private or belong to another repository: " + links;
    }

    private String list(Viewer viewer, Links linked, int offset)
    {
        List<Item.Link> all = linked.shown();
        if (all.isEmpty()) {
            return "It links to nothing that Shifting knows. " + left(linked);
        }
        checkArgument(offset < all.size(), "offset is past the last link");
        int end = Math.min(all.size(), offset + LINKS);
        return "Links " + (offset + 1) + "–" + end + " of " + all.size() + (end < all.size() ? ", more with offset=" + end : "") + ":\n"
                + all.subList(offset, end).stream().map(link -> link.how() + ": " + ItemText.line(ref(viewer, link)) + "\n").collect(joining()) + left(linked);
    }

    /** How a thing stands in a list: with its title and state, as just told or as saved, with why it is closed, or by its name alone. */
    WorkRef ref(Viewer viewer, Item.Link link)
    {
        String name = link.name();
        // The site of a private ticket is no more known in public than its title.
        String bare = name.contains("/browse/") ? name.substring(name.lastIndexOf('/') + 1) : name;
        return link.told().filter(_ -> limit(viewer, name).isEmpty()).or(() -> line(viewer, name)).orElseGet(() -> closed(viewer, name)
                .map(why -> new WorkRef(kind(viewer, name), bare, "", why, "", Optional.empty(), Optional.empty()))
                .orElseGet(() -> new WorkRef(kind(viewer, name), name, "", "", "", Optional.of(name).filter(address -> address.startsWith("https://")), Optional.empty())));
    }

    /** Its name, title and state; empty when the task may not know of it, or nothing is saved. */
    Optional<WorkRef> line(Viewer viewer, String asked)
    {
        return found(viewer, asked).filter(_ -> closed(viewer, asked).isEmpty()).flatMap(found -> found.reader().line(viewer, found.name()));
    }

    /** How many comments by others Shifting first read after one time and until another. Zero when the task may not open the thing. */
    int commentsReadBetween(Viewer viewer, String asked, Instant after, Instant until)
    {
        return found(viewer, asked).filter(_ -> closed(viewer, asked).isEmpty()).map(found -> found.reader().commentsReadBetween(viewer, found.name(), after, until)).orElse(0);
    }

    Optional<String> closed(Viewer viewer, String asked)
    {
        return limit(viewer, asked).or(() -> found(viewer, asked).flatMap(found -> found.reader().closed(viewer, found.name())));
    }

    /** Why the user keeps it out of the task's repository; empty when they do not. */
    private Optional<String> limit(Viewer viewer, String asked)
    {
        return found(viewer, asked).flatMap(found -> found.reader().limit(viewer, found.name()));
    }

    private Optional<Found> found(Viewer viewer, String asked)
    {
        try {
            return find(viewer, asked);
        }
        catch (ItemUnavailableException unclear) {
            return Optional.empty();
        }
    }

    /**
     * What came before it, who made it, what its service says, what was made from it, what a task's agent opened, what its text and its comments
     * name, what else names it, and who else read it. A thing the task may not know of is left out, unless what the agent reads names it anyway.
     */
    private Links links(Viewer viewer, Item item, boolean own)
    {
        boolean request = WorkLink.repositoryId(item.key()).isPresent();
        List<WorkLink> pointing = links.to(item.key());
        // A start from its page is as good as one from its card. What came from a pull request or a task is another round of work.
        Set<String> tasks = request || OWN.contains(AgendaRefs.kind(item.name())) ? item.tasks()
                : Stream.concat(item.tasks().stream(), pointing.stream().filter(link -> link.kind() == CAME_FROM).flatMap(link -> WorkLink.taskId(link.from()).stream()))
                        .collect(toImmutableSet());
        // What a pull request came from is what its tasks came from. A task knows its own start, also one in another repository.
        Stream<Item.Link> before = Stream.concat(Stream.of(item.key()), request ? item.tasks().stream().map(WorkLink::task) : Stream.of())
                .flatMap(key -> origins.of(key, Optional.of(item.key())).stream()).filter(link -> own || link.workspaceId().equals(viewer.workspaceId()))
                .filter(link -> !item.tasks().contains(WorkLink.taskId(link.to()).orElse(""))).map(link -> new Item.Link(CAME, name(viewer, link.to(), link.title())));
        Stream<Item.Link> maker = origins.madeIn(item.key()).stream().map(link -> new Item.Link(MADE_IN, name(viewer, link.to(), link.title())));
        Stream<Item.Link> by = tasks.stream().map(task -> new Item.Link(WORKED, AgendaRefs.task(task)));
        List<WorkLink> saved = links.from(item.key());
        Stream<Item.Link> made = saved.stream().filter(link -> link.kind() == WORKS_ON).map(link -> new Item.Link(REQUESTS, name(viewer, link.to(), link.title())));
        Stream<Item.Link> opened = Stream.of(NAMED, READ).flatMap(kind -> saved.stream().filter(link -> link.kind() == kind))
                .map(link -> new Item.Link(link.kind() == READ ? OPENED : "The user named", name(viewer, link.to(), link.title())));
        Stream<Item.Link> after = Stream.of(CAME_FROM, NAMED).flatMap(kind -> pointing.stream().filter(link -> link.kind() == kind))
                .filter(link -> !tasks.contains(WorkLink.taskId(link.from()).orElse("")))
                .map(link -> new Item.Link(link.kind() == NAMED ? NAMED_IN : WENT_ON, name(viewer, link.from(), "")));
        // A repair reads as well, and so do tasks of other repositories. None of them opens here.
        Stream<Item.Link> readIn = pointing.reversed().stream().filter(link -> link.kind() == READ)
                .map(link -> new Item.Link(READ_IN, name(viewer, link.from(), ""))).filter(link -> found(viewer, link.name()).isPresent()).limit(READERS);
        List<String> text = names(viewer, String.join("\n", item.ref().title(), String.join("\n", item.facts()), item.text()), item.home());
        List<String> comments = names(viewer, String.join("\n", item.comments()), item.home());
        // Neither the thing itself nor the task that asks is news.
        Set<String> seen = Sets.newHashSet(same(item.name()), same(AgendaRefs.task(viewer.task().id().toString())));
        List<Item.Link> ways = Stream.of(before, maker, by, made, item.links().stream(), naming(viewer, item), after, opened,
                        text.stream().map(name -> new Item.Link(TEXT_NAMES, name)), comments.stream().map(name -> new Item.Link(COMMENTS_NAME, name)), readIn)
                .flatMap(each -> each).map(link -> usual(viewer, link))
                .filter(link -> !link.name().isBlank() && !origins.deleted(link.name()) && !seen.contains(same(link.name()))).collect(toImmutableList());
        List<Item.Link> all = ways.stream().filter(link -> seen.add(same(link.name()))).collect(toImmutableList());
        // The task's own list opens nothing: it may have read a thing while everyone could.
        if (item.restricted() && !own) {
            // An agent's answer names what anybody told that agent, and work and tasks take an issue's title. What such a text names leads nowhere.
            boolean kept = OWN.contains(AgendaRefs.kind(item.name()));
            // Nor does what a card names in Slack itself, as with any thread there: strangers write in an open workspace, too.
            boolean slack = WorkLink.isSlack(item.key());
            // Two things can name each other, so not only the way that is shown counts.
            ways.stream().filter(link -> !kept || !link.how().equals(TEXT_NAMES) && !link.how().equals(COMMENTS_NAME)).filter(link -> !slack || !SlackMessages.isName(link.name()))
                    // Who names a thing or went on from it may have more to hide than the thing itself.
                    .filter(link -> !FROM_OUTSIDE.contains(link.how()))
                    .forEach(link -> reached.getUnchecked(viewer.task().id()).add(lower(link.name())));
        }
        Set<String> read = Stream.concat(text.stream(), comments.stream()).map(LookUp::same).collect(toImmutableSet());
        List<Item.Link> shown = all.stream().filter(link -> own || read.contains(same(link.name())) || !hidden(viewer, link))
                // What an answer names matters to it, also when its agent opened that.
                .map(link -> link.how().equals(OPENED) && read.contains(same(link.name())) ? new Item.Link(TEXT_NAMES, link.name(), link.told()) : link)
                .collect(toImmutableList());
        return new Links(shown, all.size() - shown.size());
    }

    /**
     * Anything the user keeps out of the repository, anything of Shifting's own that is not of it, anything only another account reads, and,
     * where everyone reads along, anything not known to be public or brought in.
     */
    private boolean hidden(Viewer viewer, Item.Link link)
    {
        boolean anyAccount = link.how().equals(NAMED_BY) || link.how().equals(NAMES_IT) || link.how().equals(WENT_ON);
        return limit(viewer, link.name()).isPresent()
                || (viewer.guarded() || anyAccount || OWN.contains(AgendaRefs.kind(link.name()))) && link.told().isEmpty() && line(viewer, link.name()).isEmpty()
                && found(viewer, link.name()).filter(found -> found.reader().isPublic(viewer, found.name())).isEmpty();
    }

    /** What is saved and names the thing, so that an agent that begins at the end of a chain finds its beginning, too. */
    private Stream<Item.Link> naming(Viewer viewer, Item item)
    {
        List<String> parts = parts(item);
        if (parts.isEmpty()) {
            return Stream.of();
        }
        // An address in a text is no name of a page, and it may go on to a place in that page.
        Pattern page = Pattern.compile(Pattern.quote(item.name()) + "(?![\\w/%-])");
        // Most texts that hold the parts hold them far from each other, and to tell every name in a text takes much longer than to see that.
        Pattern near = Pattern.compile(parts.stream().map(Pattern::quote).collect(joining("\\S{0,250}?")), Pattern.CASE_INSENSITIVE);
        Predicate<String> names = item.ref().kind().equals(WorkRef.PAGE) ? text -> page.matcher(text).find()
                : text -> near.matcher(text).find() && names(viewer, text, Optional.empty()).stream().map(LookUp::same).anyMatch(same(item.name())::equals);
        return readers.stream().flatMap(reader -> {
            try {
                return reader.naming(viewer, item, parts, names).stream();
            }
            catch (RuntimeException odd) {
                // It went through many other things that were saved, and one of them that cannot be read is no reason to keep this one shut.
                log.warn("What {} knows to name {} is not told", reader.getClass().getSimpleName(), item.key(), odd);
                return Stream.of();
            }
        });
    }

    /** What stands in every text that names it, whether by its name or by its address; empty for what nobody else names. */
    private static List<String> parts(Item item)
    {
        String name = item.name();
        return switch (item.ref().kind()) {
            case WorkRef.ISSUE, WorkRef.PULL_REQUEST -> {
                HostedItems.Named named = HostedItems.Named.of(name);
                yield ImmutableList.of(named.path(), Integer.toString(named.number()));
            }
            case WorkRef.TICKET -> ImmutableList.of(name.substring(name.lastIndexOf('/') + 1));
            // A link to an answer has the time of the thread's first message behind its own.
            case WorkRef.SLACK -> item.ref().address().flatMap(SlackAddress::of)
                    .map(thread -> ImmutableList.of("/archives/" + thread.channel() + "/", thread.ts().substring(0, thread.ts().indexOf('.')))).orElse(ImmutableList.of());
            case WorkRef.PAGE -> ImmutableList.of(name);
            default -> ImmutableList.of();
        };
    }

    private List<String> names(Viewer viewer, String text, Optional<String> home)
    {
        String visible = visible(text);
        return readers.stream().flatMap(reader -> reader.named(viewer, visible, home).stream()).collect(toImmutableList());
    }

    /** A pick's ref and the key are one ticket. So are an address on a page and what opens there, of which Shifting knows more than the page's words for it. */
    private Item.Link usual(Viewer viewer, Item.Link link)
    {
        if (AgendaRefs.kind(link.name()) == AgendaRefs.Kind.JIRA) {
            return new Item.Link(link.how(), called(viewer, link.name()).orElse(link.name()), link.told());
        }
        Optional<String> opens = link.told().filter(told -> told.kind().equals(WorkRef.LINK)).flatMap(_ -> called(viewer, link.name()));
        return opens.map(name -> new Item.Link(link.how(), name, line(viewer, name)
                .or(() -> link.told().map(words -> new WorkRef(kind(viewer, link.name()), name, words.title(), "", "", words.address(), Optional.empty()))))).orElse(link);
    }

    /** What a saved link's other thing is called: as it opens now, or as it was called then. */
    private String name(Viewer viewer, String key, String title)
    {
        Optional<HostingRepository> repository = WorkLink.repositoryId(key).flatMap(identities::findRepository);
        if (repository.isPresent()) {
            String path = repository.orElseThrow().fullPath();
            int number = WorkLink.pullRequestNumber(key).orElseThrow();
            HostingInstance host = identities.findInstance(repository.orElseThrow().instanceId()).orElseThrow();
            return host.webBaseUrl().equals(viewer.server().webBaseUrl()) ? HostedItems.name(viewer, path, true, number)
                    : host.provider().pullRequestUrl(host.webBaseUrl(), path, number).toString();
        }
        Optional<String> named = name(key, title);
        if (named.isEmpty()) {
            return quoted(title);
        }
        String name = named.orElseThrow();
        if ((WorkLink.isSlack(key) || key.startsWith("MAIL:")) && called(viewer, name).isEmpty()) {
            return quoted(title);
        }
        // A saved ticket goes by the key it has now.
        Optional<String> ticket = EpicSources.ticket(key).map(source -> AgendaRefs.jira(source.cloudId(), source.issueId()));
        try {
            return ticket.flatMap(ref -> find(viewer, ref)).or(() -> find(viewer, name)).map(Found::name).orElse(name);
        }
        catch (ItemUnavailableException unclear) {
            return name;
        }
    }

    /**
     * What a saved link's other thing is called without looking: Shifting's own, a Slack card and an email by its id, a page by its address, and
     * an issue, a ticket, a request or whatever was read in Slack as its title begins. Empty for one that nothing opens.
     */
    static Optional<String> name(String key, String title)
    {
        String kind = key.substring(0, key.indexOf(':') + 1);
        String id = key.substring(kind.length());
        return switch (kind) {
            case "TASK:" -> Optional.of(AgendaRefs.task(id));
            case "WORK:" -> Optional.of(AgendaRefs.work(id));
            case "EPIC:" -> Optional.of(AgendaRefs.epic(id));
            case "JIRA:", "ISSUE:", "PULL:" -> Optional.of(first(title));
            case "SLACK:" -> Optional.of(first(title)).filter(SlackMessages::isName).or(() -> Optional.of(id));
            case "MAIL:" -> Optional.of("mail:" + id);
            case "PAGE:" -> Optional.of(id).filter(address -> address.startsWith("http"));
            default -> Optional.empty();
        };
    }

    private static String first(String title)
    {
        return Splitter.on(' ').splitToList(title).getFirst();
    }

    private static String lower(String name)
    {
        return name.toLowerCase(Locale.ROOT);
    }

    /** By this a list knows one thing that has two names: a thread in Slack goes by its link, and by the card that was handed over. */
    static String same(String name)
    {
        return lower(SlackAddress.of(name).map(SlackAddress::card).orElse(name));
    }

    private static String page(String what, String text, int offset)
    {
        if (text.isBlank()) {
            return what + ": none.";
        }
        checkArgument(offset < text.length() && (offset == 0 || !Character.isLowSurrogate(text.charAt(offset))), "offset is not where a part begins");
        String shown = cut(text.substring(offset), PAGE);
        int end = offset + shown.length();
        return what + ", characters " + (offset + 1) + "–" + end + " of " + text.length() + (end < text.length() ? ", more with offset=" + end : "") + ":\n" + fenced(shown);
    }

    /** What OPEN shows of an item after its first lines. */
    public enum Part
    {
        TEXT,
        COMMENTS,
        LINKS,
        FILE,
    }
}
