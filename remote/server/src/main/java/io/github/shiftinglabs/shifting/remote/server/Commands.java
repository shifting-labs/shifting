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
package io.github.shiftinglabs.shifting.remote.server;

import com.google.common.primitives.Ints;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.InviteCodes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invited;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteCodeEntity;
import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * {@code shifting-server setup [email]}, {@code invite <email>}, {@code invites}, {@code codes [how many]}, {@code people},
 * {@code remove <email or id>}, {@code suspend <email>} and {@code unsuspend <email>}, run beside the server against the same database.
 * An admin's Mac does the invites, the people and their removal in its settings.
 */
@Component
public class Commands
{
    private static final String USAGE = "Usage: shifting-server [setup [email] | invite <email> | invites | codes [how many] | people | " +
            "remove <email or device id> | suspend <email> | unsuspend <email>]";

    private final Devices devices;
    private final SetupLine setupLine;

    public Commands(Devices devices, SetupLine setupLine)
    {
        this.devices = requireNonNull(devices, "devices is null");
        this.setupLine = requireNonNull(setupLine, "setupLine is null");
    }

    /** Runs one command and returns its exit status. */
    public int run(String[] arguments, PrintStream out)
    {
        Optional<String> email = arguments.length == 2 ? Optional.of(arguments[1]).filter(ServerFrame::isEmail) : Optional.empty();
        switch (arguments[0]) {
            case "setup" -> {
                if (arguments.length == 1) {
                    // A new line for the admin's email from the settings; the one before stops working.
                    out.println(setupLine.line(devices.setupCode()));
                    return 0;
                }
                if (email.isEmpty()) {
                    out.println("Usage: shifting-server setup [email]");
                    return 2;
                }
                // An admin who lost every device starts their account again from a new line.
                Optional<String> code = devices.setupCodeFor(email.get());
                if (code.isEmpty()) {
                    out.println(email.get() + " has an account and isn't an admin; an admin removes their devices and invites them again");
                    return 1;
                }
                out.println(setupLine.line(code.get()));
                out.println("Opening it starts " + email.get() + "'s account again with that device alone.");
                return 0;
            }
            case "invite" -> {
                if (email.isEmpty()) {
                    out.println("Usage: shifting-server invite <email>");
                    return 2;
                }
                Optional<Invited> invited = devices.invite(Optional.empty(), email.get(), Optional.empty());
                if (invited.isEmpty()) {
                    out.println(email.get() + " already has devices here; they add another by asking from it");
                    return 1;
                }
                out.println(setupLine.invite(invited.get().code()));
                out.println("Works once, for 7 days, for " + invited.get().email() + ". Send it however you like.");
                return 0;
            }
            case "invites" -> {
                for (People.Invite invite : devices.people().invites()) {
                    out.println(invite.email() + "  " + (invite.usedAt().isPresent()
                            ? "used " + Instant.ofEpochMilli(invite.usedAt().getAsLong())
                            : "open until " + Instant.ofEpochMilli(invite.expiresAt())));
                }
                return 0;
            }
            case "codes" -> {
                if (arguments.length == 1) {
                    for (InviteCodeEntity code : devices.inviteCodes()) {
                        out.println(setupLine.inviteCode(code.getCode()) + "  " + code.getUsedBy()
                                .map(user -> "used by " + user + " " + Instant.ofEpochMilli(code.getUsedAt().orElseThrow())).orElse("open"));
                    }
                    return 0;
                }
                Optional<Integer> count = Optional.ofNullable(Ints.tryParse(arguments[1])).filter(asked -> asked > 0 && asked <= InviteCodes.MOST);
                if (arguments.length != 2 || count.isEmpty()) {
                    out.println("Usage: shifting-server codes [how many new ones, " + InviteCodes.MOST + " at most]");
                    return 2;
                }
                devices.makeInviteCodes(count.get(), Optional.empty()).forEach(code -> out.println(setupLine.inviteCode(code)));
                out.println("Each makes one new account, once, while SHIFTING_SERVER_SIGNUP is code.");
                return 0;
            }
            case "people" -> {
                devices.describe().forEach(out::println);
                return 0;
            }
            case "remove" -> {
                String target = arguments.length == 2 ? arguments[1] : "";
                Optional<UUID> device = deviceId(target);
                boolean removed;
                if (device.isPresent()) {
                    removed = devices.remove(device.get());
                }
                else if (email.isPresent()) {
                    removed = devices.removePerson(email.get()).isPresent();
                }
                else {
                    out.println("Usage: shifting-server remove <email, or a device id from shifting-server people>");
                    return 2;
                }
                out.println(removed ? "Removed " + target : "Nothing removed: no " + target + " here, or it's the last admin");
                return removed ? 0 : 1;
            }
            case "suspend" -> {
                if (email.isEmpty()) {
                    out.println("Usage: shifting-server suspend <email>");
                    return 2;
                }
                boolean suspended = devices.suspend(email.get());
                out.println(suspended ? "Suspended " + email.get() + ": their devices are cut off, and they can't sign in"
                        : "Nobody suspended: no " + email.get() + " here, or they're an admin");
                return suspended ? 0 : 1;
            }
            case "unsuspend" -> {
                if (email.isEmpty()) {
                    out.println("Usage: shifting-server unsuspend <email>");
                    return 2;
                }
                boolean back = devices.unsuspend(email.get());
                out.println(back ? "Unsuspended " + email.get() + ": they can sign in again. Their Macs connect once they choose Try again in Settings, " +
                        "their iPhones when Shifting is next opened." : "No " + email.get() + " here");
                return back ? 0 : 1;
            }
            default -> {
                out.println(USAGE);
                return 2;
            }
        }
    }

    private static Optional<UUID> deviceId(String value)
    {
        try {
            return Optional.of(UUID.fromString(value));
        }
        catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }
}
