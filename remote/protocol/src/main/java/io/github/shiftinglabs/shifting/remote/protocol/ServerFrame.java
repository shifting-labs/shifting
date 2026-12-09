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
import java.util.OptionalLong;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;

/**
 * One message between a device and a Shifting Remote server: a JSON text frame named by {@code type}. A device proves itself
 * with a signed hello before anything else; a Mac the server doesn't know yet sets up as its admin or asks to join, and waits
 * for the admin's answer. Envelopes carry what devices seal for each other, which the server passes on without opening.
 * {@code remote/protocol/examples} holds one of each, which the Swift side reads too.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ServerFrame.Challenge.class, name = "challenge"),
        @JsonSubTypes.Type(value = ServerFrame.Hello.class, name = "hello"),
        @JsonSubTypes.Type(value = ServerFrame.Setup.class, name = "setup"),
        @JsonSubTypes.Type(value = ServerFrame.Ask.class, name = "ask"),
        @JsonSubTypes.Type(value = ServerFrame.Request.class, name = "request"),
        @JsonSubTypes.Type(value = ServerFrame.Leave.class, name = "leave"),
        @JsonSubTypes.Type(value = ServerFrame.Roster.class, name = "roster"),
        @JsonSubTypes.Type(value = ServerFrame.Decide.class, name = "decide"),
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
        @JsonSubTypes.Type(value = ServerFrame.Offer.class, name = "offer"),
        @JsonSubTypes.Type(value = ServerFrame.Pair.class, name = "pair"),
        @JsonSubTypes.Type(value = ServerFrame.Offered.class, name = "offered"),
        @JsonSubTypes.Type(value = ServerFrame.Pairing.class, name = "pairing")})
public sealed interface ServerFrame
{
    int PROTOCOL = 1;
    int MAX_ENVELOPE_BYTES = 4 * 1024 * 1024;
    Pattern SETUP_CODE = Pattern.compile("[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}");
    Pattern REQUEST_CODE = Pattern.compile("[0-9]{6}");
    Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+");
    Pattern MAC_NAME = Pattern.compile("[^\\p{Cc}]{1,64}");
    Pattern FEATURE = Pattern.compile("[a-z0-9-]{1,40}");
    Pattern COLLAPSE = Pattern.compile("[A-Za-z0-9:._-]{1,64}");
    Pattern PUSH_TOPIC = Pattern.compile("[A-Za-z0-9.-]{1,155}");
    int MAX_PUSH_TOKEN_BYTES = 100;
    /** A pairing document's bytes at most: offers, exchanges, responses, claims and grants are a few hundred. */
    int MAX_PAIRING_BYTES = 16 * 1024;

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

    /** The admin's own Mac, once: the code from the server's setup line, the admin's email, this Mac's name and the key that signed the hello. */
    record Setup(String setupCode, String email, String name, byte[] publicKey, SignedPayload hello)
            implements ServerFrame
    {
        public Setup
        {
            checkArgument(setupCode != null && SETUP_CODE.matcher(setupCode).matches(), "Invalid setup code");
            checkMac(email, name);
            pairingKey(requireNonNull(publicKey, "publicKey is null"));
            requireNonNull(hello, "hello is null");
        }
    }

    /**
     * Any other Mac the server doesn't know: who asks, this Mac's name and the key that signed the hello. It waits on the same
     * connection for the admin's answer; {@code again} starts a new request where the last one was answered.
     */
    record Ask(String email, String name, byte[] publicKey, SignedPayload hello, boolean again)
            implements ServerFrame
    {
        public Ask
        {
            checkMac(email, name);
            pairingKey(requireNonNull(publicKey, "publicKey is null"));
            requireNonNull(hello, "hello is null");
        }
    }

    /** Server to an asking Mac: its request waits, with the code both sides show and its expiry, or how it was answered. */
    @JsonInclude(JsonInclude.Include.NON_ABSENT)
    record Request(State state, Optional<String> code, OptionalLong expiresAt)
            implements ServerFrame
    {
        public Request
        {
            requireNonNull(state, "state is null");
            requireNonNull(code, "code is null");
            requireNonNull(expiresAt, "expiresAt is null");
            boolean waiting = state == State.WAITING;
            checkArgument(code.isPresent() == waiting && expiresAt.isPresent() == waiting, "Only a waiting request has a code and an expiry");
            checkArgument(code.map(value -> REQUEST_CODE.matcher(value).matches()).orElse(true), "Invalid request code");
        }

        public static Request waiting(String code, long expiresAt)
        {
            return new Request(State.WAITING, Optional.of(code), OptionalLong.of(expiresAt));
        }

        public static Request answered(State state)
        {
            return new Request(state, Optional.empty(), OptionalLong.empty());
        }

        public enum State
        {
            @JsonProperty("waiting") WAITING,
            @JsonProperty("declined") DECLINED,
            @JsonProperty("expired") EXPIRED,
            @JsonProperty("removed") REMOVED
        }
    }

    /** Mac to server: stop asking, or leave the server. */
    record Leave()
            implements ServerFrame {}

    /** Server to the admin's Mac, on connecting and whenever it changes: the waiting requests and the Macs in. */
    record Roster(List<Pending> requests, List<Joined> members)
            implements ServerFrame
    {
        public Roster
        {
            requests = ImmutableList.copyOf(requests);
            members = ImmutableList.copyOf(members);
        }

        public record Pending(@JsonProperty("macID") UUID macId, String name, String email, String code, long askedAt, long expiresAt)
        {
            public Pending
            {
                requireNonNull(macId, "macId is null");
                checkMac(email, name);
                checkArgument(code != null && REQUEST_CODE.matcher(code).matches(), "Invalid request code");
            }
        }

        public record Joined(@JsonProperty("macID") UUID macId, String name, String email, long joinedAt, boolean admin)
        {
            public Joined
            {
                requireNonNull(macId, "macId is null");
                checkMac(email, name);
            }
        }
    }

    /** Admin's Mac to server: approve or decline a Mac's request, or remove a Mac. */
    record Decide(@JsonProperty("macID") UUID macId, Choice choice)
            implements ServerFrame
    {
        public Decide
        {
            requireNonNull(macId, "macId is null");
            requireNonNull(choice, "choice is null");
        }

        public enum Choice
        {
            @JsonProperty("approve") APPROVE,
            @JsonProperty("decline") DECLINE,
            @JsonProperty("remove") REMOVE
        }
    }

    /**
     * Mac or task host to server: a pairing offer that phones the server doesn't let in yet may pair with, until it expires. A
     * newer one replaces it, and the phones pairing with it hear the new one.
     */
    record Offer(byte[] document, long expiresAt)
            implements ServerFrame
    {
        public Offer
        {
            checkPairing(document);
        }
    }

    /**
     * A phone the server doesn't let in yet, to pair with one host: the host's ID, and the key that signed the hello. It may then
     * pass pairing documents to that host alone, while the host's offer is open.
     */
    record Pair(@JsonProperty("hostID") UUID hostId, byte[] publicKey, SignedPayload hello)
            implements ServerFrame
    {
        public Pair
        {
            requireNonNull(hostId, "hostId is null");
            pairingKey(requireNonNull(publicKey, "publicKey is null"));
            requireNonNull(hello, "hello is null");
        }
    }

    /** Server to a pairing phone: the host's offer as the host opened it, and again whenever the host replaces it. */
    record Offered(@JsonProperty("hostID") UUID hostId, byte[] document)
            implements ServerFrame
    {
        public Offered
        {
            requireNonNull(hostId, "hostId is null");
            checkPairing(document);
        }
    }

    /**
     * A pairing document between a host and a pairing phone, which the server passes on as it is. {@code deviceID} names the other
     * side: to the host, the phone it came from; from the host, the phone it goes to; to the phone, the host.
     */
    record Pairing(@JsonProperty("deviceID") UUID deviceId, byte[] document)
            implements ServerFrame
    {
        public Pairing
        {
            requireNonNull(deviceId, "deviceId is null");
            checkPairing(document);
        }
    }

    private static void checkPairing(byte[] document)
    {
        checkArgument(document != null && document.length > 0 && document.length <= MAX_PAIRING_BYTES, "Invalid pairing document");
    }

    /**
     * Server to device once its hello checks out: the server's run, the sealing-key notes of its own devices, the presence frame of
     * each of those devices as it stands, and whether it's the admin's Mac.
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
        BAD_FRAME(4400), BAD_HELLO(4401), NOT_ADMITTED(4403), CONNECTED_ELSEWHERE(4409), UPDATE_NEEDED(4426), TOO_MANY_REQUESTS(4429);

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

    /** An email of at most 254 characters with one @, and a Mac name of 1 to 64 characters with no control characters. */
    static void checkMac(String email, String name)
    {
        checkArgument(email != null && email.length() <= 254 && EMAIL.matcher(email).matches(), "Invalid email");
        checkArgument(name != null && !name.isBlank() && MAC_NAME.matcher(name).matches(), "Invalid Mac name");
    }

    static List<String> checkFeatures(List<String> features)
    {
        List<String> checked = ImmutableList.copyOf(requireNonNull(features, "features is null"));
        checkArgument(checked.size() <= 16 && checked.stream().allMatch(feature -> FEATURE.matcher(feature).matches()), "Invalid features");
        return checked;
    }
}
