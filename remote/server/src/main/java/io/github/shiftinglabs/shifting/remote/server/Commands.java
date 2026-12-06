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

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Roster;
import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.REQUEST_CODE;
import static java.util.Objects.requireNonNull;

/**
 * {@code shifting-server setup}, {@code requests}, {@code approve <code>}, {@code decline <code>}, {@code devices} and
 * {@code remove <id>}, run beside the server against the same database. The admin's Mac does the same in its settings.
 */
@Component
public class Commands
{
    public static final Set<String> NAMES = ImmutableSet.of("setup", "requests", "approve", "decline", "devices", "remove");
    private static final String USAGE = "Usage: shifting-server [setup | requests | approve <code> | decline <code> | devices | remove <id>]";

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
        switch (arguments[0]) {
            case "setup" -> {
                // A new line for the admin's Mac; the one before stops working.
                out.println(setupLine.line(devices.setupCode()));
                return 0;
            }
            case "requests" -> {
                for (Roster.Pending request : devices.roster().requests()) {
                    out.println(request.code() + "  " + request.email() + "  " + request.name() + "  asked " + Instant.ofEpochMilli(request.askedAt()));
                }
                return 0;
            }
            case "approve", "decline" -> {
                String code = arguments.length == 2 ? arguments[1].replace(" ", "") : "";
                Optional<Roster.Pending> request = REQUEST_CODE.matcher(code).matches() ? devices.waitingWithCode(code) : Optional.empty();
                if (request.isEmpty()) {
                    out.println("No waiting request with code " + code + "; shifting-server requests lists them");
                    return 1;
                }
                boolean approve = arguments[0].equals("approve");
                if (approve ? devices.approve(request.get().macId()) : devices.decline(request.get().macId())) {
                    out.println((approve ? "Approved " : "Declined ") + request.get().name() + " (" + request.get().email() + ")");
                    return 0;
                }
                out.println("That request was answered meanwhile");
                return 1;
            }
            case "devices" -> {
                devices.describe().forEach(out::println);
                return 0;
            }
            case "remove" -> {
                UUID id;
                try {
                    id = UUID.fromString(arguments.length == 2 ? arguments[1] : "");
                }
                catch (IllegalArgumentException invalid) {
                    out.println("Usage: shifting-server remove <device id from shifting-server devices>");
                    return 2;
                }
                boolean removed = devices.remove(id);
                out.println(removed ? "Removed " + id : "No device " + id);
                return removed ? 0 : 1;
            }
            default -> {
                out.println(USAGE);
                return 2;
            }
        }
    }
}
