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
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;

/**
 * One message between a device and a Shifting Remote server: a JSON text frame named by {@code type}. A device proves itself
 * with a signed hello before anything else. One the server doesn't know yet joins with a code, from the setup line or an
 * admin's invite, or asks to join its person's account and waits until one of that account's devices approves it. Envelopes
 * carry what devices seal for each other, which the server passes on without opening. {@code remote/protocol/examples} holds
 * one of each, which the Swift side reads too.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ServerFrame.Challenge.class, name = "challenge"),
        @JsonSubTypes.Type(value = ServerFrame.Hello.class, name = "hello"),
        @JsonSubTypes.Type(value = ServerFrame.Check.class, name = "check"),
        @JsonSubTypes.Type(value = ServerFrame.Invitation.class, name = "invitation"),
        @JsonSubTypes.Type(value = ServerFrame.Join.class, name = "join"),
        @JsonSubTypes.Type(value = ServerFrame.Ask.class, name = "ask"),
        @JsonSubTypes.Type(value = ServerFrame.Request.class, name = "request"),
        @JsonSubTypes.Type(value = ServerFrame.StartOver.class, name = "startOver"),
        @JsonSubTypes.Type(value = ServerFrame.Leave.class, name = "leave"),
        @JsonSubTypes.Type(value = ServerFrame.DeleteAccount.class, name = "deleteAccount"),
        @JsonSubTypes.Type(value = ServerFrame.AccountDeleted.class, name = "accountDeleted"),
        @JsonSubTypes.Type(value = ServerFrame.Exchange.class, name = "exchange"),
        @JsonSubTypes.Type(value = ServerFrame.Account.class, name = "account"),
        @JsonSubTypes.Type(value = ServerFrame.Decide.class, name = "decide"),
        @JsonSubTypes.Type(value = ServerFrame.People.class, name = "people"),
        @JsonSubTypes.Type(value = ServerFrame.Manage.class, name = "manage"),
        @JsonSubTypes.Type(value = ServerFrame.Invited.class, name = "invited"),
        @JsonSubTypes.Type(value = ServerFrame.InviteCodes.class, name = "inviteCodes"),
        @JsonSubTypes.Type(value = ServerFrame.ConnectGitHub.class, name = "connectGitHub"),
        @JsonSubTypes.Type(value = ServerFrame.GitHubConnected.class, name = "gitHubConnected"),
        @JsonSubTypes.Type(value = ServerFrame.Welcome.class, name = "welcome"),
        @JsonSubTypes.Type(value = ServerFrame.Member.class, name = "member"),
        @JsonSubTypes.Type(value = ServerFrame.Revoke.class, name = "revoke"),
        @JsonSubTypes.Type(value = ServerFrame.Key.class, name = "key"),
        @JsonSubTypes.Type(value = ServerFrame.Envelope.class, name = "envelope"),
        @JsonSubTypes.Type(value = ServerFrame.Received.class, name = "received"),
        @JsonSubTypes.Type(value = ServerFrame.Taken.class, name = "taken"),
        @JsonSubTypes.Type(value = ServerFrame.Delivered.class, name = "delivered"),
        @JsonSubTypes.Type(value = ServerFrame.CaughtUp.class, name = "caughtUp"),
        @JsonSubTypes.Type(value = ServerFrame.Full.class, name = "full"),
        @JsonSubTypes.Type(value = ServerFrame.Asleep.class, name = "asleep"),
        @JsonSubTypes.Type(value = ServerFrame.Presence.class, name = "presence"),
        @JsonSubTypes.Type(value = ServerFrame.PushToken.class, name = "pushToken"),
        @JsonSubTypes.Type(value = ServerFrame.Pushed.class, name = "pushed"),
        @JsonSubTypes.Type(value = ServerFrame.PushFailed.class, name = "pushFailed"),
        @JsonSubTypes.Type(value = ServerFrame.ActivityToken.class, name = "activityToken"),
        @JsonSubTypes.Type(value = ServerFrame.ActivityEnded.class, name = "activityEnded"),
        @JsonSubTypes.Type(value = ServerFrame.ActivityUpdate.class, name = "activityUpdate"),
        @JsonSubTypes.Type(value = ServerFrame.Chat.class, name = "chat")})
public sealed interface ServerFrame
{
    int PROTOCOL = 1;
    int MAX_ENVELOPE_BYTES = 4 * 1024 * 1024;
    /** An exchange's document at most: an approval's steps and a phone's grant are a few hundred bytes. */
    int MAX_EXCHANGE_BYTES = 16 * 1024;
    /** A setup line's or an invite's code. */
    Pattern JOIN_CODE = Pattern.compile("[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}");
    /** 32 bytes in base64url. */
    Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{43}");
    Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+");
    Pattern DEVICE_NAME = Pattern.compile("[^\\p{Cc}\\p{Cs}]{1,64}");
    Pattern FEATURE = Pattern.compile("[a-z0-9-]{1,40}");
    Pattern COLLAPSE = Pattern.compile("[A-Za-z0-9:._-]{1,64}");
    Pattern PUSH_TOPIC = Pattern.compile("[A-Za-z0-9.-]{1,155}");
    int MAX_PUSH_TOKEN_BYTES = 100;

    /** Server to device, first: sign this 32-byte nonce in a hello within 5 seconds. */
    record Challenge(byte[] nonce)
            implements ServerFrame
    {
        public Challenge
        {
            checkArgument(nonce != null && nonce.length == 32, "A challenge nonce is 32 bytes");
        }
    }

    /** Device to server: a {@link ServerHello} signed with the device's pairing key. */
    record Hello(SignedPayload signed)
            implements ServerFrame
    {
        public Hello
        {
            requireNonNull(signed, "signed is null");
        }
    }

    /** A device the server doesn't know, instead of a hello: what a setup line's or an invite's code is for, without using it up. */
    record Check(String code)
            implements ServerFrame
    {
        public Check
        {
            checkCode(code);
        }
    }

    /**
     * Server to a checking device, before it closes: whose account the code makes, whether that's an admin's, who invited them,
     * when an invite or a sign-in's code ends, and who the invite or the sign-in says they are on GitHub; a setup line has no inviter
     * and doesn't end. {@code nextDevice} when a sign-in's email has an account with devices already: the device asks one of them to let it in
     * instead of joining with the code.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Invitation(String email, boolean admin, Optional<String> invitedBy, OptionalLong expiresAt, Optional<GitHubUser> github, boolean nextDevice)
            implements ServerFrame
    {
        public Invitation
        {
            checkEmail(email);
            requireNonNull(invitedBy, "invitedBy is null");
            invitedBy.ifPresent(ServerFrame::checkEmail);
            requireNonNull(expiresAt, "expiresAt is null");
            requireNonNull(github, "github is null");
        }
    }

    /**
     * A device that joins with a code, which it uses up: the setup line's makes the admin's account, or starts it again with this
     * device alone; an invite's makes the invited person's. It comes in as its account's first device, a Mac or a client, with its
     * name and the key that signed the hello.
     */
    record Join(String code, String name, Account.Device.Kind kind, byte[] publicKey, SignedPayload hello)
            implements ServerFrame
    {
        public Join
        {
            checkCode(code);
            checkName(name);
            checkArgument(requireNonNull(kind, "kind is null") != Account.Device.Kind.PHONE, "A phone joins by its Mac's note");
            pairingKey(requireNonNull(publicKey, "publicKey is null"));
            requireNonNull(hello, "hello is null");
        }
    }

    /**
     * A person's next device, a Mac, a task host or a client: the email of the account it asks to join, its name and the key that
     * signed the hello. It waits on the same connection until a device of that account approves it; {@code again} starts a new
     * request where the last one was answered. Where anyone may sign up, a new request needs the code of a sign-in with that email.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Ask(String email, String name, Account.Device.Kind kind, byte[] publicKey, SignedPayload hello, boolean again, Optional<String> code)
            implements ServerFrame
    {
        public Ask
        {
            checkEmail(email);
            checkName(name);
            checkArgument(requireNonNull(kind, "kind is null") != Account.Device.Kind.PHONE, "A phone joins by its Mac's note");
            pairingKey(requireNonNull(publicKey, "publicKey is null"));
            requireNonNull(hello, "hello is null");
            requireNonNull(code, "code is null");
            code.ifPresent(ServerFrame::checkCode);
        }
    }

    /**
     * Server to an asking device: its request waits until its expiry, or how it was answered. While it waits, where its person signed
     * in with the account's email to ask, {@code devices} names the account's devices: any of them can let it in, or it may
     * {@link StartOver} without them. {@code declinedBy} names the one that turned it down.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Request(State state, OptionalLong expiresAt, Optional<List<String>> devices, Optional<String> declinedBy)
            implements ServerFrame
    {
        public Request
        {
            requireNonNull(state, "state is null");
            requireNonNull(expiresAt, "expiresAt is null");
            checkArgument(expiresAt.isPresent() == (state == State.WAITING), "Only a waiting request has an expiry");
            devices = devices.map(ImmutableList::copyOf);
            devices.ifPresent(names -> names.forEach(ServerFrame::checkName));
            checkArgument(devices.isEmpty() || state == State.WAITING, "Only a waiting request names the account's devices");
            declinedBy.ifPresent(ServerFrame::checkName);
            checkArgument(declinedBy.isEmpty() || state == State.DECLINED, "Only a declined request names who declined it");
        }

        public static Request waiting(long expiresAt, Optional<List<String>> devices)
        {
            return new Request(State.WAITING, OptionalLong.of(expiresAt), devices, Optional.empty());
        }

        public static Request declined(Optional<String> by)
        {
            return new Request(State.DECLINED, OptionalLong.empty(), Optional.empty(), by);
        }

        public static Request answered(State state)
        {
            return new Request(state, OptionalLong.empty(), Optional.empty(), Optional.empty());
        }

        public enum State
        {
            @JsonProperty("waiting") WAITING,
            @JsonProperty("declined") DECLINED,
            @JsonProperty("expired") EXPIRED,
            @JsonProperty("removed") REMOVED
        }
    }

    /**
     * Device to server while its request waits and names the account's devices: they all leave the account, which goes on with this
     * device alone. For someone who lost every device they had.
     */
    record StartOver()
            implements ServerFrame {}

    /** Device to server: stop asking, or leave its account. */
    record Leave()
            implements ServerFrame {}

    /** Mac to server: delete its person's account with everything kept about them. Every device of theirs is cut off. */
    record DeleteAccount()
            implements ServerFrame {}

    /** Server to the Mac that asked, just before it closes: the account is gone. The last admin's stays, and gets no answer. */
    record AccountDeleted()
            implements ServerFrame {}

    /**
     * Between a device asking to join an account and one of that account's devices, or between two devices of one account: a
     * document the server passes on as it is. {@code deviceID} names the other side: to the server, where it goes; from it, where
     * it came from.
     */
    record Exchange(@JsonProperty("deviceID") UUID deviceId, byte[] document)
            implements ServerFrame
    {
        public Exchange
        {
            requireNonNull(deviceId, "deviceId is null");
            checkArgument(document != null && document.length > 0 && document.length <= MAX_EXCHANGE_BYTES, "Invalid exchange document");
        }
    }

    /**
     * Server to each device of an account, on connecting and whenever it changes: the account's email, who its person is on GitHub, and
     * whether it's an admin's, its first device, the devices asking to join it, its devices, the signed entries that let them in,
     * approvals and the notes that let phones in, the devices removed from it and when, in the same order, and where anyone may sign up,
     * how many devices it can have at most. A Mac ends its pairing with a removed phone, unless that's newer. {@code invitedBy} is whose
     * invite code made the account, until the two meet in chat. {@code connectsGitHub} for someone signed in with Google while nobody has
     * said who they are on GitHub: GitHub can, on the server's page.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Account(
            String email,
            Optional<GitHubUser> github,
            boolean admin,
            @JsonProperty("rootID") UUID rootId,
            List<Waiting> waiting,
            List<Device> devices,
            List<SignedPayload> entries,
            List<UUID> removed,
            List<Long> removedAt,
            OptionalInt mostDevices,
            Optional<GitHubUser> invitedBy,
            boolean connectsGitHub)
            implements ServerFrame
    {
        public Account
        {
            checkEmail(email);
            requireNonNull(github, "github is null");
            requireNonNull(rootId, "rootId is null");
            waiting = ImmutableList.copyOf(waiting);
            devices = ImmutableList.copyOf(devices);
            entries = ImmutableList.copyOf(entries);
            removed = ImmutableList.copyOf(removed);
            removedAt = ImmutableList.copyOf(removedAt);
            requireNonNull(mostDevices, "mostDevices is null");
            requireNonNull(invitedBy, "invitedBy is null");
            checkArgument(github.isEmpty() || !connectsGitHub, "This person has a GitHub user already");
            checkArgument(waiting.size() <= 16 && devices.size() <= 64 && entries.size() <= 128 && removed.size() <= 64, "Too many devices");
            checkArgument(removedAt.size() == removed.size(), "Each removed device has its time");
        }

        /** A device asking to join, the key it asked with, and the address it asked from. */
        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Waiting(@JsonProperty("deviceID") UUID deviceId, String name, Device.Kind kind, byte[] publicKey, long askedAt, long expiresAt,
                Optional<String> address)
        {
            public Waiting
            {
                requireNonNull(deviceId, "deviceId is null");
                checkName(name);
                requireNonNull(kind, "kind is null");
                pairingKey(requireNonNull(publicKey, "publicKey is null"));
                requireNonNull(address, "address is null");
            }
        }

        public record Device(@JsonProperty("deviceID") UUID deviceId, String name, Kind kind, long joinedAt)
        {
            public Device
            {
                requireNonNull(deviceId, "deviceId is null");
                checkName(name);
                requireNonNull(kind, "kind is null");
            }

            /**
             * A Mac or a task host, which run work; a client, which uses a task host's; or a phone, which a Mac's or a host's note
             * lets in.
             */
            public enum Kind
            {
                @JsonProperty("mac") MAC,
                @JsonProperty("host") HOST,
                @JsonProperty("client") CLIENT,
                @JsonProperty("phone") PHONE
            }
        }
    }

    /**
     * Device to server: approve a device asking to join its account, with the {@link AccountEntry} that lets it in, or decline it;
     * or remove one of its account's devices. An admin may remove anyone's.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Decide(@JsonProperty("deviceID") UUID deviceId, Choice choice, Optional<SignedPayload> entry)
            implements ServerFrame
    {
        public Decide
        {
            requireNonNull(deviceId, "deviceId is null");
            requireNonNull(choice, "choice is null");
            requireNonNull(entry, "entry is null");
            checkArgument(entry.isPresent() == (choice == Choice.APPROVE), "Only an approval carries an entry");
        }

        public enum Choice
        {
            @JsonProperty("approve") APPROVE,
            @JsonProperty("decline") DECLINE,
            @JsonProperty("remove") REMOVE
        }
    }

    /**
     * Server to an admin's devices, on connecting and whenever it changes: those with an account here, and the invites, of each the
     * newest {@link #MOST}; how many people have an account in all; and the invite codes, where a new account takes one.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record People(List<Person> people, List<Invite> invites, int total, Optional<Codes> codes)
            implements ServerFrame
    {
        public static final int MOST = 256;

        public People
        {
            people = ImmutableList.copyOf(people);
            invites = ImmutableList.copyOf(invites);
            checkArgument(people.size() <= MOST && invites.size() <= MOST, "Too many people");
            checkArgument(total >= people.size(), "Fewer people in all than there are");
            requireNonNull(codes, "codes is null");
        }

        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Person(String email, Optional<GitHubUser> github, boolean admin, long joinedAt, List<Account.Device> devices)
        {
            public Person
            {
                checkEmail(email);
                requireNonNull(github, "github is null");
                devices = ImmutableList.copyOf(devices);
            }
        }

        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Invite(String email, Optional<GitHubUser> github, long madeAt, long expiresAt, OptionalLong usedAt)
        {
            public Invite
            {
                checkEmail(email);
                requireNonNull(github, "github is null");
                requireNonNull(usedAt, "usedAt is null");
            }
        }

        /** How many invite codes nobody has used and how many made an account, and of each the newest {@link #MOST}, the unused first. */
        public record Codes(int left, int used, List<Code> newest)
        {
            public Codes
            {
                newest = ImmutableList.copyOf(newest);
                checkArgument(newest.size() <= 2 * MOST && newest.size() <= left + used, "Too many codes");
            }
        }

        /**
         * An invite code, the admin who made it, when one last copied it to give it to someone, and, once used, whose account it made and
         * when. {@code friend} is that person, once they and whoever made it have met in chat.
         */
        @JsonInclude(JsonInclude.Include.NON_ABSENT)
        public record Code(String code, Optional<String> madeBy, OptionalLong copiedAt, Optional<String> usedBy, OptionalLong usedAt, Optional<GitHubUser> friend)
        {
            public Code
            {
                checkCode(code);
                requireNonNull(madeBy, "madeBy is null");
                madeBy.ifPresent(ServerFrame::checkEmail);
                requireNonNull(copiedAt, "copiedAt is null");
                requireNonNull(usedBy, "usedBy is null");
                usedBy.ifPresent(ServerFrame::checkEmail);
                requireNonNull(usedAt, "usedAt is null");
                requireNonNull(friend, "friend is null");
            }
        }
    }

    /**
     * An admin's device to server: invite someone, naming who they are on GitHub, or cancel their invite; say who someone with an
     * account is on GitHub; make them an admin or a member; or remove them and their devices.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Manage(Action action, String email, Optional<GitHubUser> github)
            implements ServerFrame
    {
        public Manage
        {
            requireNonNull(action, "action is null");
            checkEmail(email);
            requireNonNull(github, "github is null");
            checkArgument(action == Action.GITHUB ? github.isPresent() : github.isEmpty() || action == Action.INVITE, "Only an invite or a GitHub change names a GitHub user");
        }

        public Manage(Action action, String email)
        {
            this(action, email, Optional.empty());
        }

        public enum Action
        {
            @JsonProperty("invite") INVITE,
            @JsonProperty("uninvite") UNINVITE,
            @JsonProperty("github") GITHUB,
            @JsonProperty("admin") ADMIN,
            @JsonProperty("member") MEMBER,
            @JsonProperty("remove") REMOVE
        }
    }

    /** Server to the admin's device that invited someone, once: the invite's code; the server keeps only its hash. */
    record Invited(String email, String code, long expiresAt)
            implements ServerFrame
    {
        public Invited
        {
            checkEmail(email);
            checkCode(code);
        }
    }

    /** An admin's device to server, where a new account takes an invite code: make some, say it copied one, or delete one nobody has used. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record InviteCodes(Action action, OptionalInt count, Optional<String> code)
            implements ServerFrame
    {
        /** Made at once. */
        public static final int MOST = 50;

        public InviteCodes
        {
            requireNonNull(action, "action is null");
            checkArgument(count.isPresent() == (action == Action.MAKE) && code.isPresent() == (action != Action.MAKE),
                    "Only making codes says how many, and anything else names one");
            count.ifPresent(InviteCodes::checkCount);
            code.ifPresent(ServerFrame::checkCode);
        }

        public static void checkCount(int count)
        {
            checkArgument(count > 0 && count <= MOST, "Between 1 and %s codes are made at once", MOST);
        }

        public enum Action
        {
            @JsonProperty("make") MAKE,
            @JsonProperty("copied") COPIED,
            @JsonProperty("delete") DELETE
        }
    }

    /**
     * Mac to server: its person is whom GitHub just said they are, on the page this Mac opened. The page handed it the {@code code}; the
     * {@code secret}, which the page's address had only the SHA-256 of, says that this Mac asked.
     */
    record ConnectGitHub(String code, String secret)
            implements ServerFrame
    {
        public ConnectGitHub
        {
            checkCode(code);
            checkArgument(secret != null && SECRET.matcher(secret).matches(), "Invalid secret");
        }
    }

    /**
     * Server to the Mac that asked: who its person is on GitHub from now on; or, {@code taken}, whom they can't be, as that one has an
     * account here already. Nobody when the code is over.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record GitHubConnected(Optional<GitHubUser> github, boolean taken)
            implements ServerFrame
    {
        public GitHubConnected
        {
            requireNonNull(github, "github is null");
            checkArgument(github.isPresent() || !taken, "Someone is taken");
        }
    }

    /**
     * Server to device once its hello checks out: the server's run, the sealing-key notes of its own devices, the presence frame of
     * each of those devices as it stands, and whether its account is an admin's.
     */
    record Welcome(int protocol, List<String> features, UUID run, List<SignedPayload> keys, List<Presence> peers, boolean admin)
            implements ServerFrame
    {
        public Welcome
        {
            checkArgument(protocol >= 1, "Invalid protocol version");
            features = checkFeatures(features);
            requireNonNull(run, "run is null");
            keys = ImmutableList.copyOf(keys);
            checkArgument(keys.size() <= 64, "Too many sealing keys");
            peers = ImmutableList.copyOf(peers);
            checkArgument(peers.size() <= 64, "Too many peers");
        }
    }

    /** Mac to server: a {@link ServerMember} note that lets one phone use the server. */
    record Member(SignedPayload signed)
            implements ServerFrame
    {
        public Member
        {
            requireNonNull(signed, "signed is null");
        }
    }

    /** Mac to server: a phone it no longer lets in. */
    record Revoke(@JsonProperty("phoneID") UUID phoneId)
            implements ServerFrame
    {
        public Revoke
        {
            requireNonNull(phoneId, "phoneId is null");
        }
    }

    /** Device to server, and server to the device's peers: a {@link SealingKey} note. */
    record Key(SignedPayload signed)
            implements ServerFrame
    {
        public Key
        {
            requireNonNull(signed, "signed is null");
        }
    }

    /**
     * What one device sealed for another; the server reads only this header. While it waits for its recipient, a newer envelope
     * from the same sender with the same {@code collapse} key replaces it, as a Mac's status does.
     */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Envelope(UUID id, UUID from, UUID to, long expiresAt, Wake wake, Optional<String> collapse, byte[] sealed)
            implements ServerFrame
    {
        public Envelope
        {
            requireNonNull(id, "id is null");
            requireNonNull(from, "from is null");
            requireNonNull(to, "to is null");
            checkArgument(expiresAt > 0, "Invalid envelope expiry");
            requireNonNull(wake, "wake is null");
            checkArgument(requireNonNull(collapse, "collapse is null").map(key -> COLLAPSE.matcher(key).matches()).orElse(true), "Invalid collapse key");
            checkArgument(sealed != null && sealed.length > 0 && sealed.length <= MAX_ENVELOPE_BYTES, "Invalid sealed envelope");
        }
    }

    /** Recipient to server: the envelope arrived. */
    record Received(UUID id)
            implements ServerFrame
    {
        public Received
        {
            requireNonNull(id, "id is null");
        }
    }

    /** Server to sender: it has the envelope. */
    record Taken(UUID id)
            implements ServerFrame
    {
        public Taken
        {
            requireNonNull(id, "id is null");
        }
    }

    /** Server to sender: the recipient confirmed the envelope. */
    record Delivered(UUID id)
            implements ServerFrame
    {
        public Delivered
        {
            requireNonNull(id, "id is null");
        }
    }

    /** Server to device, once what waited for it has come: envelopes after this are live. */
    record CaughtUp()
            implements ServerFrame {}

    /** Server to sender: what waits for the recipient is at its caps, so the server didn't take the envelope; the sender uses iCloud. */
    record Full(UUID id)
            implements ServerFrame
    {
        public Full
        {
            requireNonNull(id, "id is null");
        }
    }

    /** Mac to server, on the way to sleep, just before it closes its connection: its phones show it asleep rather than away. */
    record Asleep()
            implements ServerFrame {}

    /**
     * Server to device, whenever one of its peers connects, goes to sleep or goes away, with the time it did. A server that
     * restarted has every device away since it started.
     */
    record Presence(@JsonProperty("deviceID") UUID deviceId, State state, long since)
            implements ServerFrame
    {
        public Presence
        {
            requireNonNull(deviceId, "deviceId is null");
            requireNonNull(state, "state is null");
            checkArgument(since > 0, "Invalid presence time");
        }

        public enum State
        {
            @JsonProperty("connected") CONNECTED,
            @JsonProperty("asleep") ASLEEP,
            @JsonProperty("away") AWAY
        }
    }

    /**
     * Phone to server, after welcome and whenever iOS gives the phone a new one: how Apple reaches this phone's app. Kept a week, and
     * again each time the phone sends it.
     */
    record PushToken(byte[] token, String topic, Environment environment)
            implements ServerFrame
    {
        public PushToken
        {
            checkArgument(token != null && token.length > 0 && token.length <= MAX_PUSH_TOKEN_BYTES, "Invalid push token");
            checkArgument(topic != null && PUSH_TOPIC.matcher(topic).matches(), "Invalid push topic");
            requireNonNull(environment, "environment is null");
        }

        /** A development build reaches Apple's development push service; an App Store build, the production one. */
        public enum Environment
        {
            @JsonProperty("development") DEVELOPMENT,
            @JsonProperty("production") PRODUCTION
        }
    }

    /**
     * Phone to server, when iOS gives a Live Activity a push token and whenever it changes: how Apple reaches that one activity, which
     * the phone names with an ID of its own making. Kept until the activity ends, at most 12 hours, as long as iOS keeps one.
     */
    record ActivityToken(@JsonProperty("activityID") UUID activityId, byte[] token, String topic, PushToken.Environment environment)
            implements ServerFrame
    {
        public ActivityToken
        {
            requireNonNull(activityId, "activityId is null");
            checkArgument(token != null && token.length > 0 && token.length <= MAX_PUSH_TOKEN_BYTES, "Invalid activity token");
            checkArgument(topic != null && PUSH_TOPIC.matcher(topic).matches(), "Invalid push topic");
            requireNonNull(environment, "environment is null");
        }
    }

    /** Phone to server: the Live Activity ended, so its token goes. */
    record ActivityEnded(@JsonProperty("activityID") UUID activityId)
            implements ServerFrame
    {
        public ActivityEnded
        {
            requireNonNull(activityId, "activityId is null");
        }
    }

    /**
     * Mac to server: a Live Activity's new state, which the server pushes to its phone through Apple. Plain, so Apple can draw it: the
     * server sees an activity's phase, step count and start, never its task.
     */
    record ActivityUpdate(@JsonProperty("phoneID") UUID phoneId, @JsonProperty("activityID") UUID activityId, State state, Priority priority)
            implements ServerFrame
    {
        public ActivityUpdate
        {
            requireNonNull(phoneId, "phoneId is null");
            requireNonNull(activityId, "activityId is null");
            requireNonNull(state, "state is null");
            requireNonNull(priority, "priority is null");
        }

        /** What the activity shows, as Apple's {@code content-state}. */
        public record State(Phase phase, Optional<Integer> steps, long startedAt)
        {
            public State
            {
                requireNonNull(phase, "phase is null");
                requireNonNull(steps, "steps is null");
                checkArgument(steps.map(count -> count >= 0 && count <= 1_000_000).orElse(true), "Invalid step count");
                checkArgument(startedAt >= 0, "Invalid start");
            }
        }

        public enum Phase
        {
            @JsonProperty("working") WORKING,
            @JsonProperty("needsYou") NEEDS_YOU,
            @JsonProperty("done") DONE,
            @JsonProperty("failed") FAILED,
            @JsonProperty("stopped") STOPPED;

            /** Done, failed and stopped end the activity. */
            public boolean ends()
            {
                return this == DONE || this == FAILED || this == STOPPED;
            }
        }

        /** A phase change goes at high priority; a step count at low priority, which Apple spends no budget on. */
        public enum Priority
        {
            @JsonProperty("high") HIGH,
            @JsonProperty("low") LOW
        }
    }

    /**
     * Between a device whose hello lists the {@code chat} feature and the server: friends, requests and the rest of chat, which the
     * server reads and keeps, unlike envelopes.
     */
    record Chat(ChatFrame frame)
            implements ServerFrame
    {
        public Chat
        {
            requireNonNull(frame, "frame is null");
        }
    }

    /** Server to sender: Apple took the push for an alert envelope. */
    record Pushed(UUID id)
            implements ServerFrame
    {
        public Pushed
        {
            requireNonNull(id, "id is null");
        }
    }

    /** Server to sender: an alert envelope couldn't be pushed, so the sender uses iCloud. */
    record PushFailed(UUID id)
            implements ServerFrame
    {
        public PushFailed
        {
            requireNonNull(id, "id is null");
        }
    }

    /** An alert is pushed to the phone through Apple, open or closed, and not kept for later; anything else waits for its device. */
    enum Wake
    {
        @JsonProperty("none") NONE,
        @JsonProperty("alert") ALERT
    }

    /** Why the server closed a connection; after any but {@code BAD_FRAME}, a device doesn't reconnect by itself. */
    enum CloseCode
    {
        BAD_FRAME(4400), BAD_HELLO(4401), NOT_ADMITTED(4403), CONNECTED_ELSEWHERE(4409), SUSPENDED(4423), UPDATE_NEEDED(4426), TOO_MANY_REQUESTS(4429);

        private final int code;

        CloseCode(int code)
        {
            this.code = code;
        }

        public int code()
        {
            return code;
        }
    }

    /** An email of at most 254 characters with one @. */
    static boolean isEmail(String email)
    {
        return email != null && email.length() <= 254 && EMAIL.matcher(email).matches();
    }

    static void checkEmail(String email)
    {
        checkArgument(isEmail(email), "Invalid email");
    }

    static void checkCode(String code)
    {
        checkArgument(code != null && JOIN_CODE.matcher(code).matches(), "Invalid code");
    }

    /** A device's name: 1 to 64 characters with no control characters. */
    static void checkName(String name)
    {
        checkArgument(name != null && !name.isBlank() && DEVICE_NAME.matcher(name).matches(), "Invalid device name");
    }

    static List<String> checkFeatures(List<String> features)
    {
        List<String> checked = ImmutableList.copyOf(requireNonNull(features, "features is null"));
        checkArgument(checked.size() <= 16 && checked.stream().allMatch(feature -> FEATURE.matcher(feature).matches()), "Invalid features");
        return checked;
    }
}
